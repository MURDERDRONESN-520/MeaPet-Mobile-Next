package com.meapet.mobile.live2d.overlay

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.PixelFormat
import android.graphics.Rect
import android.opengl.GLSurfaceView
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.util.Log
import android.view.Gravity
import android.view.MotionEvent
import android.view.WindowManager
import com.meapet.mobile.app.MeaPetApplication
import com.meapet.mobile.R
import com.meapet.mobile.live2d.Live2dDelegate
import com.meapet.mobile.live2d.Live2dRenderState
import com.meapet.mobile.chat.ChatMessage
import com.meapet.mobile.chat.ChatRole
import com.meapet.mobile.screen.ScreenCaptureGuard
import com.meapet.mobile.screen.ScreenRecognitionAccess
import com.meapet.mobile.app.AppContainer
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlin.random.Random
import com.meapet.mobile.screen.ScreenAskOutcome
import com.meapet.mobile.screen.ScreenRead
import com.meapet.mobile.screen.SelfCaptureShield
import com.meapet.mobile.shizuku.ShizukuA11y
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Foreground service that renders the Live2D model in a transparent floating window.
 * - Drag to move
 * - Pinch to resize
 * - Double-tap to open menu (关闭菜单 / 关闭悬浮窗 / 唤起输入框)
 * - 输入框发消息走主界面同一 chat 包，回复以气泡显示在人物旁
 *
 * 职责被拆分为三类，本类只负责 Service 生命周期与窗口编排：
 * - 触摸/手势 → [OverlayTouchHandler]；
 * - GL 渲染 → [Live2dOverlayRenderer]；
 * - 子窗口（菜单/输入框/气泡）→ [OverlayMenuWindow] / [OverlayInputWindow] / [OverlayBubbleWindow]。
 */
class FloatingLive2dService : Service(), SelfCaptureShield {

