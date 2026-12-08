/*
 * Copyright (c) 2026 llz121517
 * Copyright (c) 2026 FlexiAtom
 *
 * SPDX-License-Identifier: MIT
 *
 * Permission is hereby granted, free of charge, to any person obtaining a copy
 * of this software and associated documentation files (the "Software"), to deal
 * in the Software without restriction, including without limitation the rights
 * to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
 * copies of the Software, and to permit persons to whom the Software is
 * furnished to do so, subject to the following conditions:
 *
 * The above copyright notice and this permission notice shall be included in all
 * copies or substantial portions of the Software.
 *
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
 * IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
 * FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
 * AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
 * LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
 * OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
 * SOFTWARE.
*/

package com.meapet.mobile.live2d

import android.util.Log
import com.live2d.sdk.cubism.framework.math.CubismMatrix44
import com.live2d.sdk.cubism.framework.rendering.android.CubismOffscreenManagerAndroid
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking

/**
 * Singleton manager that owns the Live2D model and drives update/draw.
 */
class Live2dManager private constructor() {

    companion object {
        private const val TAG = "Live2dManager"

        private const val MODEL_DIR_NAME = "live2d/mea_live2d"
        private const val MODEL_JSON_NAME = "mea.model3.json"

        @Volatile
        private var instance: Live2dManager? = null

        fun getInstance(): Live2dManager {
            return instance ?: synchronized(this) {
                instance ?: Live2dManager().also { instance = it }
            }
        }

        fun releaseInstance() {
            CubismOffscreenManagerAndroid.releaseInstance()
            instance = null
        }

        /** 触摸分区触发的消息事件流。ChatViewModel 收集此流显示气泡。 */
        private val _tapMessage = MutableSharedFlow<String>(extraBufferCapacity = 4)
        val tapMessageEvent = _tapMessage.asSharedFlow()

        /** 发送分区消息。可由任意线程调用。 */
        fun emitTapMessage(text: String) {
            _tapMessage.tryEmit(text)
        }

        /**
         * A4：模型解析后台调度。解析是 CPU 活（moc3/动作/物理 JSON），与 GL 无关；
         * 解析完经 [pendingModel] 交 GL 线程认领（[adoptPending]）。
         */
        private val loadScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    }

    /** GL 线程写入（adoptPending/resetModel），UI 线程可能读取（onUpdate 经 Live2dView.render）。
     *  @Volatile 保证跨线程可见性，避免读到过期引用。 */
    @Volatile
    var model: Live2dModel? = null
        private set

    // ── A4：解析后台化 ──
    // loadLock 管 inFlight/queued/loadJob 的簿记；pendingModel 是解析成果交接点
    // （IO 写、GL 取走即焚）。modelLoaded 语义由「pendingModel 存在 + model 发布」替代。
    private val loadLock = Any()
    private var loadInFlight = false
    private var loadQueued = false
    private var loadJob: Job? = null

    @Volatile
    private var pendingModel: Live2dModel? = null

    private val projection = CubismMatrix44.create()

    /**
     * GL 线程：丢弃当前模型并后台重载。
     *
     * A4 起解析不在本方法内同步完成——这里只做 GL 侧清理（旧模型的 GL 资源只能在
     * GL 线程删）与后台解析排程，立即返回。此后的帧照常清屏 + 画壁纸（A3），
     * 模型就绪后经 [adoptPending] 上屏。
     */
    fun resetModel() {
        pendingModel = null
        model?.deleteModel()
        model = null
        kickLoad()
    }

    private fun kickLoad() {
        synchronized(loadLock) {
            if (loadInFlight) {
                // 解析期间又来了重载请求（切形象/回落内置）：当轮结果作废，完成后按当前来源重跑
                loadQueued = true
                return
            }
            loadInFlight = true
            loadJob = loadScope.launch { loadLoop() }
        }
    }

