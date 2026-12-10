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

package com.meapet.mobile.live2d.core

import android.content.Context
import android.util.Log
import com.meapet.mobile.live2d.AyagamiBridge
import com.meapet.mobile.live2d.Live2dPal
import com.meapet.mobile.live2d.PetFiles
import com.meapet.mobile.live2d.PetFormApplier
import com.meapet.mobile.live2d.PetFormLoadFailure
import com.meapet.mobile.live2d.PetFormReload
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking

/**
 * 统一渲染后端（live2d-ayagmi-migration，2026-12-09 裁决）：
 * 主界面与悬浮窗都只从这一个模块拿画面。
 *
 * 为什么要收成一个：
 * - JNI 侧的模型实例是进程级单例（tools/ayagami-android/src/lib.rs 的 `INSTANCE`），
 *   两处各自加载会互相覆盖同一份模型——共享后端是硬约束；
 * - 「拓展新渲染能力（表情/多动作/新后端）」只需要改这一处，两个前端不动。
 *
 * 后端负责：模型来源解析（内置 assets / 用户导入）、后台加载与失败回落（沿用
 * Live2dManager 的 A4 语义）、每帧向消费方吐 RGBA。
 * 前端各自负责：GL 纹理上传（[PetTexturePresenter]）、窗口布局、摆位、探针。
 *
 * 线程口径：加载在 IO 线程（JNI loadModel 是 CPU/解析活，与 EGL 无关）；
 * [renderFrame] 在各自的 GL 线程调用，JNI 内部由 Rust Mutex 串行化。
 */
object PetRenderBackend {
    private const val TAG = "PetRenderBackend"

    private const val MODEL_DIR_NAME = "live2d/mea_live2d"
    private const val MODEL_JSON_NAME = "mea.model3.json"

    /**
     * 离屏边长。**必须 ≥ 内容上屏高度**，否则糊（画质主因，用户 2026-12-10 装机确认）。
     *
     * 几何：内容 aspect 0.4977（探针 view=[-0.4514,-0.9266,0.4514,0.8875]），
     * `fit_transform` 取 s=min(2/Δu,2/Δv)=1.1024 → 内容在离屏里满高、宽占 49.8%
     * （1664 里 ≈ 828×1664）。主界面 720×1600 当前摆位（scale 3）quad=1654、内容 823×1654：
     * - 1024² → 内容 510×1024 被 **1.62× 放大**上屏 → 糊（改像素 alpha 语义救不了，
     *   糊来自「把小位图放大」这一步本身，不是位图里的像素）；
     * - 1664² → 内容 828×1664 ≈ 上屏 823×1654 **1:1** → 清晰。
     * 代价：帧 56ms（1024 时 35ms）+ 每 clip set 一份 1664² mask。旧选型「768→720 近 1:1」
     * 只看了离屏→屏幕的宽，漏了内容满高与放大比，是错的。详见 evidence/live2d-display-quality-fix。
     *
     * **已知限制**：1664 按当前机型（720×1600）与当前摆位定；换机型或用户调小 scale 时
     * 偏大（白付帧成本），调大 scale 时偏小（重新出现放大）。通用解应算 window×placement
     * 的实际内容高，待另议。
     */
    const val FRAME_EDGE = 1664

    /** Rust 侧内容视图外扩比例（与 lib.rs pad=0.08 必须一致）。 */
    const val CONTENT_PAD = 0.08f

    /**
     * 离屏渲染尺寸（正方形时代的遗留名已废，真尺寸 = [frameW]×[frameH]）。
     * 未加载时退回 512×512。
     */
    @Volatile
    var frameWidth = 512
        private set

    @Volatile
    var frameHeight = 512
        private set

    /** 内容 aspect（content bbox 的 w/h）；未加载为 null。 */
    @Volatile
    var contentAspect: Float? = null
        private set