    companion object {
        private const val TAG = "FloatingLive2d"
        private const val NOTIFICATION_ID = 1001
        private const val CHANNEL_ID = "live2d_overlay"

        /** 连击判定时间窗，ms（两次轻触间隔超过则重新计数）。 */
        private const val TAP_INTERVAL_MS = 500L

        /** 双击后延迟开菜单的确认时长，ms——留出时间判断是否会有第三击（三击关悬浮窗）。 */
        private const val TAP_CONFIRM_MS = 250L

        /** 内容框四周留白基数（dp）；实际 pad 取 max(本值, 2×实测待机振幅)。 */
        private const val CONTENT_PAD_DP = 8f

        /** 默认基准窗高度（dp）——「立绘缩放」这一格就是以它为 1.0 倍。 */
        private const val OVERLAY_DEFAULT_HEIGHT_DP = 218f

        fun start(context: Context) {
            context.startForegroundService(Intent(context, FloatingLive2dService::class.java))
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, FloatingLive2dService::class.java))
        }
    }

    private var windowManager: WindowManager? = null
    private lateinit var glSurfaceView: GLSurfaceView
    private var renderer: Live2dOverlayRenderer? = null
    private var layoutParams: WindowManager.LayoutParams? = null

    /** 缩窗后窗尺寸 / 缩窗前基准窗尺寸（两轴各一）；null = 当前窗就是基准窗。 */
    private var trimRatioX: Float? = null
    private var trimRatioY: Float? = null

    /**
     * 用户填的悬浮窗长宽（dp）。两轴都 >0 才算填了——填了就以它为准，
     * 自动量测只负责把立绘居中铺进这个框，不再改框的大小。
     */
    private var userWinDp: Pair<Float, Float> = 0f to 0f
    private val userSizeSet: Boolean get() = userWinDp.first > 0f && userWinDp.second > 0f

    /** 主线程 Handler（延迟任务：开菜单确认等）。 */
    private val mainHandler = android.os.Handler(android.os.Looper.getMainLooper())

    /** 轻触计数与时间戳（区分双击开菜单 / 三击关悬浮窗）。 */
    private var lastTapTime = 0L
    private var tapCount = 0
    private val pendingShowMenu = Runnable { showMenu() }

    /**
     * 单击取诗：首击后等 [TAP_INTERVAL_MS] 确认不是双击/三击再触发（延迟确认，与双击开菜单同模式）。
     * 启用与否在 [showTapPoetry] 内查设置（同步读内存快照，无磁盘 IO）。
     */
    private val pendingShowPoetry = Runnable { showTapPoetry() }

    /** 取诗在途任务：连击升级成菜单/关闭、或服务销毁时取消，避免旧请求结果盖到窗上。 */
    private var poetryJob: kotlinx.coroutines.Job? = null

    /** 悬浮窗子窗口相关协程作用域（Main），onDestroy 时取消。 */
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    // ----- 悬浮窗子窗口：菜单 / 输入框 / 气泡回复 -----
    private var menuWindow: OverlayMenuWindow? = null
    private var inputWindow: OverlayInputWindow? = null
    private var bubbleWindow: OverlayBubbleWindow? = null
    private var alphaWindow: OverlayAlphaWindow? = null

    /** Live2D 悬浮窗当前透明度（内存态，不保存）。 */
    private var overlayAlpha = 1f

    /** Screen-density conversion cache */
    private var _density = 0f
    private val density: Float get() {
        if (_density == 0f) _density = resources.displayMetrics.density
        return _density
    }

    /** 触摸/手势处理器（拖动 / 捏合 / 轻触判定）。 */
    private val touchHandler by lazy {
        OverlayTouchHandler(
            density = density,
            resources = resources,
            layoutParams = { layoutParams },
            windowManager = { windowManager },
            glSurfaceView = { if (::glSurfaceView.isInitialized) glSurfaceView else null },
            onWindowChanged = { repositionOverlayAnchors() },
            onTap = { onOverlayTap() },
            onPinchRatio = { persistPinchSize() }
        )
    }

    // ── 生命周期 ──────────────────────────────────────

    /**
     * 语言兜底（i18n L2）：仅 <33 生效——悬浮窗进程内后续取串随存储语言；
     * 33+ 系统自动应用 per-app locale，原样放行。须在 super 之前包好。
     */
    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(com.meapet.mobile.ui.i18n.AppLocales.applyBaseContext(newBase))
    }

    override fun onCreate() {
        super.onCreate()
        // shuttingDown 是共享 StateFlow（全局），上次关闭时置位过；新 Service 必须重置，
        // 否则渲染器每帧开头的 shuttingDown 检查恒为 true → 模型永不加载（透明僵尸窗）
        Live2dRenderState.setShuttingDown(false)
        Live2dRenderState.setWasActive(true)
        Live2dRenderState.setOverlayActive(true)
        Live2dRenderState.setRunning(true)
        // 提供 application context，Activity 已销毁时悬浮窗仍能加载模型资源
        Live2dDelegate.getInstance().attachContext(applicationContext)
        createNotificationChannel()
        startForeground(NOTIFICATION_ID, createNotification())
        // 无悬浮窗权限时（如权限被用户在后台撤销后服务被重启）直接退出，
        // 否则会留下一个加不上视图/吞触摸的空壳服务
        if (!Settings.canDrawOverlays(this)) {
            Log.w(TAG, "Overlay permission missing, stopping service")
            Live2dRenderState.setOverlayActive(false)
            stopSelf()
            return
        }
        createFloatingWindow()
        initOverlayWindows()
        // 注册截屏自窗排除钩子：OCR 图像通道现无条件取整屏帧，须由本服务（浮层的所有者）
        // 在 takeScreenshot 前摘掉/透明化自家浮层，见 [SelfCaptureShield]。
        (applicationContext as? MeaPetApplication)?.container?.screenRecognitionController?.captureShield = this
        observeAutoScreenTrigger()
        observeOverlayWinSize()
    }

    // ── 周期自动档（片 7）──────────────────────────────

    private var autoScreenLoop: Job? = null

    /** 上一次"主动看一眼"的读+发送是否还在途——在途就跳过这一拍，避免请求叠罗汉。 */
    private var autoInFlight = false

    /** 订阅开关：拨开就起循环、关掉就停（循环本身按 x±U(0,P) 节奏跑）。 */
    private fun observeAutoScreenTrigger() {
        val container = (applicationContext as? MeaPetApplication)?.container ?: return
        serviceScope.launch {
            container.settingsManager.screenAutoTriggerEnabledFlow.collect { enabled ->
                if (enabled) startAutoScreenLoop(container) else stopAutoScreenLoop()
            }
        }
    }

    private fun startAutoScreenLoop(container: AppContainer) {
        if (autoScreenLoop?.isActive == true) return
        autoScreenLoop = serviceScope.launch {
            while (isActive) {
                val x = container.settingsManager.getScreenRecognitionIntervalSec().coerceAtLeast(30)
                val p = container.settingsManager.getScreenRecognitionJitterSec().coerceAtLeast(0)
                // x ± U(0,P)：实际间隔落在 [x-P, x+P]（提案口径 ⇒ 默认 145–155 s）
                val jitterMs = if (p > 0) Random.nextLong(-p.toLong(), p.toLong() + 1) * 1000L else 0L
                delay((x * 1000L + jitterMs).coerceAtLeast(15_000L))

                // 熄屏：直接跳过且**不发声**（用户裁：用户看到的是一个不应该应答的真黑屏）
                if (!ScreenCaptureGuard.isInteractive(this@FloatingLive2dService)) {
                    Log.d(TAG, "周期识屏：熄屏，跳过")
                    continue
                }
                // 发送不占节拍：模型可能要想一两分钟，等它就把节奏拖没了；在途则跳过这一拍。
                if (autoInFlight) {
                    Log.d(TAG, "周期识屏：上一次还没回来，跳过这一拍")
                    continue
                }
                autoInFlight = true
                Log.d(TAG, "周期识屏：触发")
                // 失败（黑名单/自窗/未连接/空屏/网络）一律静默——自动档不吵人
                serviceScope.launch {
                    try {
                        runCatching { autoScreenOnce(container) }
                            .onFailure { Log.w(TAG, "周期识屏失败（静默）", it) }
                    } finally {
                        autoInFlight = false
                    }
                }
            }
        }
    }

    private fun stopAutoScreenLoop() {
        autoScreenLoop?.cancel()
        autoScreenLoop = null
        autoInFlight = false
    }

    /** 主动看一眼：与菜单触发同一条编排，回复进气泡（语音按悬浮窗开关）。 */
    private suspend fun autoScreenOnce(container: AppContainer) {
        val userMessage = ChatMessage(
            role = ChatRole.user,
            content = getString(R.string.overlay_screen_ask_auto_msg)
        )
        when (val outcome = container.screenAskFlow.askAndSend(userMessage, ask = null)) {
            is ScreenAskOutcome.Replied -> {
                bubbleWindow?.addBubble(outcome.assistant.content)
                container.ttsManager.speak(outcome.assistant, com.meapet.mobile.tts.TtsManager.Source.OVERLAY)
            }
            else -> Unit
        }
    }

    /** 截屏前：人物 GL 窗走全透明（不摘窗，免 EGL 上下文丢失整模型重载）；气泡真摘（承载文字，须消解 surface layer）。 */
    override fun onHide() {
        renderer?.setOpacity(0f)
        bubbleWindow?.detachForCapture()
    }

    /** 截屏后：复原人物透明度、重挂气泡。 */
    override fun onRestore() {
        renderer?.setOpacity(overlayAlpha)
        bubbleWindow?.reattachForCapture()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    /**
     * 返回 [START_NOT_STICKY]：进程被系统杀死后 CubismFramework 未 startUp、
     * Live2dDelegate 也没有 Activity，自动重启只会得到一个模型加载失败、
     * 只吞触摸的隐形窗口，因此不做自动重启，由用户手动重新打开。
     */
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        Log.d(TAG, "onStartCommand: flags=$flags startId=$startId")
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        Live2dRenderState.setRunning(false)
        Live2dRenderState.setOverlayActive(false)
        // 注销截屏自窗排除钩子（仅当仍登记的是本实例才清，避免误清后来接管的实例）
        (applicationContext as? MeaPetApplication)?.container?.screenRecognitionController
            ?.takeIf { it.captureShield === this }?.captureShield = null
        // 标记服务正在关闭：GL 线程每帧检查，立刻停止绘制
        Live2dRenderState.setShuttingDown(true)
        // 收尾子窗口：先取消协程与延迟任务、隐藏输入框（收起键盘），再逐个销毁，
        // 避免服务销毁后 Handler 任务仍引用已移除的视图
        serviceScope.cancel()
        mainHandler.removeCallbacks(pendingShowMenu)
        mainHandler.removeCallbacks(pendingShowPoetry)
        inputWindow?.hide()
        inputWindow = null
        menuWindow?.destroy()
        menuWindow = null
        bubbleWindow?.destroy()
        bubbleWindow = null
        alphaWindow?.destroy()
        alphaWindow = null
        if (::glSurfaceView.isInitialized) {
            // 先在 GL 线程释放模型的 native 资源。事件在 onPause 之前入队：
            // GLSurfaceView 的 GL 线程按序处理事件队列且优先于暂停处理，
            // 因此 releaseModel 执行时 EGL 上下文仍然有效
            glSurfaceView.queueEvent { renderer?.releaseModel() }
            // onPause 会阻塞到 GL 线程完成当前帧并暂停，此后本服务不再发出任何 GL 调用
            glSurfaceView.onPause()
            // 延迟移除视图——SurfaceView 可能有未完成的绘制回调，
            // 立即 removeView 会导致 pending callback 中 getParent() 为 null → NPE
            android.os.Handler(android.os.Looper.getMainLooper()).post {
                try { windowManager?.removeView(glSurfaceView) } catch (_: Exception) {}
                windowManager = null
            }
        }
        // 必须在 GL 线程静止（上面的 onPause 返回）之后再置位 wasActive：
        // MainActivity 的 GL 线程看到 wasActive 才会 deleteInstance 重建 shader 单例，
        // 这个顺序保证两条 GL 线程不会并发操作 CubismShaderAndroid
        Live2dRenderState.setWasActive(true)
        // MainActivity 已销毁且把共享单例的收尾托付给了本服务
        if (Live2dRenderState.pendingSharedDispose.value) {
            Live2dRenderState.setPendingSharedDispose(false)
            try { Live2dDelegate.getInstance().onDestroy() } catch (_: Exception) {}
        }
        super.onDestroy()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID, "Live2D Overlay", NotificationManager.IMPORTANCE_LOW
            ).apply { description = "Shows Live2D model floating over other apps" }
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    @Suppress("DEPRECATION")
    private fun createNotification(): Notification {
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID)
        } else {
            Notification.Builder(this)
        }
        return builder
            .setContentTitle("Live2D Overlay")
            .setContentText("Double-tap for menu · Drag to move · Pinch to resize")
            .setSmallIcon(android.R.drawable.ic_menu_compass)
            .setOngoing(true)
            .build()
    }

    @Suppress("DEPRECATION")
    private fun createFloatingWindow() {
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager

        val saved = (applicationContext as? MeaPetApplication)?.container
            ?.settingsManager?.getOverlayWinSizeDp() ?: (0f to 0f)
        userWinDp = saved
        val winWidth = if (saved.first > 0f) (saved.first * density).toInt() else (150 * density).toInt()
        val winHeight = if (saved.second > 0f) (saved.second * density).toInt()
        else (OVERLAY_DEFAULT_HEIGHT_DP * density).toInt()

        renderer = Live2dOverlayRenderer(
            isShuttingDown = { Live2dRenderState.shuttingDown.value },
            onLoadFailed = { stopSelf() },
            onModelAspect = { aspect -> mainHandler.post { applyModelAspect(aspect) } },
            contentPadPx = (CONTENT_PAD_DP * density).toInt(),
            onContentBox = { w, h, cx, cy, units ->
                mainHandler.post { applyContentBox(w, h, cx, cy, units) }
            },
        ).also { it.setOpacity(overlayAlpha) }

        glSurfaceView = object : GLSurfaceView(this) {
            override fun onTouchEvent(event: MotionEvent): Boolean {
                touchHandler.handleTouch(event)
                return true
            }
        }.apply {
            // CRITICAL: explicit EGL config with 8-bit alpha for transparency
            holder.setFormat(PixelFormat.TRANSLUCENT)
            setEGLConfigChooser(8, 8, 8, 8, 16, 0)
            setZOrderOnTop(true)
            setEGLContextClientVersion(2)
            setRenderer(renderer)
            // 模型有常驻待机动画，每帧都要重绘，如实使用连续渲染模式
            renderMode = GLSurfaceView.RENDERMODE_CONTINUOUSLY
            setPreserveEGLContextOnPause(false)
        }

        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_SYSTEM_ALERT
        }

        layoutParams = WindowManager.LayoutParams(
            winWidth, winHeight,
            flags,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 80
            y = 160
        }

        windowManager?.addView(glSurfaceView, layoutParams)
        Log.d(TAG, "Floating window created: ${winWidth}x$winHeight")
    }

    /**
     * 模型画布比例 → 窗口形状。
     *
     * 原来窗口写死 150×218（内置模型那套手调比例），换成导入的模型就被裁。
     * 现在保持当前高度、按画布比例推宽度，再双向夹进 [100dp, 600dp]；
     * 触摸处理器同步同一比例，捏合缩放才不会再按旧比例变形。
     */
    private fun applyModelAspect(aspect: Float) {
        val lp = layoutParams ?: return
        if (!glSurfaceView.isAttachedToWindow) return
        if (userSizeSet) {
            // 用户报了长宽，画布比例就不再有发言权（比例只决定自动模式下的那一下塑形）
            touchHandler.aspect = lp.width.toFloat() / lp.height
            return
        }
        val minPx = (OverlayTouchHandler.MIN_WIN_DP * density).toInt()
        val maxPx = (OverlayTouchHandler.MAX_WIN_DP * density).toInt()

        // 换形象（画布比例变）时 lp 里装的是「内容框窗」。先按缩窗比例恢复回基准窗，
        // 再按新画布比例塑形——否则每次都拿已缩小的尺寸去推新尺寸，一路棘轮式缩水。
        val rx = trimRatioX
        val ry = trimRatioY
        val restored = rx != null && ry != null && rx in 0.05f..1f && ry in 0.05f..1f
        if (restored) {
            lp.width = (lp.width / rx!!).toInt()
            lp.height = (lp.height / ry!!).toInt()
        }
        trimRatioX = null
        trimRatioY = null

        var h = lp.height.coerceIn(minPx, maxPx)
        var w = (h * aspect).toInt()
        when {
            w > maxPx -> { w = maxPx; h = (w / aspect).toInt() }
            w < minPx -> { w = minPx; h = (w / aspect).toInt() }
        }
        w = w.coerceIn(minPx, maxPx)
        h = h.coerceIn(minPx, maxPx)
        // 恢复过基准就必须落一次 updateViewLayout：此时 lp 与「实际窗」已经不等，
        // 拿相等判断早退会把窗永远留在已缩小的尺寸上（棘轮）。
        if (w == lp.width && h == lp.height && !restored) {
            touchHandler.aspect = w.toFloat() / h
            return
        }

        lp.width = w
        lp.height = h
        touchHandler.aspect = w.toFloat() / h
        runCatching { windowManager?.updateViewLayout(glSurfaceView, lp) }
        repositionOverlayAnchors()
        Log.d(TAG, "Overlay 窗口按画布比例调整为 ${w}x$h（aspect=$aspect）")
    }

    /**
     * 内容框量测结果 → 缩窗。
     *
     * 悬浮窗的透明死区实测占窗面积 68.5%（画布四周的空白，不是 letterbox），
     * Android 又按**窗框**分发触摸（`InputDispatcher` 投递前就选定目标窗，
     * 窗内不消费不会落到下层），所以消除死区只能把窗本身缩到内容框。
     *
     * 两条不变量：
     * - 角色绝对尺寸不变：绘制目标同步换成内容框（[Live2dOverlayRenderer.setContentRect]），
     *   contain 的是「内容框+pad」而不是画布；
     * - 角色屏幕位置不变：新窗按**内容中心**对齐旧窗里的内容中心，而不是对齐窗角。
     */
    private fun applyContentBox(
        boxWidth: Int,
        boxHeight: Int,
        contentCenterX: Int,
        contentCenterY: Int,
        units: OverlayContentFit.Units
    ) {
        val lp = layoutParams ?: return
        if (!glSurfaceView.isAttachedToWindow) return
        if (userSizeSet) {
            // 大小归用户，量测只交出「立绘在哪」：换绘制目标让它居中铺进这个框
            glSurfaceView.queueEvent { renderer?.setContentRect(units) }
            Log.d(TAG, "用户已填长宽 ${userWinDp.first.toInt()}x${userWinDp.second.toInt()}dp，缩窗让位，仅居中")
            return
        }
        val minPx = (OverlayTouchHandler.MIN_WIN_DP * density).toInt()
        val maxPx = (OverlayTouchHandler.MAX_WIN_DP * density).toInt()
        val w = boxWidth.coerceIn(minPx, maxPx)
        val h = boxHeight.coerceIn(minPx, maxPx)
        // 量测只该减面积。建议值不小于当前窗（pad 被污染、全透明误判、已缩到极限）一律丢弃——
        // 缩窗的目标就是削面积，反向建议按定义就是坏数据，落地只会把死区放大。
        if (w >= lp.width && h >= lp.height) {
            Log.d(TAG, "缩窗建议 ${w}x$h 不小于当前 ${lp.width}x${lp.height}，丢弃")
            return
        }
        // 记下「内容框窗 / 缩窗前基准窗」，换形象时按它把窗恢复回基准再量（见 applyModelAspect）
        trimRatioX = w.toFloat() / lp.width
        trimRatioY = h.toFloat() / lp.height

        val centerScreenX = lp.x + contentCenterX
        val centerScreenY = lp.y + contentCenterY
        val dm = resources.displayMetrics
        lp.width = w
        lp.height = h
        lp.x = (centerScreenX - w / 2).coerceIn(0, (dm.widthPixels - w).coerceAtLeast(0))
        lp.y = (centerScreenY - h / 2).coerceIn(0, (dm.heightPixels - h).coerceAtLeast(0))
        touchHandler.aspect = w.toFloat() / h
        runCatching { windowManager?.updateViewLayout(glSurfaceView, lp) }
            .onFailure { Log.w(TAG, "缩窗失败，保持原窗", it); return }
        // 窗与绘制目标一起生效：先改窗（上面），再把目标投回 GL 线程
        glSurfaceView.queueEvent { renderer?.setContentRect(units) }
        repositionOverlayAnchors()
        Log.d(TAG, "Overlay 缩窗到内容框：${w}x$h @(${lp.x},${lp.y})")
    }

    /**
     * 捏合结束后把**实际窗尺寸**写进设置（dp），下次启动还是这一档。
     *
     * 写结果而不是写倍数：设置里那格现在就是「窗口长宽」本身，捏合改出来的就是它。
     * 先置 userWinDp 再落盘，是为了吃掉「自己写回去又收到自己发的那一次」这发回声。
     */
    private fun persistPinchSize() {
        val lp = layoutParams ?: return
        val sm = (applicationContext as? MeaPetApplication)?.container?.settingsManager ?: return
        userWinDp = sm.clampOverlayWinDp(lp.width / density) to sm.clampOverlayWinDp(lp.height / density)
        serviceScope.launch { runCatching { sm.setOverlayWinSizeDp(userWinDp.first, userWinDp.second) } }
        Log.d(TAG, "捏合后写回窗长宽 ${userWinDp.first.toInt()}x${userWinDp.second.toInt()}dp")
    }

    /** 设置页改长宽时原地生效，不必关开悬浮窗。 */
    private fun observeOverlayWinSize() {
        val sm = (applicationContext as? MeaPetApplication)?.container?.settingsManager ?: return
        serviceScope.launch {
            sm.overlayWinSizeFlow.collect { (w, h) ->
                if (w == userWinDp.first && h == userWinDp.second) return@collect
                userWinDp = w to h
                applyUserWinSize()
            }
        }
    }

    /** 按用户填的 dp 改窗，以窗中心为锚（立绘本来就居中在框里，锚窗中心就不位移）。 */
    private fun applyUserWinSize() {
        val lp = layoutParams ?: return
        if (!userSizeSet || !glSurfaceView.isAttachedToWindow) return
        val minPx = (OverlayTouchHandler.MIN_WIN_DP * density).toInt()
        val maxPx = (OverlayTouchHandler.MAX_WIN_DP * density).toInt()
        val w = (userWinDp.first * density).toInt().coerceIn(minPx, maxPx)
        val h = (userWinDp.second * density).toInt().coerceIn(minPx, maxPx)
        if (w == lp.width && h == lp.height) return

        val cx = lp.x + lp.width / 2
        val cy = lp.y + lp.height / 2
        val dm = resources.displayMetrics
        lp.width = w
        lp.height = h
        lp.x = (cx - w / 2).coerceIn(0, (dm.widthPixels - w).coerceAtLeast(0))
        lp.y = (cy - h / 2).coerceIn(0, (dm.heightPixels - h).coerceAtLeast(0))
        touchHandler.aspect = w.toFloat() / h
        runCatching { windowManager?.updateViewLayout(glSurfaceView, lp) }
            .onFailure { Log.w(TAG, "长宽应用失败，保持原窗", it); return }
        repositionOverlayAnchors()
        Log.d(TAG, "用户长宽生效：窗 ${w}x$h @(${lp.x},${lp.y})")
    }

    // ================ Overlay sub-windows ================

    private fun initOverlayWindows() {
        bubbleWindow = OverlayBubbleWindow(this).also { it.setAnchor(anchorRect()) }
        menuWindow = OverlayMenuWindow(
            context = this,
            onCloseOverlay = { stopSelf() },
            onOpenInput = { toggleInputWindow() },
            isLocked = { touchHandler.locked },
            onToggleLock = { toggleLock() },
            onOpenAlpha = { toggleAlphaWindow() },
            onTriggerScreenRecognition = { triggerScreenRecognitionFromOverlay() },
            onEnableAccessibility = { enableAccessibilityFromOverlay() }
        )
        inputWindow = OverlayInputWindow(
            this,
            onSend = ::sendFromOverlay,
            onClose = { inputWindow?.hide() },
            petName = (applicationContext as? MeaPetApplication)?.container?.settingsManager?.getPetName().orEmpty()
        )
    }

    /** 切换锁定态（内存态）：锁定后人物不可拖动/缩放，轻触操作不变。 */
    private fun toggleLock() {
        touchHandler.locked = !touchHandler.locked
        Log.d(TAG, "Overlay lock toggled: ${touchHandler.locked}")
    }

    /** 打开/关闭透明度调节面板（toggle）。 */
    private fun toggleAlphaWindow() {
        if (alphaWindow?.isVisible == true) {
            alphaWindow?.hide()
        } else {
            // 每次新建以读取最新 overlayAlpha 作初始滑杆位置；旧实例先销毁
            alphaWindow?.destroy()
            alphaWindow = OverlayAlphaWindow(this, overlayAlpha) { applyOverlayAlpha(it) }
                .also { it.show(anchorRect()) }
        }
    }

    /** 实时应用 Live2D 悬浮窗透明度（内存态）。 */
    private fun applyOverlayAlpha(alpha: Float) {
        overlayAlpha = alpha
        // 真正生效的是 GL 绘制管线内的整体不透明度：GLSurfaceView 的画面在独立
        // Surface 上，View.setAlpha 只作用于占位层，部分机型（含 Android 10+ 国产
        // ROM）合成时不乘该 alpha 导致调节无效。GL 内乘 alpha 对所有机型统一生效。
        renderer?.setOpacity(alpha)
        // 保留 View alpha 作为视觉辅助（GL 内已覆盖全部机型，双保险）
        if (::glSurfaceView.isInitialized) glSurfaceView.alpha = alpha
    }

    /** 当前人物悬浮窗在屏幕上的矩形（位置由 layoutParams 表达）。 */
    private fun anchorRect(): Rect {
        val p = layoutParams ?: return Rect()
        return Rect(p.x, p.y, p.x + p.width, p.y + p.height)
    }

    /** 人物悬浮窗被拖动/缩放后，同步气泡、菜单与透明度面板的位置。 */
    private fun repositionOverlayAnchors() {
        val r = anchorRect()
        bubbleWindow?.setAnchor(r)
        menuWindow?.takeIf { it.isVisible }?.reposition(r)
        alphaWindow?.takeIf { it.isVisible }?.reposition(r)
    }

    private fun showMenu() {
        menuWindow?.show(anchorRect())
    }

    /**
     * 轻触人物悬浮窗：
     * - 菜单开着 → 任意轻触收起菜单；
     * - 双击（[TAP_INTERVAL_MS] 内两击）→ 延迟确认后开菜单；
     * - 快速三连击 → 直接关闭整个悬浮窗（无需打开菜单）。
     */
    private fun onOverlayTap() {
        val now = System.currentTimeMillis()

        // 菜单开着：任何轻触直接收起，并重置连击计数
        if (menuWindow?.isVisible == true) {
            hideMenu()
            lastTapTime = now
            tapCount = 1
            return
        }

        // 连击计数（间隔超过 TAP_INTERVAL_MS 视为新一轮）
        if (now - lastTapTime > TAP_INTERVAL_MS) {
            tapCount = 1
        } else {
            tapCount++
        }
        lastTapTime = now

        when {
            tapCount == 1 -> {
                // 可能是单击：等一个连击窗口，若没有第二击再取诗（避免误触双击/三击时抢跑）
                mainHandler.removeCallbacks(pendingShowPoetry)
                mainHandler.postDelayed(pendingShowPoetry, TAP_INTERVAL_MS)
            }
            tapCount == 2 -> {
                // 已确认不是单击，撤掉待触发的取诗；再等片刻确认不是第三击才开菜单
                mainHandler.removeCallbacks(pendingShowPoetry)
                mainHandler.removeCallbacks(pendingShowMenu)
                mainHandler.postDelayed(pendingShowMenu, TAP_CONFIRM_MS)
            }
            tapCount >= 3 -> {
                mainHandler.removeCallbacks(pendingShowPoetry)
                mainHandler.removeCallbacks(pendingShowMenu)
                Log.d(TAG, "Triple-tap: closing overlay")
                stopSelf()
            }
        }
    }

    /**
     * 单击取诗：仅当门控放行时执行。取文在 [ClickPoetryFetcher] 的两层超时预算内进行，
     * 检索线命中后还要过 [ClickPoetrySummarizer] 的一次性总结（≤60 字，人工裁决
     * 2026-10-18），命中则以气泡展示并按悬浮窗语音开关朗读。
     *
     * 失败档（人工裁决 2026-10-18）：随机线失败静默回退（取文侧留日志）；
     * 检索线失败（含命中后总结失败）报错——悬浮窗没有分区语音可交还，
     * 报错落成气泡文本，与主界面同档不同形；不静默念检索原文。
     */
    private fun showTapPoetry() {
        val container = (applicationContext as? MeaPetApplication)?.container ?: return
        // 与主界面共用同一道门控：线路选择 + 开发者选项概率（0=从不，100=每次）
        val line = container.clickPoetryGate()
        if (line == com.meapet.mobile.content.ClickPoetryLine.NONE) return
        poetryJob?.cancel()
        poetryJob = serviceScope.launch {
            if (line == com.meapet.mobile.content.ClickPoetryLine.SEARCH) {
                val keywords = container.settingsManager.getClickPoetrySearchKeywords()
                val search = container.clickPoetryFetcher.fetchCrawler(keywords)
                val outcome = if (search.ok) {
                    container.clickPoetrySummarizer.summarize(checkNotNull(search.line))
                } else {
                    search
                }
                val text = outcome.line
                if (text != null) {
                    bubbleWindow?.addBubble(text)
                    speakOverlay(text)
                } else {
                    bubbleWindow?.addBubble(
                        getString(R.string.poetry_search_line_failed, outcome.failureReason.orEmpty().take(60))
                    )
                }
            } else {
                val text = container.clickPoetryFetcher.fetch() ?: return@launch
                bubbleWindow?.addBubble(text)
                speakOverlay(text)
            }
        }
    }

    private fun speakOverlay(text: String) {
        val container = (applicationContext as? MeaPetApplication)?.container ?: return
        container.ttsManager.speak(
            com.meapet.mobile.chat.ChatMessage(
                role = com.meapet.mobile.chat.ChatRole.assistant,
                content = text
            ),
            com.meapet.mobile.tts.TtsManager.Source.OVERLAY
        )
    }

    private fun hideMenu() {
        menuWindow?.hide()
    }

    /** 输入框可见则隐藏，隐藏则显示（菜单项"唤起输入框"的 toggle 语义）。 */
    private fun toggleInputWindow() {
        if (inputWindow?.isVisible == true) inputWindow?.hide() else inputWindow?.show(anchorRect())
    }

    /** 从悬浮窗输入框发送消息：走主界面同一个 chat 包，回复以气泡展示。 */
    private fun sendFromOverlay(text: String) {
        val container = (applicationContext as? MeaPetApplication)?.container ?: return
        inputWindow?.setSending(true)
        serviceScope.launch {
            // sendMessage 内部已 withContext(IO)，返回后回到 Main 直接更新 UI
            val result = container.chatService.sendMessage(text)
            inputWindow?.setSending(false)
            result.fold(
                onSuccess = { (_, assistant) ->
                    inputWindow?.clearText()
                    bubbleWindow?.addBubble(assistant.content)
                    // 悬浮窗语音（模型就绪且开关开启时才真正发声，否则静默跳过）
                    container.ttsManager.speak(assistant, com.meapet.mobile.tts.TtsManager.Source.OVERLAY)
                },
                onFailure = { e ->
                    Log.w(TAG, "Overlay send failed: ${e.message}")
                    bubbleWindow?.addBubble(
                        getString(
                            R.string.overlay_bubble_send_fail,
                            e.message ?: getString(R.string.overlay_bubble_unknown_error)
                        )
                    )
                }
            )
        }
    }

    /**
     * 双击菜单「识屏」：即时读一次当前前台屏幕，读到就并入一条消息发出、回复进气泡。
     *
     * 走 [com.meapet.mobile.screen.ScreenAskFlow]（与聊天页关键词同一条编排）：
     * 路由决定是本地读字、整屏直发，还是识图模型先出描述；云端失败这一次自动落本地并提示。
     * 读不到（黑名单 / 熄屏 / 未连接 / 聚焦窗是自家 / 空屏）给一句简短气泡——显式触发须有反馈。
     */
    private fun triggerScreenRecognitionFromOverlay() {
        val container = (applicationContext as? MeaPetApplication)?.container ?: return
        serviceScope.launch {
            val userMessage = ChatMessage(
                role = ChatRole.user,
                content = getString(R.string.overlay_screen_ask_menu_msg)
            )
            when (val outcome = container.screenAskFlow.askAndSend(userMessage, ask = null)) {
                is ScreenAskOutcome.Replied -> {
                    if (outcome.fellBackLocal) {
                        bubbleWindow?.addBubble(getString(R.string.overlay_bubble_vision_fallback_local))
                    }
                    bubbleWindow?.addBubble(outcome.assistant.content)
                    container.ttsManager.speak(outcome.assistant, com.meapet.mobile.tts.TtsManager.Source.OVERLAY)
                }
                is ScreenAskOutcome.NotRead -> bubbleWindow?.addBubble(
                    when (outcome.read) {
                        ScreenRead.MasterOff -> getString(R.string.overlay_bubble_screen_master_off)
                        ScreenRead.Blacklisted -> getString(R.string.overlay_bubble_screen_blacklisted)
                        ScreenRead.SelfWindow -> getString(R.string.overlay_bubble_screen_self_window)
                        ScreenRead.NotInteractive -> getString(R.string.overlay_bubble_screen_not_interactive)
                        // 「未连接」有两种病，下一步完全不同：系统那一格没开，还是开了却绑不上
                        // （system_server 每进程服务连接数占满）。到这一步服务必然不在场，
                        // 所以只看授权串那一半。
                        ScreenRead.ServiceUnavailable -> when (
                            ScreenRecognitionAccess.stateOf(
                                applicationContext,
                                container.screenRecognitionController.isServiceAttached,
                            )
                        ) {
                            ScreenRecognitionAccess.ServiceState.ENABLED_NOT_BOUND ->
                                getString(R.string.overlay_bubble_screen_enabled_not_bound)
                            else -> getString(R.string.overlay_bubble_screen_service_unavailable)
                        }
                        else -> getString(R.string.overlay_bubble_screen_no_text)
                    }
                )
                is ScreenAskOutcome.Failed -> bubbleWindow?.addBubble(
                    getString(
                        R.string.overlay_bubble_send_fail,
                        outcome.error.message ?: getString(R.string.overlay_bubble_unknown_error)
                    )
                )
            }
        }
    }

    /**
     * 双击菜单「启动无障碍」：经 Shizuku 以 shell 身份补写识屏无障碍启用串（追加式 + 回读校验），
     * 见 [ShizukuA11y]。结果进气泡，四档各一句话——显式动作必须有反馈；不做任何无声重试。
     */
    private fun enableAccessibilityFromOverlay() {
        val container = (applicationContext as? MeaPetApplication)?.container ?: return
        val attached = container.screenRecognitionController.isServiceAttached
        serviceScope.launch {
            val outcome = ShizukuA11y.run(applicationContext, attached)
            Log.i(
                TAG, "启动无障碍：$outcome" +
                    (ShizukuA11y.lastFailureReason?.let { "（$it）" } ?: "")
            )
            // 手动急救成功=本机又确认过服务在场，旗标置位（与 onServiceConnected 同语义）
            if (outcome == ShizukuA11y.Outcome.ENABLED || outcome == ShizukuA11y.Outcome.ALREADY_ON) {
                container.applicationScope.launch {
                    container.settingsManager.setScreenA11yEverEnabled(true)
                }
            }
            bubbleWindow?.addBubble(
                when (outcome) {
                    ShizukuA11y.Outcome.ENABLED -> getString(R.string.overlay_bubble_a11y_enabled)
                    ShizukuA11y.Outcome.ALREADY_ON -> getString(R.string.overlay_bubble_a11y_already_on)
                    ShizukuA11y.Outcome.SHIZUKU_UNAVAILABLE -> getString(R.string.overlay_bubble_a11y_need_shizuku)
                    ShizukuA11y.Outcome.WRITE_FAILED -> getString(R.string.overlay_bubble_a11y_write_failed)
                }
            )
        }
    }
}