    private suspend fun loadLoop() {
        // 排解析前先等本次进程定源完成（pet-form-cold-start-fix）：
        // PetFiles.source 初值是内置，定源要等 DataStore 快照就绪、在 IO 协程里跑。
        // 首帧若抢在定源前读 source，选了非内置立绘也会加载内置（症状本体）。
        // 等待期间本帧只画壁纸/立绘（A3），定源就绪后按真值加载一次——不闪内置再换。
        PetFormApplier.awaitInitialFormApplied()
        while (true) {
            val dir = PetFiles.modelDir("$MODEL_DIR_NAME/")
            Log.d(TAG, "Loading model from: $dir$MODEL_JSON_NAME")
            val parsed = runCatching {
                Live2dModel(dir).also { it.parseAssets(dir, MODEL_JSON_NAME) }
            }
            val retry: Boolean
            synchronized(loadLock) {
                retry = loadQueued
                loadQueued = false
                if (!retry) loadInFlight = false
            }
            if (parsed.isSuccess && !retry) {
                val m = parsed.getOrNull()!!
                // S2b′ 待钉 2 探针：模型是否启用 5.3+ 高级 blend（决定 generateShaders 的 474 program 块是否被用）
                android.util.Log.d("StartupStub", "model.isBlendModeEnabled=${m.getModel()?.isBlendModeEnabled}")
                pendingModel = m
                return
            }
            if (parsed.isFailure) {
                val e = parsed.exceptionOrNull()!!
                Log.e(TAG, "Failed to load model", e)
                // retry 轮的失败已过期（来源已被换掉），不报不落——新一轮按当前来源再试
                if (!retry) {
                    PetFormLoadFailure.report(dir, e)
                    // 导入的形象加载不动时，渲染侧退回内置、但**不改用户设置的键**：
                    // 静默换掉会让人以为形象坏了；留着键 + 一句说明才谈得上"可回"。
                    // 已经内置还失败就不再起旗标，避免自我重载打转。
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

    /**
     * GL 线程每帧调用：认领后台解析完成的模型（建 renderer + 纹理上传后发布）。
     * 未就绪时是零开销的 volatile 读。
     */
    fun adoptPending() {
        val p = pendingModel ?: return
        pendingModel = null
        try {
            p.attachForRender()
        } catch (e: Exception) {
            Log.e(TAG, "Failed to load model", e)
            PetFormLoadFailure.report(p.homeDir, e)
            if (PetFiles.hasOverride()) {
                PetFiles.setSource(PetFiles.Source.Builtin)
                PetFormReload.requestForMain()
                PetFormReload.requestForOverlay()
            }
            p.deleteModel()
            return
        }
        model = p
        // 这里**不清**失败说明：选中那套坏掉时，回落内置走的正是这条成功分支，
        // 一清就"一闪而逝"。红字归选中态管——换了形象才消失（见 SettingsViewModel）。
        Log.d(TAG, "Model loaded successfully")
    }

    /**
     * 等在途解析结束（不中断——解析是阻塞 CPU 活，只能等完）。
     * [com.meapet.mobile.live2d.Live2dDelegate.onDestroy] 在 CubismFramework.dispose
     * 前调用：framework 不能对着还在解析的线程析构。
     */
    fun joinLoad() {
        val job = synchronized(loadLock) { loadJob } ?: return
        runBlocking { job.join() }
    }

    /**
     * 启动时异步预热模型文件到内存缓存（IO 线程）。
     *
     * 模型解析在后台线程（A4，见 [resetModel]），asset 读取已不在 GL 线程关键路径上，
     * 但字节/位图缓存仍值得预热：IO 线程预读比解析时现读更早完成，解析全程零文件等待。
     */
    fun prewarmModel(context: android.content.Context) {
        // 只用内置模型时才需要预热 assets；文件系统上的模型读取本来就快
        if (!PetFiles.hasOverride()) Live2dPal.prewarmDirectory(context, MODEL_DIR_NAME)
    }

    fun onUpdate() {
        val m = model ?: return
        val delegate = Live2dDelegate.getInstance()
        val width = delegate.windowWidth
        val height = delegate.windowHeight
        if (width <= 0 || height <= 0) return

        val aspect = width.toFloat() / height.toFloat()
        val displayRatio = height.toFloat() / width.toFloat()

        CubismOffscreenManagerAndroid.getInstance().beginFrameProcess()

        projection.loadIdentity()

        val core = m.model ?: return
        val mm = m.modelMatrix ?: return
        val canvasRatio = core.canvasHeight / core.canvasWidth

        if (canvasRatio < displayRatio) {
            mm.setWidth(2.4f)
            projection.scale(1.0f, aspect)
        } else {
            mm.setHeight(2.4f)
            projection.scale(1.0f / aspect, 1.0f)
        }

        // 用户摆位。clipAffine 给出 place() 在 clip 空间的等价仿射 p' = s·p + t。
        //
        // **必须用绝对版的 scale/translate，不能用 scaleRelative/translateRelative**：
        // CubismMatrix44.multiply(a,b) 的约定是"a 先 b 后"，所以 translateRelative 会被此前
        // 那句 projection.scale(1.0f, aspect) 的 0.45 乘一次——纵向就只走手指的 0.45，
        // 症状是"拖动不跟手、像匀速爬向手指"，同时命中框与模型分家。
        // scale()/translate() 是直接写矩阵元素，不受已有缩放影响。
        val (placeScale, placeTx, placeTy) = PortraitFit.clipAffine(
            PortraitFit.live2dBaseRect(width, height), width, height, PetPlacement.placement()
        )
        if (placeScale != 1f) {
            projection.scale(
                projection.getScaleX() * placeScale,
                projection.getScaleY() * placeScale
            )
        }
        if (placeTx != 0f || placeTy != 0f) {
            projection.translate(placeTx, placeTy)
        }

        delegate.view.preModelDraw(m)
        m.update()
        m.draw(projection)
        delegate.view.postModelDraw(m)

        CubismOffscreenManagerAndroid.getInstance().endFrameProcess()
        CubismOffscreenManagerAndroid.getInstance().releaseStaleRenderTextures()
    }

    /** 视角跟随：直接设 model 字段，update 内部会读取并应用。 */
    fun onDrag(x: Float, y: Float) {
        model?.let { m ->
            m.dragX = x.coerceIn(-1f, 1f)
            m.dragY = y.coerceIn(-1f, 1f)
            // 也通知 Cubism SDK 的 dragManager（保留原有 Look 系统兼容）
            try { m.setDragging(x, y) } catch (_: Exception) {}
        }
    }

    fun setRenderTargetSize(width: Int, height: Int) {
        model?.setRenderTargetSize(width, height)
    }
}
