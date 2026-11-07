package com.meapet.mobile.live2d

import android.util.Log
import com.live2d.sdk.cubism.framework.math.CubismMatrix44
import com.live2d.sdk.cubism.framework.rendering.android.CubismOffscreenManagerAndroid
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow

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
         * 主界面长按桌宠 → 进调位态的请求流（GL 线程发，聊天页 Compose 收）。
         * 只做请求不直接翻设置：SettingsViewModel/state 单例在 Compose 侧，
         * GL 线程越过它去写 UI 状态会把线程约定搅乱。
         */
        private val _adjustRequest = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
        val adjustRequestEvent = _adjustRequest.asSharedFlow()

        fun emitAdjustRequest() {
            _adjustRequest.tryEmit(Unit)
        }
    }

    /** GL 线程写入（loadModel/resetModel），UI 线程可能读取（onUpdate 经 Live2dView.render）。
     *  @Volatile 保证跨线程可见性，避免读到过期引用。 */
    @Volatile
    var model: Live2dModel? = null
        private set

    private var modelLoaded = false

    private val projection = CubismMatrix44.create()

    /** 在 GL 上下文重建时强制重新加载模型（旧上下文的纹理已失效）。 */
    fun resetModel() {
        modelLoaded = false
        model?.deleteModel()
        model = null
        loadModel()
    }

    fun loadModel() {
        if (modelLoaded) return
        // 内置走 assets；导入的形象走文件系统（PetFiles 决定，见 modelDir）
        val dir = PetFiles.modelDir("$MODEL_DIR_NAME/")
        Log.d(TAG, "Loading model from: $dir$MODEL_JSON_NAME")
        try {
            val m = Live2dModel(dir)
            m.loadAssets(dir, MODEL_JSON_NAME)
            model = m
            modelLoaded = true
            // 这里**不清**失败说明：选中那套坏掉时，回落内置走的正是这条成功分支，
            // 一清就"一闪而逝"。红字归选中态管——换了形象才消失（见 SettingsViewModel）。
            Log.d(TAG, "Model loaded successfully")
        } catch (e: Exception) {
            Log.e(TAG, "Failed to load model", e)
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

    /**
     * 启动时异步预热模型文件到内存缓存（IO 线程）。
     *
     * [loadModel] 在 GL 线程同步执行（onSurfaceCreated），asset 读取是最大耗时来源，
     * 会拖住 GL 线程 → 主线程 `GLSurfaceView.onPause` 等待数秒。预热后 [Live2dPal.loadFileAsBytes]
     * 命中缓存，GL 线程只做解析 + GL 上传，启动/切前后台不再长时间阻塞。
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