    private val loadScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private val loadLock = Any()
    private var loadInFlight = false
    private var loadQueued = false
    private var loadJob: Job? = null

    /** 模型是否已在 JNI 侧就绪（IO 写、GL 读）。 */
    @Volatile
    private var loaded = false

    /** 模型加载起始时刻，renderFrame 的 relative 秒从这里起算。 */
    @Volatile
    private var startTimeNanos = 0L

    /** 画布宽高比（w/h），加载 model3.json 时记录；未加载为 null。悬浮窗定窗形用。 */
    @Volatile
    var canvasAspect: Float? = null
        private set

    /** 当前帧像素是否就绪可渲染。 */
    val isReady: Boolean get() = loaded

    /** 是否正在加载（含排队重载）。前端据此决定"等一等"还是"判失败"。 */
    fun isLoadInFlight(): Boolean = synchronized(loadLock) { loadInFlight }

    /**
     * 排一次模型加载（GL 线程或主线程都可调）。
     * 在途时再来请求：当轮结果作废，完成后按**当前**来源重跑（切形象/回落内置）。
     */
    fun requestLoad() {
        synchronized(loadLock) {
            if (loadInFlight) {
                loadQueued = true
                return
            }
            loadInFlight = true
            loadJob = loadScope.launch { loadLoop() }
        }
    }

    /** 等在途加载结束（销毁路径用，语义同旧 Live2dManager.joinLoad）。 */
    fun joinLoad() {
        val job = synchronized(loadLock) { loadJob } ?: return
        runBlocking { job.join() }
    }

    private suspend fun loadLoop() {
        // 排加载前先等本进程定源完成（pet-form-cold-start-fix）：
        // PetFiles.source 初值是内置，定源要等 DataStore 快照就绪。
        // 抢在定源前读 source 会闪内置再换。
        PetFormApplier.awaitInitialFormApplied()
        while (true) {
            val dir = PetFiles.modelDir(MODEL_DIR_NAME)
            Log.d(TAG, "Loading model from: $dir")
            val parsed = runCatching { parseAndLoad(dir) }
            val retry: Boolean
            synchronized(loadLock) {
                retry = loadQueued
                loadQueued = false
                if (!retry) loadInFlight = false
            }
            if (parsed.isSuccess && !retry) {
                loaded = true
                startTimeNanos = System.nanoTime()
                Log.i(TAG, "Model ready: dir=$dir")
                return
            }
            if (parsed.isFailure) {
                val e = parsed.exceptionOrNull()!!
                Log.e(TAG, "Failed to load model", e)
                // retry 轮的失败已过期（来源已被换掉），不报不落
                if (!retry) {
                    PetFormLoadFailure.report(dir, e)
                    // 导入的形象加载不动时退回内置，但**不改用户设置的键**（同旧 Manager 语义）
                    if (PetFiles.hasOverride()) {
                        PetFiles.setSource(PetFiles.Source.Builtin)
                        PetFormReload.requestForMain()
                        PetFormReload.requestForOverlay()
                    }
                }
            }
            if (!retry) return
        }
    }

