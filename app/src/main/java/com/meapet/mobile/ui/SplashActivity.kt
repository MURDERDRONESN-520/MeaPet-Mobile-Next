/*
 * Copyright 2026 FlexiAtom
 *
 * SPDX-License-Identifier: Apache-2.0
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
*/

package com.meapet.mobile.ui

import android.content.Intent
import android.graphics.drawable.ColorDrawable
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.annotation.StringRes
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.lifecycleScope
import com.meapet.mobile.R
import com.meapet.mobile.app.AppContainer
import com.meapet.mobile.app.MeaPetApplication
import com.meapet.mobile.core.isDarkTheme
import com.meapet.mobile.live2d.PetFormApplier
import com.meapet.mobile.live2d.core.PetRenderBackend
import com.meapet.mobile.ui.component.MorphingFlowerLoader
import com.meapet.mobile.ui.theme.MeaPetTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * 快速启动入口（fast-launch-splash，人裁 2027-01-01）：LAUNCHER Activity。
 *
 * 旧路径由 [MainActivity] 一手扛启动：GL surface 建起、模型加载（数秒级）期间首屏
 * 空着，用户感知为「卡启动」。这里接走 LAUNCHER——窗口立即呈现（纯色背景 + 下方
 * 进度），加载流水线在后台推进：设置快照 → 形象定源 → 模型加载；动画用 MD3
 * expressive 花朵变形加载器（[MorphingFlowerLoader]）。就绪（或超时/加载失败）后
 * 进 [MainActivity]，主界面 GL 首帧拿到的就是已加载好的模型。
 *
 * 边界：
 * - 不建 GLSurfaceView、不碰 Live2dDelegate：模型加载在 [PetRenderBackend] 的 IO
 *   线程进行（JNI loadModel 与 EGL 无关，见其线程口径注释），与主界面共享同一个
 *   进程级模型单例，不会重复加载；悬浮窗先跑时这里直接读到就绪态。
 * - 不等 warmUp（记忆/知识向量与首屏无关），主界面各仓库有惰性兜底。
 * - 25 秒超时或加载失败都照常放行：splash 不把人卡在门口——主界面有自己的
 *   重试与失败说明（PetFormLoadFailure）。
 * - 静态快捷方式 meta-data 随 LAUNCHER 迁到这里（系统只认 LAUNCHER Activity 上的
 *   android.app.shortcuts），快捷方式目标仍直指 [MainActivity] 的 action。
 */
class SplashActivity : ComponentActivity() {

    private lateinit var container: AppContainer

    /** 阶段文案与进度目标：流水线协程在主线程更新，Compose 订阅。 */
    private val splashStage = mutableStateOf("")
    private val splashProgress = mutableStateOf(0f)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        container = MeaPetApplication.from(application)

        // 与 MainActivity 同口径：同步读主题快照定窗口背景色（快照未就绪落默认值），
        // 首帧即主题色，避免「先浅后深」；Compose 内 themeModeFlow 稍后接管后续切换。
        try {
            val themeMode = container.settingsManager.getThemeMode()
            val isDark = isDarkTheme(this, themeMode)
            window.setBackgroundDrawable(
                ColorDrawable(if (isDark) 0xFF141414.toInt() else 0xFFF7F7F7.toInt())
            )
        } catch (_: Exception) {
            window.setBackgroundDrawable(ColorDrawable(0xFFF7F7F7.toInt()))
        }

        // 沉浸式与主界面同口径：系统栏隐藏，splash 不占 inset。
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            WindowCompat.setDecorFitsSystemWindows(window, false)
        }
        WindowCompat.getInsetsController(window, window.decorView).apply {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsetsCompat.Type.navigationBars() or WindowInsetsCompat.Type.statusBars())
        }

        setContent {
            val themeMode by container.settingsManager.themeModeFlow.collectAsState(initial = "system")
            val enableDynamicColor by container.settingsManager.enableDynamicColorFlow.collectAsState(initial = true)
            val colorPreset by container.settingsManager.colorPresetFlow.collectAsState(initial = "default")
            val animatedProgress by animateFloatAsState(
                targetValue = splashProgress.value,
                animationSpec = tween(durationMillis = 400),
                label = "splash_progress"
            )
            MeaPetTheme(
                themeMode = themeMode,
                dynamicColor = enableDynamicColor,
                colorPreset = colorPreset,
            ) {
                SplashContent(stageText = splashStage.value, progress = animatedProgress)
            }
        }

        startStartupPipeline()
    }

    private fun setStage(@StringRes stageRes: Int, target: Float) {
        splashStage.value = getString(stageRes)
        splashProgress.value = target
    }

    /** 后台加载流水线：设置 → 定源 → 模型；完成/超时/失败一律进主界面。 */
    private fun startStartupPipeline() {
        lifecycleScope.launch {
            try {
                // 整体超时兜底：任何一环（DataStore 快照等）意外挂住都不卡 splash。
                withTimeoutOrNull(PIPELINE_TIMEOUT_MS) {
                    setStage(R.string.splash_stage_settings, 0.25f)
                    container.settingsManager.awaitLoaded()

                    setStage(R.string.splash_stage_form, 0.45f)
                    PetFormApplier.awaitInitialFormApplied()

                    setStage(R.string.splash_stage_model, 0.6f)
                    PetRenderBackend.requestLoad()
                    awaitModelLoad()
                }
                setStage(R.string.splash_stage_done, 1f)
                delay(200)
            } catch (t: Throwable) {
                // 任何意外环节都不拦门：照常进主界面（主界面有自己的兜底与说明）。
                Log.w(TAG, "启动流水线异常，照常进主界面", t)
            }
            goToMain()
        }
    }

    /**
     * 等模型加载落定：就绪即放行；加载已结束但未就绪（失败回落内置）也放行——
     * 主界面 GL 首帧会再请求一次加载；25 秒超时兜底，splash 永不把人卡死。
     */
    private suspend fun awaitModelLoad() {
        val deadline = SystemClock.uptimeMillis() + MODEL_LOAD_TIMEOUT_MS
        while (SystemClock.uptimeMillis() < deadline) {
            if (PetRenderBackend.isReady) return
            if (!PetRenderBackend.isLoadInFlight()) return
            delay(80)
        }
        Log.w(TAG, "模型加载等待超时，照常进主界面")
    }

    private fun goToMain() {
        startActivity(Intent(this, MainActivity::class.java))
        finish()
    }

    private companion object {
        const val TAG = "SplashActivity"
        const val MODEL_LOAD_TIMEOUT_MS = 25_000L
        const val PIPELINE_TIMEOUT_MS = 30_000L
    }
}

/**
 * splash 画面：花朵变形加载器居中，下方阶段文案 + 进度条（人裁「下方显示进度」）。
 */
@Composable
private fun SplashContent(stageText: String, progress: Float) {
    Surface(
        modifier = Modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background,
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            MorphingFlowerLoader(size = 72.dp)
            Spacer(Modifier.height(28.dp))
            Text(
                text = stageText,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(14.dp))
            LinearProgressIndicator(
                progress = { progress },
                modifier = Modifier.width(180.dp),
                color = MaterialTheme.colorScheme.primary,
                trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                strokeCap = StrokeCap.Round,
            )
        }
    }
}