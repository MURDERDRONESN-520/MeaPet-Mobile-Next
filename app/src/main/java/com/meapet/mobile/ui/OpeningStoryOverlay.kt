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

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.meapet.mobile.R
import com.meapet.mobile.live2d.Live2dDelegate

/**
 * 开场白呈现（daily-opening-story，人裁 2026-12-02）：从屏幕底部延伸到屏幕下三分之一处的
 * 视觉小说式面板。生成完成后才弹（人裁 2026-12-03：不弹加载态空壳）。
 *
 * 关闭方式（人裁 2026-12-03 改）：右上角红叉 [R.drawable.ic_red_fork] 或返回键。
 * 「点任意处关闭」的方案撤掉——它在遮罩与面板内 verticalScroll 之间做 Main pass 手势仲裁，
 * 装机实证点了不关/要等抬手/滑移超 slop 不关（见 evidence 2026-12-03-overlay-tap-dead.md）；
 * 改一枚明确的叉，不再有那套判定。遮罩仍吞点击，避免误触底下 ChatScreen。
 *
 * 它**不是**启动期独占页：底下 ChatScreen 照常渲染、照常可用，只有这层面板压在上面。
 *
 * 触摸归属：遮罩的 `pointerInput` 只能吞 Compose 侧的分发，吞不住挂在**根布局**上的 Live2D
 * 旁路观察器（MainActivity.dispatchTouchEvent 早于子 View 分发就吃到每个事件）。所以本层在屏
 * 期间置 [Live2dDelegate.storyOverlayOwnsTouch]——独立字段，不借用 ChatScreen 的
 * `fullScreenLayerOwnsTouch`（那条归档位生命周期 save-restore）也不借用独占页的
 * `startupExclusivePageOwnsTouch`（那是替换主界面的页），否则两条链互相抹回旧值。
 */
@Composable
internal fun OpeningStoryOverlay(
    text: String,
    onClose: () -> Unit,
    /** 主界面语音开关（tts_main_enabled）：开场白在主界面、算聊天，按此决定朗读（人裁 2026-12-03）。 */
    readAloud: Boolean = false,
    ttsManager: com.meapet.mobile.tts.TtsManager? = null,
) {
    DisposableEffect(Unit) {
        val delegate = Live2dDelegate.getInstance()
        delegate.storyOverlayOwnsTouch = true
        onDispose {
            delegate.storyOverlayOwnsTouch = false
            // 面板离组合（含点叉/返回键关闭）时打断朗读，避免面板关了还在念
            ttsManager?.stop()
        }
    }

    // 朗读开场白（成功文本与兜底文本都走）：复用主界面语音开关；TtsManager 内部还有
    // sessionMuted / 模型就绪闸，en/ja 因 VITS 仅中文会静默跳过（硬边界不破）。
    androidx.compose.runtime.LaunchedEffect(text, readAloud) {
        if (readAloud) ttsManager?.speakLongText(text)
    }

    // 返回键=关闭（与点叉同义）。它是启动期独占页之后注册的，独占页在屏时本页根本不出现，
    // 所以不会与那些「返回键不放行」的 BackHandler 抢。
    androidx.activity.compose.BackHandler(enabled = true) { onClose() }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.45f))
            // 只吞点击、不关闭：关只走右上角叉/返回键（OnboardingTour.kt:432 同款遮罩形状）
            .pointerInput(Unit) { detectTapGestures { } },
    ) {
        AnimatedVisibility(
            visible = true,
            // 只做入场滑入；关闭是整层离组合（没有退场动画）——要让退场动画跑完就得把
            // 「正在关」的状态也交给调用侧，为一层面板不值这条复杂度。
            enter = slideInVertically(initialOffsetY = { it }, animationSpec = tween(280)),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .fillMaxHeight(1f / 3f),
        ) {
            Surface(
                shape = RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp),
                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.92f),
                tonalElevation = 6.dp,
                modifier = Modifier.fillMaxSize(),
            ) {
                Box(Modifier.fillMaxSize()) {
                    StoryPanel(text = text)
                    IconButton(
                        onClick = onClose,
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(4.dp),
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_red_fork),
                            contentDescription = stringResource(R.string.common_close),
                            modifier = Modifier.size(24.dp),
                        )
                    }
                }
            }
        }
    }
}

/**
 * 面板内部：整段正文可滚（开场白按契约不长，但兜底文案与语言变体的长度不由我们保证）。
 * 正文右侧留出叉的位置，首行不与它压字。
 */
@Composable
private fun StoryPanel(text: String) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 20.dp, vertical = 14.dp)
            .verticalScroll(rememberScrollState()),
    ) {
        Text(
            text,
            style = MaterialTheme.typography.bodyLarge,
            modifier = Modifier.padding(end = 24.dp),
        )
    }
}