    /** 读 model3.json → FileReferences 解析 moc/贴图 → JNI loadModel/loadMotion。 */
    private fun parseAndLoad(dir: String) {
        val normalized = if (dir.endsWith("/")) dir else "$dir/"
        fun read(rel: String): ByteArray = Live2dPal.loadFileAsBytes(normalized + rel)

        val json = org.json.JSONObject(read(MODEL_JSON_NAME).decodeToString())
        val refs = json.getJSONObject("FileReferences")
        val mocName = refs.getString("Moc")
        val texNames = refs.getJSONArray("Textures").let { arr ->
            (0 until arr.length()).map { arr.getString(it) }
        }
        val loadResult = AyagamiBridge.loadModel(read(mocName), texNames.map { read(it) }.toTypedArray())
        check(loadResult.startsWith("OK:")) { "loadModel: $loadResult" }
        canvasAspect = Regex("canvasW=([0-9.]+)").find(loadResult)?.groupValues?.get(1)?.toFloatOrNull()
            ?.let { w -> Regex("canvasH=([0-9.]+)").find(loadResult)?.groupValues?.get(1)?.toFloatOrNull()?.let { w / it } }

        // 后端探针实测的内容视图（clip 坐标，已含 8% 边距）：决定离屏形状与主界面/悬浮窗的
        // 绘制基准。旧版离屏是 512² 正方形 + IDENTITY，内容只占 41.8%宽×84%高（实测），
        // 65% 像素白付帧成本还被放大 → 模糊。现在按内容 aspect 定制非正方离屏、内容满幅。
        val view = Regex("view=\\[([-\\d.]+),([-\\d.]+),([-\\d.]+),([-\\d.]+)\\]")
            .find(loadResult)?.groupValues?.let { g ->
                floatArrayOf(g[1].toFloat(), g[2].toFloat(), g[3].toFloat(), g[4].toFloat())
            }
        // 离屏仍是正方形（Rust 等比 contain 让内容长边贴满、短边透明），只是边长从
        // 512 提到 768：实测 512²≈22-35ms、768²≈35ms、1024²≈40ms 掉帧，768 是
        // 帧预算内可用的最大分辨率。旧版 512² 里内容只占 35% 像素（41.8%宽×84%高），
        // 768² + 等比 contain 让内容有效像素 ×(768/430)²≈3.2 倍 → 消除模糊。
        frameWidth = FRAME_EDGE; frameHeight = FRAME_EDGE
        if (view != null && view[2] > view[0] && view[3] > view[1]) {
            contentAspect = (view[2] - view[0]) / (view[3] - view[1])
        } else {
            contentAspect = 1f
        }
        Log.i(TAG, "content view=${view?.contentToString()} aspect=$contentAspect frame=${frameWidth}x${frameHeight}")

        // 第一条 motion：优先 FileReferences.Motions.Idle，否则目录里第一个 *.motion3.json
        val motionName = run {
            val motions = refs.optJSONObject("Motions")
            val idle = motions?.optJSONArray("Idle")?.optJSONObject(0)?.optString("File")
            if (!idle.isNullOrEmpty()) idle else {
                Live2dPal.listFiles(normalized).firstOrNull { it.endsWith(".motion3.json") }
                    ?.removePrefix(normalized)
            }
        }
        if (motionName != null) {
            val r = AyagamiBridge.loadMotion(read(motionName).decodeToString())
            check(r.startsWith("OK:")) { "loadMotion: $r" }
        }
        Log.i(TAG, "loadModel $loadResult motion=$motionName")
    }

    /**
     * 渲染一帧 RGBA（[frameWidth]×[frameHeight]，内容满幅）。GL 线程调用。
     * @return 像素（frameWidth*frameHeight*4），模型未就绪时 null。
     */
    fun renderFrame(): ByteArray? {
        if (!loaded) return null
        val relative = (System.nanoTime() - startTimeNanos) / 1_000_000_000f
        val w = frameWidth; val h = frameHeight
        return try {
            AyagamiBridge.renderFrame(relative, w, h).also {
                check(it.size == w * h * 4) { "frame size ${it.size} expected ${w * h * 4}" }
            }
        } catch (t: Throwable) {
            Log.e(TAG, "renderFrame failed", t)
            null
        }
    }

    /** 视线连带（透传 JNI，语义见 AyagamiBridge.setLook）。任意线程可调。 */
    fun setLook(dx: Float, dy: Float) {
        runCatching { AyagamiBridge.setLook(dx, dy) }
    }

    /** 预热模型文件到内存缓存（IO 线程；语义同旧 prewarmModel）。 */
    fun prewarm(context: Context) {
        if (!PetFiles.hasOverride()) Live2dPal.prewarmDirectory(context, MODEL_DIR_NAME)
    }
}
