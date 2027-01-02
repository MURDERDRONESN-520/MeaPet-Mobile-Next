/*
 * Copyright (c) 2026 llz121517
 * Copyright (c) 2026 FlexiAtom
 * Copyright (c) 2026 白喵喵喵喵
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

package com.meapet.mobile.live2d.overlay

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
import com.meapet.mobile.core.AppForegroundState
import com.meapet.mobile.screen.dlc.ToolboxCapabilities
import com.meapet.mobile.R
import com.meapet.mobile.live2d.Live2dDelegate
import com.meapet.mobile.live2d.Live2dRenderState
import com.meapet.mobile.live2d.Live2dSupport
import com.meapet.mobile.chat.ChatMessage
import com.meapet.mobile.chat.ChatRole
import com.meapet.mobile.settings.SettingsManager
import com.meapet.mobile.screen.ScreenCaptureGuard
import com.meapet.mobile.screen.ScreenRecognitionAccess
import com.meapet.mobile.app.AppContainer
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.first
import kotlin.random.Random
import com.meapet.mobile.screen.ScreenAskOutcome
import com.meapet.mobile.screen.ScreenRead
import com.meapet.mobile.screen.SelfCaptureShield
import com.meapet.mobile.screen.RegionSelectView
import com.meapet.mobile.screen.fps.FpsReader
import com.meapet.mobile.shizuku.ManagedPermission
import com.meapet.mobile.shizuku.ShizukuA11y
import com.meapet.mobile.shizuku.ShizukuAutoGrant
import com.meapet.mobile.stellar.PrivilegedShell
import com.meapet.mobile.live2d.core.PetRenderBackend
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.io.File
import kotlinx.coroutines.withContext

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

        /** 连击判定时间窗，ms（两次轻触间隔超过则重新计数）。 */
        private const val TAP_INTERVAL_MS = 500L

        /** 双击后延迟开菜单的确认时长，ms——留出时间判断是否会有第三击（三击关悬浮窗）。 */
        private const val TAP_CONFIRM_MS = 250L

        /** 连续轻触达到该数 → 弹「要锁定悬浮窗吗」（overlay-touch-lock，用户 2026-12-26 要求）。 */
        private const val LOCK_TAP_COUNT = 5

        /** 编辑模式四角手柄的命中半径（dp）——画得小、命中判定放宽，手指够得着。 */
        private const val EDIT_CORNER_HIT_DP = 36f

        /** 编辑模式四角手柄的绘制边长（dp）。 */
        private const val EDIT_HANDLE_DP = 14f

        /** 编辑模式里「窗内轻触」的位移上限（dp），超过算拖不算点。 */
        private const val EDIT_TAP_SLOP_DP = 24f

        /** 全局触摸（getevent）算「轻触」的最长按下时长（ms），超过不算点窗外。 */
        private const val GLOBAL_TAP_MAX_MS = 400L

        /** 内容框四周留白基数（dp）；实际 pad 取 max(本值, 2×实测待机振幅)。 */
        private const val CONTENT_PAD_DP = 8f

        /** 默认基准窗高度（dp）——「立绘缩放」这一格就是以它为 1.0 倍。 */
        private const val OVERLAY_DEFAULT_HEIGHT_DP = 218f

        /**
         * 起窗（M 迁移 12-26）：窗不再是前台服务——常驻前台只剩保活机器
         * （`keepalive.KeepAliveService`，由 `PetKeepAlive` 按注册表起）。
         * 起窗只发生在 Activity 前台（`toggleOverlay`/`startOverlayAndGoBack` 皆 UI 交互），
         * 后台起限制不适用，故 `startService` 即可。调用方须先 acquire 窗需求（见 MainActivity）。
         */
        fun start(context: Context) {
            context.startService(Intent(context, FloatingLive2dService::class.java))
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, FloatingLive2dService::class.java))
        }

        /** 当前在位的窗宿主；M3 后周期识屏实例通过它把结果送进气泡/TTS，不持有 Service 引用。 */
        @Volatile
        private var activeInstance: FloatingLive2dService? = null

        /**
         * 周期识屏的呈现通道入口（M3 收编：节拍与闸链归 `CycleScreenInstance` / `InitiativePacer`，
         * 本服务退化为呈现宿主）。无窗时仍跑 `screenAskFlow.askAndSend`（历史照落、API 照发），
         * 只是没有气泡/TTS 可呈——「旧两实例获独立生命周期」的直接后果。
         */
        suspend fun runAutoScreenOnce(container: com.meapet.mobile.app.AppContainer) {
            val host = activeInstance
            val userMessage = ChatMessage(
                role = ChatRole.user,
                content = (host ?: container.appContext).getString(R.string.overlay_screen_ask_auto_msg)
            )
            when (val outcome = container.screenAskFlow.askAndSend(userMessage, ask = null)) {
                is ScreenAskOutcome.Replied -> {
                    host?.bubbleWindow?.addBubble(outcome.assistant.content)
                    container.ttsManager.speak(
                        outcome.assistant,
                        com.meapet.mobile.tts.TtsManager.Source.OVERLAY
                    )
                }
                else -> Unit
            }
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
     * 悬浮窗规格（比例 / 窗高 / 立绘高 / 启用自动）。
     * 设置页与手势写的是同一份真值，服务这边只认这一份。
     */
    private var spec = SettingsManager.OverlayWinSpec(0f, 0f, 0f, 0f, true)

    /**
     * 内容框 clip 单位（overlay-pinch-zoom-gone）。后端已用 fit_transform 把内容 bbox 映满离屏纹理，
     * 所以满幅离屏框 [OverlayContentFit.squareCanvas] 就是"模型本身"，与主界面同口径——
     * **开窗即有**，不再等 GL 采样（旧实现靠探针量测才有值，导致每次开窗 8s 内两指缩放空转）。
     * 首次量测只回填三件到 spec，不再覆盖本框；相对旧采样框口径变化使立绘尺寸一次性缩小约 10%
     * （人裁：算初始化，可接受）。
     */
    private var measuredUnits: OverlayContentFit.Units? = OverlayContentFit.squareCanvas()
    private var measuredBoxHDp = 0f
    private var measuredArtHDp = 0f
    private var measuredRatio = 0f

    /** 捏合起点快照，用来把连续的距离比换算成绝对 dp（不逐帧累积，避免漂移）。 */
    private var pinchStartArtHDp = 0f
    private var pinchStartWinHDp = 0f

    /** 主线程 Handler（延迟任务：开菜单确认等）。 */
    private val mainHandler = android.os.Handler(android.os.Looper.getMainLooper())

    /**
     * 菜单意图状态机（单指串行）：一根手指的连续操作天然串行，所有"显示/关闭菜单"意图
     * 收敛到这一个状态 + 一个决策出口，新意图作废旧意图——这是替代"多个 postDelayed 各自触发"
     * 的根本修法，杜绝"关闭后残留的延迟 show 把菜单拉回"造成的随机闪现。
     * - HIDDEN：菜单未显示；
     * - PENDING：双击已确认、等 TAP_CONFIRM_MS 后显示（期间任何关闭意图都会取消它）；
     * - OPEN：菜单已显示。
     */
    private enum class MenuPhase { HIDDEN, PENDING, OPEN }
    @Volatile private var menuPhase = MenuPhase.HIDDEN

    /** 延迟显示意图：执行时校验 phase 仍是 PENDING——关闭意图会改掉 phase，使这个 Runnable 失效。 */
    private val pendingShowMenu = Runnable {
        if (menuPhase == MenuPhase.PENDING) {
            menuPhase = MenuPhase.OPEN
            menuWindow?.show(anchorRect())
        }
    }

    /** 轻触计数与时间戳（区分双击开菜单 / 三击关悬浮窗 / 五连击问锁定）。 */
    private var lastTapTime = 0L
    private var tapCount = 0

    /**
     * 连击裁决（第 3 击起挂起）：等连击窗口过去再看最终计数——
     * ==3 关悬浮窗（旧语义，只是延后一个窗口判定）；>= [LOCK_TAP_COUNT] 问是否锁定；4 是歧义区间，什么都不做。
     * 不即时关是为了给五连击留出判定空间（否则第 3 击就把窗关了，永远数不到 5）。
     */
    private val pendingBurstResolve = Runnable {
        when {
            tapCount >= LOCK_TAP_COUNT -> askLockOverlay()
            tapCount == 3 -> {
                closeMenuIntent()
                mainHandler.removeCallbacks(pendingShowPoetry)
                Log.d(TAG, "Triple-tap: closing overlay")
                // 主动关窗 = 真退出的一种（I7 人裁 2026-12-28），旗标落假：下次 BOOT 不复活。
                markOverlayPresent(false)
                stopSelf()
            }
            else -> Unit
        }
        tapCount = 0
    }

    /**
     * 单击取诗：首击后等 [TAP_INTERVAL_MS] 确认不是双击/三击再触发（延迟确认，与双击开菜单同模式）。
     * 启用与否在 [showTapPoetry] 内查设置（同步读内存快照，无磁盘 IO）。
     */
    private val pendingShowPoetry = Runnable { showTapPoetry() }

    /** 取诗在途任务：连击升级成菜单/关闭、或服务销毁时取消，避免旧请求结果盖到窗上。 */
    private var poetryJob: kotlinx.coroutines.Job? = null

    /** 悬浮窗子窗口相关协程作用域（Main），onDestroy 时取消。 */
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    /** fa-asr 端侧语音输入编排（串采音→VAD→识别）。模型就绪/装载态在回调里实时判，不在构造期判。 */
    private val asrController: com.meapet.mobile.asr.AsrController? by lazy {
        val container = (applicationContext as? MeaPetApplication)?.container
        if (container == null) null
        else com.meapet.mobile.asr.AsrController(
            scope = serviceScope,
            callbackScope = serviceScope,
            modelDirPath = container.asrModelManager.modelDirPath(),
            onSegment = { text ->
                val container = (applicationContext as? MeaPetApplication)?.container
                if (container?.settingsManager?.isAsrOnlyFill() != false) {
                    // 仅填写（默认）：结果进输入框不自动发送，与 talk-to-mea 口径一致
                    inputWindow?.let { win ->
                        if (!win.isVisible) win.show(anchorRect())
                        if (win.setIfEmpty(text) != true) {
                            // 已有草稿则写剪贴板，保住两头
                            val clip = android.content.ClipData.newPlainText("MeaPet asr", text)
                            (getSystemService(android.content.Context.CLIPBOARD_SERVICE)
                                as? android.content.ClipboardManager)?.setPrimaryClip(clip)
                            android.widget.Toast.makeText(
                                this@FloatingLive2dService,
                                R.string.talk_to_mea_draft_kept,
                                android.widget.Toast.LENGTH_SHORT,
                            ).show()
                        }
                    }
                } else {
                    sendFromOverlay(text)  // 关闭仅填写 = 识别后自动发送
                }
            },
            onStopSpeech = {
                container.ttsManager.stop()   // AEC 降级：停念再录（停 TTS 不打断 LLM）
                true
            },
            onState = { state ->
                // 反馈落在输入框占位本体（整条替换为「正在录音」/「识别中」），不靠变色——
                // 变色处正是手指按住的位置，按住即被遮。
                inputWindow?.setAsrPhase(state)
                when (state) {
                    com.meapet.mobile.asr.AsrController.State.Listening ->
                        bubbleWindow?.addBubble(getString(R.string.asr_state_listening))
                    is com.meapet.mobile.asr.AsrController.State.Error ->
                        bubbleWindow?.addBubble(getString(R.string.asr_state_error))
                    else -> Unit
                }
            },
        )
    }

    // ----- 悬浮窗子窗口：菜单 / 输入框 / 气泡回复 -----
    private var menuWindow: OverlayMenuWindow? = null
    private var inputWindow: OverlayInputWindow? = null
    private var bubbleWindow: OverlayBubbleWindow? = null
    private var alphaWindow: OverlayAlphaWindow? = null
    /** fa-screen-translate 译文贴图覆盖层（截屏前由 shield 清掉，防被 OCR 读回）。 */
    private var translationOverlay: com.meapet.mobile.tts.translation.TranslationOverlay? = null

    /** fps-overlay-dlc：FPS 读数窗 + 采样循环（点击小工具「FPS读数」toggle）。 */
    private var fpsWindow: OverlayFpsWindow? = null
    private var fpsLoop: Job? = null
    @Volatile private var fpsInFlight = false
    /** 上一次 gfxinfo 采样（帧数 + 时间），用于两次取差算 FPS。 */
    private var lastFpsSample: Pair<Int, Long>? = null

    /** 麦克风「按住说话」是否仍按住：异步补录音权限期间用户可能已松手，补完据此决定是否 start。 */
    @Volatile private var voiceHeld = false
    /** 在途的录音权限补全 job：松手时取消，避免补完才 start 导致录音无人 stop。 */
    private var voiceEnsureJob: Job? = null

    /** Live2D 悬浮窗当前透明度（内存态，不保存）。 */
    private var overlayAlpha = 1f

    // ── 触摸穿透锁定（overlay-touch-lock）与边框编辑模式 ──
    /** 当前窗是否带 FLAG_NOT_TOUCHABLE（建窗时读设置；变更靠 [observeOverlayTouchLock] 重建）。 */
    @Volatile
    private var overlayTouchLocked = false

    /** 「要锁定悬浮窗吗」询问窗（五连击触发；null = 没在显示）。 */
    private var lockAskWindow: OverlayLockAskWindow? = null

    // ── 应用前后台 ↔ 悬浮窗显隐（人裁 2026-12-31：进应用取消显示，退出应用重新显示）──
    // 只摘/挂窗口视图，服务不销毁、模型不重载（后端单例一直装着）。摘窗用与锁定重建
    // 完全相同的收尾顺序（releaseModel → onPause → removeView），挂窗 = 重建新视图——
    // 不碰「同一 GLSurfaceView 分离后重挂」这种没验证过的行为。
    /** createFloatingWindow 跑过没有（= 窗口视图存在过）。首建被前台推迟时为 false。 */
    private var windowCreated = false
    /** 初始建窗通道（createFloatingWindowWithPalette）跑完没有——前后台观察者等它置位才接管，
     *  避免抢在 awaitLoaded 之前建窗（形象定源/设置快照都没就绪）。 */
    private var initialWindowPassDone = false

    /** Screen-density conversion cache */
    private var _density = 0f
    private val density: Float get() {
        if (_density == 0f) _density = resources.displayMetrics.density
        return _density
    }

    // ── 跟随手指（overlay-touch-follow）──────────────────
    /** 跟手开关（设置里那格，默认开；变更时经 [observeOverlayTouchFollow] 同步进来）。 */
    @Volatile private var touchFollowEnabled = true

    /**
     * 当前视线状态（平滑后的 dx/dy，-1..1，dy 向上为正）。
     * 主线程写、GL 线程不需要读——写的时候直接调 [PetRenderBackend.setLook]（JNI 侧有锁）。
     */
    @Volatile private var lookX = 0f
    @Volatile private var lookY = 0f

    /** 全局触摸流（getevent）的会话 job；无 Shizuku 授权时为 null。 */
    private var globalTouchJob: Job? = null
    /**
     * 全局触摸的「主触屏」设备路径（第一次见到有 X/Y 帧的设备；之后再见到别台设备的帧就忽略）。
     *
     * `getevent -l` 是多设备混流：手写笔、虚拟面板、外接触屏都可能带 `ABS_MT_POSITION_X/Y`。
     * 只认第一台真的发了坐标的设备（就是用户手指用的那块触屏），避免别台设备的坐标把视线拽偏。
     * 旧实现不看设备，A 设备的 X 和 B 设备的 Y 还会被拼成同一帧。
     */
    @Volatile private var touchDevice: String = ""
    /** 每台设备实测过的坐标最大值（设备原始值；稀疏映射，IO 线程写、IO 线程读）。 */
    private var touchObservedMaxX = HashMap<String, Int>()
    private var touchObservedMaxY = HashMap<String, Int>()
    /** 每台设备在 `getevent -i` 里读到的 ABS_MT_POSITION_X/Y 最大值。 */
    private val touchDeviceMaxX = HashMap<String, Int>()
    private val touchDeviceMaxY = HashMap<String, Int>()
    /** 全局触摸坐标的最大值（所有设备里取最大，兼容旧的「X/Y 各一个 max」口径；0 = 未知）。 */
    @Volatile private var touchMaxX = 0
    @Volatile private var touchMaxY = 0
    /** 全局触摸最近一次按下时刻（ms）与最近位置（px；-1 = 还没收到过坐标）。映射函数给 Float，这里跟着用 Float。 */
    @Volatile private var globalTouchDownAtMs = 0L
    @Volatile private var globalLastTouchPx = -1f
    @Volatile private var globalLastTouchPy = -1f
    /** 本次悬浮窗生命周期内是否已经提示过「没 Shizuku 授权，全局跟手不可用」（只提醒一次）。 */
    private var touchFollowNoticeShown = false

    // ── 窗口位置快照（0.5s 轮询刷新） ────────────────────
    /**
     * 悬浮窗位置快照（`layoutParams.x/y/width/height`）。每 0.5 秒在窗口线程读一次
     * （`startWindowPosPolling`）。getevent 在 IO 线程读这 4 个字段算相对方位——不直接
     * 跨线程读 `WindowManager.LayoutParams`（那是可变对象，主线程可能正在改它）。
     */
    @Volatile private var winSnapX = 0
    @Volatile private var winSnapY = 0
    @Volatile private var winSnapW = 0
    @Volatile private var winSnapH = 0

    /** 0.5 秒位置轮询 job（窗口建好后启动，onDestroy 取消）。 */
    private var windowPosPollJob: Job? = null

    // ── 悬浮窗位置持久化（overlay-position-persist，用户 2026-12-26 要求）──
    // 「固定文件」：files/overlay_window_position.json，存窗口左上角的屏幕比例坐标（xRatio/yRatio）。
    // 为什么存比例不存像素：跨分辨率/横竖屏还原时比例更稳。大小不在这里——它归 spec
    // （winHDp/ratio 已由 persistSpec 落 DataStore），这里只补位置这块缺口。
    // 落盘时机：0.5s 轮询差量写（拖动中最多每 0.5s 一笔，停手后最后一笔即终值）+ 重建/销毁立即写。
    private var lastSavedPosX = Int.MIN_VALUE
    private var lastSavedPosY = Int.MIN_VALUE

    private fun savedPositionFile(): File = File(filesDir, "overlay_window_position.json")

    /** 读上次位置（屏幕比例）；没有/坏了给 null（调用方回出厂位）。 */
    private fun loadSavedPositionRatio(): Pair<Float, Float>? = try {
        val f = savedPositionFile()
        if (!f.isFile) null
        else {
            val o = JSONObject(f.readText())
            val xr = o.optDouble("xRatio", Double.NaN).toFloat()
            val yr = o.optDouble("yRatio", Double.NaN).toFloat()
            if (xr.isNaN() || yr.isNaN() || xr < 0f || xr > 1f || yr < 0f || yr > 1f) null else xr to yr
        }
    } catch (_: Exception) {
        null
    }

    /** 把当前位置写进固定文件（与上次相同则跳过——轮询每 0.5s 都调，不能每拍都写盘）。 */
    private fun savePositionNow(x: Int, y: Int) {
        if (x == lastSavedPosX && y == lastSavedPosY) return
        lastSavedPosX = x
        lastSavedPosY = y
        val dm = resources.displayMetrics
        val w = dm.widthPixels.coerceAtLeast(1)
        val h = dm.heightPixels.coerceAtLeast(1)
        runCatching {
            val o = JSONObject()
            o.put("xRatio", x.toFloat() / w)
            o.put("yRatio", y.toFloat() / h)
            savedPositionFile().writeText(o.toString())
        }
    }

    /**
     * 每 0.5 秒把 `layoutParams` 的 x/y/w/h 抄进快照字段（[winSnapX] 等），
     * 让 IO 线程的 getevent 回调读到一致的窗口位置。
     *
     * 用户 2026-12-19 明确要求「每隔 0.5 秒获取一次自己的位置」——这里照做：
     * 虽然等 drag 分支会原地修改 `layoutParams`，但直接跨线程读它不安全，
     * 定期快照保证 getevent 读到的总是 0.5 秒内的最新值。
     */
    private fun startWindowPosPolling() {
        if (windowPosPollJob?.isActive == true) return
        windowPosPollJob = serviceScope.launch {
            while (isActive) {
                val lp = layoutParams
                if (lp != null) {
                    winSnapX = lp.x
                    winSnapY = lp.y
                    winSnapW = lp.width
                    winSnapH = lp.height
                    // 位置变了就落盘（差量在 savePositionNow 里挡着，没动不写）
                    savePositionNow(lp.x, lp.y)
                }
                delay(500L)
            }
        }
    }

    private fun stopWindowPosPolling() {
        windowPosPollJob?.cancel()
        windowPosPollJob = null
    }

    /** 主线程调用：把 `layoutParams` 的当前位置立即抄进快照（拖动路径即时响应）。 */
    private fun refreshWinSnap() {
        val lp = layoutParams ?: return
        winSnapX = lp.x
        winSnapY = lp.y
        winSnapW = lp.width
        winSnapH = lp.height
    }

    /** 读快照；快照还是 0（轮询第一拍还没跑）时退回当前 layoutParams。 */
    private fun winSnap(): IntArray {
        if (winSnapW > 0 && winSnapH > 0) return intArrayOf(winSnapX, winSnapY, winSnapW, winSnapH)
        val lp = layoutParams ?: return intArrayOf(0, 0, 0, 0)
        return intArrayOf(lp.x, lp.y, lp.width, lp.height)
    }

    /** 触摸/手势处理器（拖动 / 捏合 / 轻触判定）。 */
    private val touchHandler by lazy {
        OverlayTouchHandler(
            density = density,
            resources = resources,
            layoutParams = { layoutParams },
            windowManager = { windowManager },
            glSurfaceView = { if (::glSurfaceView.isInitialized) glSurfaceView else null },
            onWindowChanged = { refreshWinSnap(); repositionOverlayAnchors(); syncBoundsSize() },
            onTap = { onOverlayTap() },
            onArtPinchStart = { beginArtPinch() },
            onArtPinchRatio = { r -> onArtPinch(r) },
            onArtPinchEnd = { endArtPinch() },
            onWinPinchStart = { beginWindowPinch() },
            onWinPinchEnd = { r -> endWindowPinch(r) },
            // 窗口内触摸 → 跟随手指（屏幕坐标的 rawX/rawY；与 getevent 全局流同一套映射）
            onTouchPosition = { x, y, down -> onFingerPosition(x, y, down) },
            // 长按（overlay-edit-mode）：长按 500ms 进入边框编辑模式（四角手柄调大小）。
            // 进入后当前手势移交给 handleEditTouch（glSurfaceView 入口按 editMode 分叉），
            // drag/end 两个回调不再有事可做——事件不走这里了。
            onLongPressStart = { enterEditMode() },
            onLongPressDrag = { },
            onLongPressEnd = { }
        )
    }

    /** 手指在屏幕上的位置（像素）→ 更新视线目标（平滑在 [ensureLookPump] 里跑）。 */
    private fun onFingerPosition(screenX: Float, screenY: Float, down: Boolean) {
        if (!touchFollowEnabled) return
        if (down) {
            val lp = layoutParams
            val dm = resources.displayMetrics
            if (lp != null) {
                val (dx, dy) = OverlayTouchLook.mapToLook(
                    fingerX = screenX, fingerY = screenY,
                    winX = lp.x, winY = lp.y, winW = lp.width, winH = lp.height,
                    screenW = dm.widthPixels, screenH = dm.heightPixels,
                )
                pendingLookX = dx
                pendingLookY = dy
            }
        } else {
            pendingLookX = 0f
            pendingLookY = 0f
        }
        ensureLookPump()
    }

    /** 视线目标（[ensureLookPump] 每帧向它平滑推进）。主线程写、主线程读。 */
    @Volatile private var pendingLookX = 0f
    @Volatile private var pendingLookY = 0f

    /**
     * 视线平滑推手：每帧把 [lookX]/[lookY] 向 [pendingLookX]/[pendingLookY] 推一步并写入
     * 渲染后端。松手后目标为 0，会一路平滑回中直到归一，最后一次写 0 后停下。
     */
    private var lookPumpJob: Job? = null

    /**
     * 视线泵：**常驻**在主线程循环（16ms 一拍），把 [lookX]/[lookY] 向 [pendingLookX]/
     * [pendingLookY] 平滑推进并写入渲染后端。
     *
     * 常驻而非「有事才起、归中就停」：getevent 的 IO 回调只改 pending（不切主线程、
     * 不走 withContext），泵自己统一把变化送进 setLook；归中时也继续跑（每拍比对
     * lookX==pending 即空转，无 JNI 调用，开销可以忽略），省掉唤醒/取消竞态。
     */
    private fun ensureLookPump() {
        if (lookPumpJob?.isActive == true) return
        lookPumpJob = serviceScope.launch {
            while (isActive) {
                val tx = pendingLookX
                val ty = pendingLookY
                if (tx != lookX || ty != lookY) {
                    val nx = OverlayTouchLook.smooth(lookX, tx)
                    val ny = OverlayTouchLook.smooth(lookY, ty)
                    // 距目标已小于 REST_EPSILON 就直接吸到目标，避免永远追浮点尾巴
                    val finX = if (kotlin.math.abs(tx - nx) < OverlayTouchLook.REST_EPSILON) tx else nx
                    val finY = if (kotlin.math.abs(ty - ny) < OverlayTouchLook.REST_EPSILON) ty else ny
                    lookX = finX; lookY = finY
                    PetRenderBackend.setLook(finX, finY, fromOverlay = true)
                }
                delay(16L)
            }
        }
    }

    /**
     * 全局触摸流（Shizuku 读 `getevent -l`）→ 手指在屏幕任意位置都能驱动视线。
     *
     * 没 Shizuku 授权 / 拿不到服务 → 不起流，只保留 [onFingerPosition] 的窗口内跟手，
     * 并在气泡里提示一次（不强制、不拦启动）。
     *
     * 多设备口径（2026-12-19 修「只往右偏」）：
     * - `getevent -l` 是所有输入设备的混流（触屏 / 手写笔 / 虚拟面板 …）。[GeteventParser.Accumulator]
     *   已按设备分开攒 X/Y；这里再只认「第一台真的发了坐标的设备」为主触屏，别台设备的帧忽略。
     * - 设备 max 取 `getevent -i` 里**这台设备**的 max；读不到就用这台设备实测过的最大 raw 当 max，
     *   避免把别的设备的小 max 当成自己的把坐标夹死。
     * - 流一结束就把视线目标归零，不会停在最后那个方向。
     */
    private fun startGlobalTouchIfPermitted() {
        if (!touchFollowEnabled) return
        if (globalTouchJob?.isActive == true) return
        // 统一通道路由（用户指令 2027-01「权限共享」）：Stellar 优先、Shizuku 兜底，
        // 两边都没授权才提示（窗口内触摸仍然有效，不强制）。
        if (PrivilegedShell.source(this) == PrivilegedShell.Source.NONE) {
            // 提示一次：全局跟手不可用（窗口内触摸仍然有效，不强制）
            if (!touchFollowNoticeShown) {
                touchFollowNoticeShown = true
                bubbleWindow?.addBubble(getString(R.string.overlay_touch_follow_needs_shizuku))
            }
            return
        }
        globalTouchJob = serviceScope.launch(Dispatchers.IO) {
            // 设备原始坐标的最大值（getevent -i 的 ABS_MT_POSITION_X/Y max，每台设备单独一份）。
            // 设备 max 拿不到时由 TouchMapping.rawToPixelForDevice 用「这台设备实测最大 raw」兜底。
            // 注意：本块在 serviceScope.launch 里，`this` 是 CoroutineScope——Context 必须显式
            // this@FloatingLive2dService（CI 编译错实测踩过）。
            val info = runCatching { PrivilegedShell.readDeviceMaxes(this@FloatingLive2dService) }.getOrNull()
            if (info != null) {
                touchDeviceMaxX.clear(); touchDeviceMaxX.putAll(info.x)
                touchDeviceMaxY.clear(); touchDeviceMaxY.putAll(info.y)
                touchMaxX = info.x.values.maxOrNull() ?: 0
                touchMaxY = info.y.values.maxOrNull() ?: 0
                Log.d(TAG, "getevent device max: x=$touchMaxX y=$touchMaxY (${info.x.size} devices)")
            } else {
                Log.w(TAG, "getevent -i 读不到设备 max，用实测最大 raw 兜底")
            }
            // 每次起流都重新确定主触屏（用户可能换了设备）。上一轮锁定的设备作废。
            touchDevice = ""
            touchObservedMaxX.clear(); touchObservedMaxY.clear()
            val acc = GeteventParser.Accumulator()
            var lastLogMs = 0L
            val started = PrivilegedShell.streamTouch(this@FloatingLive2dService) lineLoop@{ line ->
                val ev = acc.feed(line) ?: return@lineLoop
                if (ev is GeteventParser.Event.TouchDown) {
                    // 只有主触屏的抬手才算（别台设备的抬手不能把主屏上的手指归零）
                    val fromMain = touchDevice.isEmpty() || ev.device == touchDevice ||
                        ev.device == GeteventParser.UNKNOWN_DEVICE
                    if (ev.present && fromMain) {
                        globalTouchDownAtMs = android.os.SystemClock.uptimeMillis()
                        globalLastTouchPx = -1f
                        globalLastTouchPy = -1f
                    }
                    if (!ev.present && fromMain) {
                        pendingLookX = 0f; pendingLookY = 0f
                        // 编辑模式：窗外轻触 → 退出编辑模式（overlay-edit-mode 的「点窗外关闭」；
                        // 依赖本流在跑——Shizuku 授权 + 跟随手指开。没有就靠窗内轻触退出）
                        if (editMode) {
                            mainHandler.post { onGlobalFingerUp() }
                        }
                    }
                    return@lineLoop
                }
                val move = ev as GeteventParser.Event.Move
                if (!touchFollowEnabled) return@lineLoop
                // 锁定主触屏：第一台真的发坐标的设备。别台设备（手写笔/虚拟面板/外接触屏）
                // 的帧直接忽略，避免把视线拽到不该去的地方。
                val dev = move.device
                if (dev.isNotEmpty()) {
                    if (touchDevice.isEmpty()) {
                        touchDevice = dev
                        Log.d(TAG, "跟随手指：锁定触屏设备 $dev")
                    } else if (dev != touchDevice) {
                        return@lineLoop   // 别台设备的帧 → 不处理
                    }
                }
                // 记下这台设备见过的最大 raw（设备 max 未知时的比例尺兜底）
                val omx = maxOf(touchObservedMaxX[dev] ?: 0, move.x)
                val omy = maxOf(touchObservedMaxY[dev] ?: 0, move.y)
                touchObservedMaxX[dev] = omx
                touchObservedMaxY[dev] = omy
                val dm = resources.displayMetrics
                val s = winSnap()
                if (s[2] <= 0 || s[3] <= 0) return@lineLoop
                val mx = touchDeviceMaxX[dev] ?: touchMaxX
                val my = touchDeviceMaxY[dev] ?: touchMaxY
                val px = TouchMapping.rawToPixelForDevice(move.x, mx, omx, dm.widthPixels)
                val py = TouchMapping.rawToPixelForDevice(move.y, my, omy, dm.heightPixels)
                globalLastTouchPx = px
                globalLastTouchPy = py
                val (dx, dy) = OverlayTouchLook.mapToLook(
                    fingerX = px, fingerY = py,
                    winX = s[0], winY = s[1], winW = s[2], winH = s[3],
                    screenW = dm.widthPixels, screenH = dm.heightPixels,
                )
                pendingLookX = dx; pendingLookY = dy
                // 诊断日志：每 1s 一条。定位「只往右偏」时看 raw/max/om/px/win/screen/look 哪一环偏了。
                val now = android.os.SystemClock.uptimeMillis()
                if (now - lastLogMs >= 1000L) {
                    lastLogMs = now
                    Log.d(TAG, "follow raw=(${move.x},${move.y}) max=($mx,$my) om=($omx,$omy) " +
                        "px=($px,$py) win=(${s[0]},${s[1]},${s[2]},${s[3]}) " +
                        "screen=(${dm.widthPixels},${dm.heightPixels}) look=($dx,$dy)")
                }
                // pump 在主线程常驻（ensureLookPump 在 onCreate 已启动），这里只改 pending，不切主线程。
            }
            // 流结束（正常 EOF 或异常）：把视线目标归零，否则会停在最后那个方向（「一直往右偏」的来源之一）
            withContext(Dispatchers.Main.immediate) {
                pendingLookX = 0f; pendingLookY = 0f
            }
            if (!started) {
                // 流没起来（Shizuku 中途失效）：退回窗口内跟手
                withContext(Dispatchers.Main) {
                    if (!touchFollowNoticeShown) {
                        touchFollowNoticeShown = true
                        bubbleWindow?.addBubble(getString(R.string.overlay_touch_follow_needs_shizuku))
                    }
                }
            }
        }
    }

    private fun stopGlobalTouch() {
        globalTouchJob?.cancel()
        globalTouchJob = null
    }

    /**
     * 全局手指抬起（getevent 流，已切回主线程）：编辑模式下、抬手点在窗外且是短按 → 退出编辑模式。
     * 窗内轻触的退出在 [handleEditTouch] 里做；两条路谁先到都行（exitEditMode 幂等）。
     */
    private fun onGlobalFingerUp() {
        if (!editMode) return
        val downAt = globalTouchDownAtMs
        if (downAt != 0L && android.os.SystemClock.uptimeMillis() - downAt > GLOBAL_TAP_MAX_MS) return
        val x = globalLastTouchPx
        val y = globalLastTouchPy
        if (x < 0f || y < 0f) return  // 一个坐标帧都没收到，判不了位置，不动
        val s = winSnap()
        if (s[2] <= 0 || s[3] <= 0) return
        val outside = x < s[0] || x >= s[0] + s[2] || y < s[1] || y >= s[1] + s[3]
        if (outside) exitEditMode()
    }

    /** 订阅「跟随手指」开关：变更时启停全局触摸流，关掉时视线回中。 */
    private fun observeOverlayTouchFollow() {
        val sm = (applicationContext as? MeaPetApplication)?.container?.settingsManager ?: return
        val initial = sm.isOverlayTouchFollow()
        touchFollowEnabled = initial
        var first = true
        serviceScope.launch {
            sm.overlayTouchFollowFlow.collect { enabled ->
                val changed = enabled != touchFollowEnabled
                touchFollowEnabled = enabled
                if (!enabled) {
                    stopGlobalTouch()
                    pendingLookX = 0f; pendingLookY = 0f
                } else if (changed || (!first && globalTouchJob == null)) {
                    // 首次收流（与初值相同）不在这里启动：建窗后由 startGlobalTouchIfPermitted()
                    // 统一拉起，避免 bubbleWindow 还没建好时丢掉「未授权」提示。
                    startGlobalTouchIfPermitted()
                }
                first = false
            }
        }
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
        // I7 入场门（2026-12-29 档1 判红后补）：系统按 `start-requested` / `for connection`
        // 重发 crashed service 时**直接进 onCreate**，绕过 App 侧复活裁决与显式 start 调用方。
        // 契约「谁要用就注册下」——注册表里没有 WINDOW_CONSUMER 声明，就没有真实的开窗意愿：
        // 直接 stopSelf，不建窗、不置 overlayActive（用户主动开窗的三条路均先 acquire 了该需求）。
        val registry = (applicationContext as? MeaPetApplication)?.container?.keepAliveRegistry
        if (registry == null || !registry.activeConsumers().contains(
                com.meapet.mobile.keepalive.PetKeepAlive.WINDOW_CONSUMER
            )
        ) {
            Log.w(TAG, "onCreate dropped: no WINDOW_CONSUMER demand（系统重发服务？无真实开窗意愿）")
            Live2dRenderState.setOverlayActive(false)
            stopSelf()
            return
        }
        // shuttingDown 是共享 StateFlow（全局），上次关闭时置位过；新 Service 必须重置，
        // 否则渲染器每帧开头的 shuttingDown 检查恒为 true → 模型永不加载（透明僵尸窗）
        Live2dRenderState.setShuttingDown(false)
        Live2dRenderState.setOverlayActive(true)
        Live2dRenderState.setRunning(true)
        // 提供 application context，Activity 已销毁时悬浮窗仍能加载模型资源
        Live2dDelegate.getInstance().attachContext(applicationContext)
        // M 迁移（12-26，第十五/十六层裁定的字面执行）：窗降为纯渲染宿主——startForeground 与
        // 常驻通知整体搬家到保活机器（keepalive.KeepAliveService，1002/pet_keepalive）。
        // 无悬浮窗权限时（如权限被用户在后台撤销后服务被重启）直接退出，
        // 否则会留下一个加不上视图/吞触摸的空壳服务
        if (!Settings.canDrawOverlays(this)) {
            Log.w(TAG, "Overlay permission missing, stopping service")
            Live2dRenderState.setOverlayActive(false)
            stopSelf()
            return
        }
        // 32 位 ARM 无 Live2D 原生核心：悬浮窗唯一内容就是模型，没模型就不留透明僵尸窗
        if (!Live2dSupport.isAvailable) {
            Log.w(TAG, "Live2D unavailable on this ABI, overlay not supported; stopping service")
            Live2dRenderState.setOverlayActive(false)
            stopSelf()
            return
        }
        createFloatingWindowWithPalette()
        activeInstance = this
        // 注册截屏自窗排除钩子：OCR 图像通道现无条件取整屏帧，须由本服务（浮层的所有者）
        // 在 takeScreenshot 前摘掉/透明化自家浮层，见 [SelfCaptureShield]。
        (applicationContext as? MeaPetApplication)?.container?.screenRecognitionController?.captureShield = this
        observeOverlayTalkRequest()
        observeOverlaySpeechRequest()
        observeOverlayWinSize()
        observeAsrAvailability()
        observeToolboxAvailability()
        observeOverlayTouchFollow()
        // 合并（murderdrone/main #12）：只取 observeOverlayTouchLock()——窗触摸穿透锁定的
        // 订阅属窗宿主自身状态。observeMusicMedia() 在 M 迁移（12-26）已从窗侧删除，
        // 媒体通知宿主归 keepalive.KeepAliveService，不得回流。
        observeOverlayTouchLock()
        // 应用前后台 ↔ 悬浮窗显隐（人裁 2026-12-31）：进应用摘窗、退应用重建窗
        observeAppForeground()
        ensureLookPump()
    }

    /**
     * 先等设置快照预热完成再建窗。
     *
     * 悬浮窗配色（[OverlayPalette.resolve]）读的是设置内存快照：进程为悬浮窗而冷启动时
     * 快照可能还没就绪，直接建窗会拿到默认主题的配色，而这些窗口长期存活、不会自愈。
     * 预热是毫秒级的 IO，这里只挂起协程等待，不阻塞主线程。
     */
    private fun createFloatingWindowWithPalette() {
        val settings = (application as? MeaPetApplication)?.container?.settingsManager
        serviceScope.launch {
            settings?.awaitLoaded()
            // 形象定源要等 DataStore 快照就绪（pet-form-cold-start-fix）：overlay 首帧 loadModel
            // 读 PetFiles.modelDir，source 没定过时读到内置初值。建窗前先等定源完成，
            // 首帧按真值加载——不闪内置再换。与主界面共用统一后端（PetRenderBackend），同一信号。
            com.meapet.mobile.live2d.PetFormApplier.awaitInitialFormApplied()
            // 触摸穿透锁定是「本次悬浮窗存活期」的状态（用户 2026-12-26 裁）：
            // 悬浮窗一关就回默认（解锁），下次开窗默认可触摸——防止关了再开发现怎么都点不动。
            // 与 onDestroy 的复位成对：这里兜「上次没走 onDestroy（被系统杀/崩溃）」的残留。
            if (settings?.isOverlayTouchLocked() == true) {
                runCatching { settings.setOverlayTouchLocked(false) }
            }
            initialWindowPassDone = true
            if (AppForegroundState.inForeground.value) {
                // 应用在前台 → 暂不建窗（人裁 2026-12-31：进应用取消显示悬浮窗，退出应用重新显示）。
                // observeAppForeground 在应用退出时接管补建。
                Log.d(TAG, "App in foreground: defer floating window creation (will create on app exit)")
            } else {
                createFloatingWindowAndFriends()
            }
            // 0.5 秒窗口位置轮询（用户 2026-12-19 要求）：让 getevent 的 IO 回调能读到
            // 最新的窗口位置快照，而不是跨线程读 layoutParams。
            startWindowPosPolling()
        }
    }

    /** 窗 + 子窗 + 全局触摸流：窗要显示时需一起建好的一套（windowCreated 幂等闸）。 */
    private fun createFloatingWindowAndFriends() {
        if (windowCreated) return
        createFloatingWindow()
        initOverlayWindows()
        // 全局触摸流要等窗口和 bubbleWindow 都建好（没有 bubbleWindow 时提示无处可挂）
        startGlobalTouchIfPermitted()
    }

    /**
     * 订阅应用前后台（人裁 2026-12-31）：进前台 → 摘窗；退前台 → 重建窗。
     * 等初始建窗通道（initialWindowPassDone）跑完才接管——首建归
     * createFloatingWindowWithPalette（它等设置/形象定源就绪），观察者只管后续切换。
     */
    private fun observeAppForeground() {
        serviceScope.launch {
            AppForegroundState.inForeground.collect { fg ->
                if (!initialWindowPassDone) return@collect
                if (!Live2dRenderState.overlayActive.value) return@collect
                if (fg) hideFloatingWindow() else showFloatingWindow()
            }
        }
    }

    /** 摘窗（应用进前台）：与锁定重建同一收尾顺序——GL 线程先释放模型资源、再暂停、延迟移除视图。 */
    private fun hideFloatingWindow() {
        if (!windowCreated || !::glSurfaceView.isInitialized) return
        if (!glSurfaceView.isAttachedToWindow) return
        glSurfaceView.queueEvent { renderer?.releaseModel() }
        glSurfaceView.onPause()
        mainHandler.post {
            try { windowManager?.removeView(glSurfaceView) } catch (_: Exception) {}
        }
    }

    /** 重建窗（应用退前台）。位置保留；首次建窗走正常创建流程。 */
    private fun showFloatingWindow() {
        if (!windowCreated) {
            // 服务启动时应用在前台、建窗被推迟：这次是首建（设置早已就绪）
            createFloatingWindowAndFriends()
            return
        }
        if (!::glSurfaceView.isInitialized || glSurfaceView.isAttachedToWindow) return
        // 曾被前台摘掉：重建（旧视图摘除时已 releaseModel+onPause，直接丢弃；机制同锁定重建）
        val oldX = layoutParams?.x ?: 80
        val oldY = layoutParams?.y ?: 160
        createFloatingWindow()
        layoutParams?.let {
            it.x = oldX
            it.y = oldY
            runCatching { windowManager?.updateViewLayout(glSurfaceView, it) }
        }
        repositionOverlayAnchors()
        Log.d(TAG, "Overlay window re-shown (app left foreground)")
    }

    /**
     * 系统文本气泡「和 MeaPet 说说」在悬浮窗存在时的注入请求：显示输入框并带出文字，不自动发送。
     * 已有草稿时拒绝注入并写剪贴板（对齐主界面"保住两头"口径）。
     */
    private fun observeOverlayTalkRequest() {
        serviceScope.launch {
            com.meapet.mobile.live2d.Live2dRenderState.overlayTalkRequest.collect { text ->
                if (text.isNullOrBlank()) return@collect
                val incoming = com.meapet.mobile.live2d.Live2dRenderState.takeOverlayTalkRequest()
                    ?: return@collect
                // 输入框未建则先建（与菜单"唤起输入框"同一构造路径）
                if (inputWindow == null) inputWindow = OverlayInputWindow(
                    context = this@FloatingLive2dService,
                    onSend = ::sendFromOverlay,
                    onClose = { inputWindow?.hide() },
                )
                inputWindow?.show(anchorRect())
                if (inputWindow?.setIfEmpty(incoming) != true) {
                    val clip = android.content.ClipData.newPlainText("MeaPet talk", incoming)
                    (getSystemService(android.content.Context.CLIPBOARD_SERVICE)
                        as? android.content.ClipboardManager)?.setPrimaryClip(clip)
                    android.widget.Toast.makeText(
                        this@FloatingLive2dService,
                        R.string.talk_to_mea_draft_kept,
                        android.widget.Toast.LENGTH_SHORT,
                    ).show()
                }
            }
        }
    }

    /**
     * talkNow（self-initiative M2，I3 路由「悬浮窗开着 = 直接说」）的气泡呈现请求：
     * 内容已落对话历史，这里直接 addBubble 呈现，不进输入框、不等发送
     * （与 observeOverlayTalkRequest「带草稿」语义区分，见 Live2dRenderState）。
     */
    private fun observeOverlaySpeechRequest() {
        serviceScope.launch {
            com.meapet.mobile.live2d.Live2dRenderState.overlaySpeechRequest.collect { text ->
                if (text.isNullOrBlank()) return@collect
                val incoming = com.meapet.mobile.live2d.Live2dRenderState.takeOverlaySpeechRequest()
                    ?: return@collect
                // 观测补格（人 2026-12-28「无法保证用了气泡」）：成功路径原本静默，
                // kernel 的 channel=overlay ok 只证路由判到 overlay 分支，不证气泡真落。
                val shown = bubbleWindow?.addBubble(incoming)
                Log.d(TAG, "talkNow 气泡落点：bubbleWindow=${bubbleWindow != null} shown=${shown != null}")
            }
        }
    }

    // ── fps-overlay-dlc：FPS 读数窗（小工具「FPS读数」toggle）──────────

    /** 点击「FPS读数」：窗在则关、不在则开（无 Shizuku 授权时给明确提示、不显示假数）。 */
    private fun toggleFpsReadout() {
        if (fpsWindow?.isVisible == true || fpsLoop?.isActive == true) {
            stopFpsLoop()
            fpsWindow?.destroy()
            fpsWindow = null
            lastFpsSample = null
            return
        }
        if (PrivilegedShell.source(this) == PrivilegedShell.Source.NONE) {
            bubbleWindow?.addBubble("需要特权通道（Stellar/Shizuku）授权才能读取帧率")
            return
        }
        fpsWindow = OverlayFpsWindow(this).also { it.show(anchorRect()) }
        startFpsLoop()
    }

    /** 周期采样：照 autoScreenLoop 节奏，1s 一拍，两次 gfxinfo 取差算 FPS。 */
    private fun startFpsLoop() {
        if (fpsLoop?.isActive == true) return
        fpsLoop = serviceScope.launch {
            while (isActive) {
                delay(1000L)
                sampleFpsOnce()
            }
        }
    }

    private fun stopFpsLoop() {
        fpsLoop?.cancel()
        fpsLoop = null
        fpsInFlight = false
        lastFpsSample = null
    }

    /** 单次采样：前台包名 → 两次 gfxinfo → FPS → 更新窗；失败显示降级文字，不显示假数。 */
    private suspend fun sampleFpsOnce() {
        if (fpsInFlight) return
        fpsInFlight = true
        try {
            val container = (applicationContext as? MeaPetApplication)?.container ?: return
            val fg = container.screenRecognitionGate.state.value.packageName
            // 过滤自家窗口与未知：测自己没意义（探针实测踩过）
            if (fg.isNullOrBlank() || fg == packageName) {
                fpsWindow?.update("-- FPS")
                return
            }
            val now = System.currentTimeMillis()
            // 统一通道路由（Stellar 优先、Shizuku 兜底）；通道失效或命令失败显示降级文字，不显示假数。
            val out = runCatching {
                PrivilegedShell.exec(this, arrayOf("dumpsys", "gfxinfo", fg!!))
            }.getOrNull()
            if (out == null) {
                fpsWindow?.update("-- FPS")
                return
            }
            val frames = FpsReader.parseGfxinfoFrames(out)
            if (frames == null) {
                fpsWindow?.update("-- FPS")
                return
            }
            val fps = lastFpsSample?.let { (prevFrames, prevT) ->
                FpsReader.computeFps(prevFrames, prevT, frames, now)
            }
            lastFpsSample = frames to now
            val text = if (fps == null) "-- FPS" else
                String.format(java.util.Locale.US, "%.0f FPS", fps.coerceIn(0f, 999f))
            fpsWindow?.update(text)
        } catch (e: Exception) {
            fpsWindow?.update("-- FPS")
        } finally {
            fpsInFlight = false
        }
    }

    /**
     * 截屏前：人物 GL 窗走全透明（不摘窗，免 EGL 上下文丢失整模型重载）；
     * 承载文字的窗（气泡/菜单/译文贴图/输入框）一律同步真摘——[hide] 的 200ms 淡出动画期间
     * 窗口仍 attached，takeScreenshot 会把菜单/输入框文字拍进源图被 OCR 读成正文。
     */
    override fun onHide() {
        renderer?.setOpacity(0f)
        bubbleWindow?.detachForCapture()
        menuWindow?.detachForCapture()
        translationOverlay?.clear()
        fpsWindow?.detachForCapture()
        inputWindow?.hide()
    }

    /** 截屏后：复原人物透明度、按「摘除前是否正显示」有选择地重挂窗。 */
    override fun onRestore() {
        renderer?.setOpacity(overlayAlpha)
        bubbleWindow?.reattachForCapture()
        menuWindow?.reattachForCapture()
        fpsWindow?.reattachForCapture()
        // inputWindow 不在此恢复：截屏前已摘，若用户之前在输入，点输入框/菜单会重新 show
    }

    override fun onBind(intent: Intent?): IBinder? = null

    /**
     * 返回 [START_NOT_STICKY]：进程被系统杀死后 PetRenderBackend 的 Ayagami
     * 进程级单例随之消失，自动重启只会得到一个模型加载失败、
     * 只吞触摸的隐形窗口，因此不做自动重启，由用户手动重新打开。
     */
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        Log.d(TAG, "onStartCommand: flags=$flags startId=$startId")
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        if (activeInstance === this) activeInstance = null
        Live2dRenderState.setRunning(false)
        Live2dRenderState.setOverlayActive(false)
        // M 迁移（12-26）补格：窗服务自己死（被停 / 无权限自停 / ABI 自停）就把窗在场需求一并
        // 撤回——「声明不得在消费者已死时残留」（契约推导稿审阅点③）。MainActivity/ChatScreen
        // 侧的 release 与此幂等重叠，不构成双撤问题。
        (applicationContext as? MeaPetApplication)?.container?.petKeepAlive
            ?.release(com.meapet.mobile.keepalive.PetKeepAlive.WINDOW_CONSUMER)
        // 悬浮窗关闭 → 触摸穿透锁定回默认（解锁）：下次开窗默认可触摸。
        // serviceScope 下面会 cancel，所以借 applicationScope 写这一笔。
        // （合并 murderdrone/main #12：三者各管各的状态——注册需求归 PetKeepAlive 仲裁、
        // 锁态归 SettingsManager、位置归窗渲染宿主自身文件，不参与保活存续判断。）
        (application as? MeaPetApplication)?.container?.let { container ->
            val sm = container.settingsManager
            if (sm.isOverlayTouchLocked()) {
                container.applicationScope.launch { runCatching { sm.setOverlayTouchLocked(false) } }
            }
        }
        // 关闭前把最后位置落盘（轮询的差量写可能停在拖动中途）
        layoutParams?.let { savePositionNow(it.x, it.y) }
        // 注销截屏自窗排除钩子（仅当仍登记的是本实例才清，避免误清后来接管的实例）
        (applicationContext as? MeaPetApplication)?.container?.screenRecognitionController
            ?.takeIf { it.captureShield === this }?.captureShield = null
        // 标记服务正在关闭：GL 线程每帧检查，立刻停止绘制
        Live2dRenderState.setShuttingDown(true)
        // 停止全局触摸流（读 getevent 的 shell 进程要杀），视线复位
        stopGlobalTouch()
        stopWindowPosPolling()
        mainHandler.removeCallbacks(pendingBurstResolve)
        lockAskWindow?.hide()
        lockAskWindow = null
        // touchHandler 是 by lazy：直接调会触发懒初始化（无害），runCatching 兜底
        runCatching { touchHandler.cancelPending() }
        PetRenderBackend.setLook(0f, 0f, fromOverlay = true)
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
        // 译文贴图也是独立 overlay 窗口：服务销毁时一并清掉，避免窗口泄漏残留
        translationOverlay?.clear()
        translationOverlay = null
        // FPS 读数窗 + 采样循环同样收尾
        stopFpsLoop()
        fpsWindow?.destroy()
        fpsWindow = null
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

        // MainActivity 已销毁且把共享单例的收尾托付给了本服务
        if (Live2dRenderState.pendingSharedDispose.value) {
            Live2dRenderState.setPendingSharedDispose(false)
            try { Live2dDelegate.getInstance().onDestroy() } catch (_: Exception) {}
        }
        super.onDestroy()
    }

    // ── 音乐（music-player）────────────────────────────
    // M 迁移（12-26）：通知/channel/媒体订阅/播控按钮整体搬家到保活机器
    // （keepalive.KeepAliveService）。窗侧不再持任何通知代码——通知归机器（第十五/十六层）。

    @Suppress("DEPRECATION")
    private fun createFloatingWindow() {
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager

        val settings = (applicationContext as? MeaPetApplication)?.container?.settingsManager
        spec = settings?.getOverlayWinSpec() ?: spec
        // overlay-pinch-zoom-gone：探针只在首次初始化跑一次，之后三件已回填 spec、窗口/立绘归手势。
        val probeDone = settings?.isOverlayContentProbeDone() ?: false
        // 触摸穿透锁定（overlay-touch-lock）：建窗时读一次，之后靠 observeOverlayTouchLock 重建换旗
        overlayTouchLocked = settings?.isOverlayTouchLocked() == true
        val (winWidth, winHeight) = windowSizePx()

        renderer = Live2dOverlayRenderer(
            isShuttingDown = { Live2dRenderState.shuttingDown.value },
            onLoadFailed = { stopSelf() },
            onModelAspect = { aspect -> mainHandler.post { applyModelAspect(aspect) } },
            contentPadPx = (CONTENT_PAD_DP * density).toInt(),
            boundsThicknessPx = (2 * density).toInt(),
            editHandleSizePx = (EDIT_HANDLE_DP * density).toInt(),
            probeEnabled = !probeDone,
            onContentBox = { w, h, cx, cy, padPx, units ->
                mainHandler.post { applyContentBox(w, h, cx, cy, padPx, units) }
            },
        ).also { it.setOpacity(overlayAlpha) }

        glSurfaceView = object : GLSurfaceView(this) {
            override fun onTouchEvent(event: MotionEvent): Boolean {
                // 编辑模式接管全部触摸（角拖调大小/轻触退出），不进手势处理器
                if (editMode) {
                    handleEditTouch(event)
                    return true
                }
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
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                // 触摸穿透锁定：窗口完全不收触摸，点击直接映射到悬浮窗底下（overlay-touch-lock）
                if (overlayTouchLocked) WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE else 0,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            // 恢复上次位置（固定文件 overlay_window_position.json）；没记录就回出厂位。
            // 重建（含锁定重建）也走这里——「锁定后位置变默认」的洞从根上堵掉。
            val saved = loadSavedPositionRatio()
            val dm = resources.displayMetrics
            x = if (saved != null) {
                (saved.first * dm.widthPixels).toInt()
                    .coerceIn(0, (dm.widthPixels - winWidth).coerceAtLeast(0))
            } else 80
            y = if (saved != null) {
                (saved.second * dm.heightPixels).toInt()
                    .coerceIn(0, (dm.heightPixels - winHeight).coerceAtLeast(0))
            } else 160
        }

        windowManager?.addView(glSurfaceView, layoutParams)
        windowCreated = true
        // 窗真在的读数落盘（I7 复活判据的输入格，人裁 2026-12-28）：旗标记的是「退出前那一刻窗在不在」。
        // 只有加窗成功才算在——onCreate 里权限缺失/无模型/加载失败那几发 stopSelf 不经过这里。
        markOverlayPresent(true)
        // 建窗即投一次绘制目标（立绘绝对尺度）：与 applyModelAspect 里的补投双保险——
        // 模型已就绪的暖启动这发就能落地，冷启动由模型就绪回调补。
        pushDrawTarget()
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
        if (spec.winHDp > 0f || measuredRatio > 0f) {
            // 规格已经定过（用户捏过或量测回填过），画布比例不再抢方向盘——
            // 窗的形状归比例，大小归手势，画布比例只在第一次塑形时说话。
            touchHandler.aspect = lp.width.toFloat() / lp.height
            // 把持久化的立绘尺度投给渲染器（overlay-size-persist-fix）：重启后探针不跑、
            // 设置流首值等于 spec 被跳过，没人调 pushDrawTarget 的话渲染器停在 fit 模式
            // （角色铺满窗口、无视 artHDp）——用户看到的就是「角色大小没固定」。
            // 这里必中：首次量测回填后 winHDp 恒 >0，模型一就绪（onModelAspect）就补投。
            pushDrawTarget()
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
        // 首塑用的比例记进 measuredRatio（PNG 没有探针、Live2D 探针之后会被 box 比例覆盖）：
        // 之后 applyOverlaySpec 重算窗尺寸时不再把已按形象塑过形状的窗塌回正方形。
        if (measuredRatio == 0f) measuredRatio = aspect
        runCatching { windowManager?.updateViewLayout(glSurfaceView, lp) }
        repositionOverlayAnchors()
        Log.d(TAG, "Overlay 窗口按画布比例调整为 ${w}x$h（aspect=$aspect）")
    }

        /**
     * 内容框量测结果落地（主线程）。
     *
     * 三件事按顺序：① 把读数换成 dp 存进 measured* 快照（比例、窗高、立绘高）；
     * ② 用户还没定过的字段回填并落盘，让设置页一进去就有数（不是空框）；
     * ③ 交回 [applyOverlaySpec] 统一落窗——这里不自己算尺寸，免得两处口径分家。
     *
     * 这里曾有一道「建议框比当前窗还大就当坏数据丢弃」的闸，已撤（overlay-pinch-zoom-gone，人裁 2026-12-11）。
     * 它立时为「缩窗 = 削面积」服务（5e43bf3f，当时窗里有 68.5% 死区可削）；后端拿帧迁移后内容本就满幅，
     * 前提消失，而它挡在 measuredUnits 赋值前，把 fixedScale 连同两指缩放一起废掉。
     * 探针的 EMPTY 闸（samples<2）仍守着真坏数据。
     *
     * overlay-pinch-zoom-gone（2026-12-11）：本回调只在**首次**发生（探针之后不再 step）。
     * measuredUnits 恒为满幅离屏框，不再用这里的采样框覆盖——采样框的 hhy≈0.9 与满幅框 hhy=1
     * 口径不同，换用满幅框是和主界面统一口径，立绘尺寸一次性缩小约 10%（人裁：算初始化，可接受）。
     */
    private fun applyContentBox(
        boxWidth: Int,
        boxHeight: Int,
        contentCenterX: Int,
        contentCenterY: Int,
        padPx: Int,
        units: OverlayContentFit.Units
    ) {
        if (boxWidth <= 0 || boxHeight <= 0) return
        // measuredUnits 保持开窗即置的满幅离屏框（与主界面同口径、第一帧就能捏）；不用 units 覆盖。
        measuredRatio = boxWidth.toFloat() / boxHeight
        measuredBoxHDp = boxHeight / density
        // 立绘高 = 内容框高去掉 pad（pad 是留给动作振幅的余量，不是立绘本身）
        measuredArtHDp = ((boxHeight - 2 * padPx) / density).coerceAtLeast(1f)

        var dirty = false
        if (spec.artHDp <= 0f) { spec = spec.copy(artHDp = measuredArtHDp); dirty = true }
        if (spec.winHDp <= 0f) { spec = spec.copy(winHDp = measuredBoxHDp); dirty = true }
        if (spec.auto && !spec.hasRatio) {
            spec = spec.copy(ratioW = boxWidth / density, ratioH = boxHeight / density)
            dirty = true
        }
        if (dirty) persistSpec()
        // 首次量测完成：标记探针已初始化，下次开窗跳过探针（三件已在 spec 里）。
        (applicationContext as? MeaPetApplication)?.container?.settingsManager?.let { sm ->
            serviceScope.launch { runCatching { sm.setOverlayContentProbeDone() } }
        }
        applyOverlaySpec(keepCenterX = contentCenterX, keepCenterY = contentCenterY)
    }

    /** 当前生效的立绘高（dp）。 */
    private fun effectiveArtHDp(): Float =
        if (spec.artHDp > 0f) spec.artHDp else measuredArtHDp.coerceAtLeast(OVERLAY_DEFAULT_HEIGHT_DP)

    /** 当前生效的窗高（dp）：用户/手势定过的优先，否则用量测框，都没有就出厂值。 */
    private fun effectiveWinHDp(): Float = when {
        spec.winHDp > 0f -> spec.winHDp
        measuredBoxHDp > 0f -> measuredBoxHDp
        else -> OVERLAY_DEFAULT_HEIGHT_DP
    }

    /** 生效比例：开了自动且量到过就用实测，否则用用户填的。 */
    private fun effectiveRatio(): Float =
        if (spec.auto && measuredRatio > 0f) measuredRatio else spec.ratio

    /** 窗口该是多大：高是唯一个数，宽由高 × 比例推，两边各夹进合法区间。 */
    private fun windowSizePx(): Pair<Int, Int> {
        val minPx = (OverlayTouchHandler.MIN_WIN_DP * density).toInt()
        val maxPx = (OverlayTouchHandler.MAX_WIN_DP * density).toInt()
        val h = (effectiveWinHDp() * density).toInt().coerceIn(minPx, maxPx)
        val r = effectiveRatio()
        val w = if (r > 0f) (h * r).toInt().coerceIn(minPx, maxPx) else h
        return w to h
    }

    /** 立绘的绝对尺度（每 clip 单位多少像素）；没量过就退回 fit 模式（返回 0）。 */
    private fun artPxPerUnit(): Float {
        val u = measuredUnits ?: return 0f
        val artDp = effectiveArtHDp()
        if (artDp <= 0f || u.hhy <= 0f) return 0f
        return artDp * density / (2f * u.hhy)
    }

    /**
     * 把当前规格落到窗口与绘制目标上——**唯一出口**，任何改动（手势、设置页、量测回填）都走这里。
     *
     * 锚点用窗中心：立绘本来就画在窗中心，锚窗中心就不会看着看着位移。
     */
    private fun applyOverlaySpec(keepCenterX: Int = -1, keepCenterY: Int = -1) {
        val lp = layoutParams ?: return
        if (!glSurfaceView.isAttachedToWindow) return
        val (w, h) = windowSizePx()
        val centerScreenX = if (keepCenterX >= 0) lp.x + keepCenterX else lp.x + lp.width / 2
        val centerScreenY = if (keepCenterY >= 0) lp.y + keepCenterY else lp.y + lp.height / 2
        if (w == lp.width && h == lp.height && keepCenterX < 0) {
            pushDrawTarget()
            return
        }
        val dm = resources.displayMetrics
        lp.width = w
        lp.height = h
        lp.x = (centerScreenX - w / 2).coerceIn(0, (dm.widthPixels - w).coerceAtLeast(0))
        lp.y = (centerScreenY - h / 2).coerceIn(0, (dm.heightPixels - h).coerceAtLeast(0))
        touchHandler.aspect = w.toFloat() / h
        runCatching { windowManager?.updateViewLayout(glSurfaceView, lp) }
            .onFailure { Log.w(TAG, "规格应用失败，保持原窗", it); return }
        pushDrawTarget()
        syncBoundsSize()
        repositionOverlayAnchors()
        Log.d(TAG, "规格生效：窗 ${w}x$h @(${lp.x},${lp.y}) 立绘高 ${effectiveArtHDp().toInt()}dp " +
            "比例 ${"%.3f".format(effectiveRatio())} 自动=${spec.auto}")
    }

    /**
     * 把窗口真实尺寸投给渲染器。
     *
     * 任何改窗路径都要过这里：三指捏合是在手势类里直接 `updateViewLayout` 的，
     * 不走 `applyOverlaySpec`，边框若只在那儿同步就会滞后成旧尺寸。
     */
    private fun syncBoundsSize() {
        val lp = layoutParams ?: return
        if (!::glSurfaceView.isInitialized) return
        runCatching { glSurfaceView.queueEvent { renderer?.setBoundsSize(lp.width, lp.height) } }
    }

    private fun pushDrawTarget() {
        val units = measuredUnits
        val pxPerUnit = artPxPerUnit()
        // PNG 立绘的绝对高（overlay-form-switch-and-png-path）：dp 一步换算成 px，不吃探针单位。
        val pngArtPx = effectiveArtHDp() * density
        glSurfaceView.queueEvent { renderer?.setDrawTarget(units, pxPerUnit, pngArtPx) }
    }

    /** 两指按下：记下起点并显出窗口边框（角色长过矩形时那就是裁切线）。 */
    private fun beginArtPinch() {
        pinchStartArtHDp = effectiveArtHDp()
        setShowBounds(true)
    }

    /** 两指抬起：收边框并落盘。 */
    private fun endArtPinch() {
        setShowBounds(false)
        persistSpec()
    }

    /**
     * 两指：**只**改立绘大小，窗口一律不动。
     *
     * 我上一版让窗口等比跟着走，理由是「角色一长大就被窗裁」——那条理由被人否了：
     * 窗是命中区，裁不裁是人的事，两指没有资格替它改尺寸。
     */
    private fun onArtPinch(ratio: Float) {
        if (ratio <= 0f) return
        val sm = (applicationContext as? MeaPetApplication)?.container?.settingsManager ?: return
        spec = spec.copy(artHDp = sm.clampOverlayWinDp(pinchStartArtHDp * ratio))
        applyOverlaySpec()
    }

    /**
     * 三指按下：窗口大小捏合开始，并把**矩形边框**显出来。
     *
     * 窗口本身是透明的，不画边框就是在捏一个看不见的框——人提的原话。
     */
    private fun beginWindowPinch() {
        pinchStartWinHDp = effectiveWinHDp()
        setShowBounds(true)
    }

    /** 三指抬起：收边框；尺寸真的变过才写回设置（纯误触不留痕）。 */
    private fun endWindowPinch(ratio: Float) {
        setShowBounds(false)
        if (ratio <= 0f || ratio == 1f) return
        val sm = (applicationContext as? MeaPetApplication)?.container?.settingsManager ?: return
        spec = spec.copy(winHDp = sm.clampOverlayWinDp(pinchStartWinHDp * ratio))
        applyOverlaySpec()
        persistSpec()
    }

    // ── 边框编辑模式（overlay-edit-mode，用户 2026-12-26 要求）──
    // 长按悬浮窗 500ms → 进入编辑模式：四角出现白色手柄，拖手柄调窗口大小
    // （对角锚定），立绘随窗高等比缩放（保留在窗内、一起放大缩小）。
    // 退出：窗内轻触（没碰手柄）/ 窗外轻触（有 Shizuku 全局触摸流时）/ 服务销毁。
    // 进入后事件由 handleEditTouch 接管，不再进 OverlayTouchHandler（drag/捏合全停）。
    private var editMode = false
    /** 当前拖的手柄角：0=左上 1=右上 2=左下 3=右下；-1 = 没抓着。 */
    private var editDragCorner = -1
    private var editStartRawX = 0f
    private var editStartRawY = 0f
    private var editStartWinX = 0
    private var editStartWinY = 0
    private var editStartWinW = 0
    private var editStartWinH = 0
    private var editStartArtHDp = 0f
    /** 本次编辑手势有没有真的动过（区分轻触退出与拖角）。 */
    private var editMoved = false

    private fun enterEditMode() {
        if (editMode) return
        editMode = true
        // 当前手势已移交给编辑模式：把触摸处理器的手势态清掉，
        // 后续 MOVE/UP 由 glSurfaceView 入口分给 handleEditTouch。
        touchHandler.cancelPending()
        editDragCorner = -1
        setShowBounds(true)
        setEditHandles(true)
        bubbleWindow?.addBubble(getString(R.string.overlay_edit_mode_hint))
        Log.d(TAG, "Overlay edit mode: enter")
    }

    private fun exitEditMode() {
        if (!editMode) return
        editMode = false
        editDragCorner = -1
        setShowBounds(false)
        setEditHandles(false)
        persistSpec()
        Log.d(TAG, "Overlay edit mode: exit")
    }

    /** 四角手柄的显隐（GL 线程投递）。 */
    private fun setEditHandles(show: Boolean) {
        if (!::glSurfaceView.isInitialized) return
        runCatching { glSurfaceView.queueEvent { renderer?.setEditHandles(show) } }
    }

    /** 事件是否落在某角手柄的命中区（窗口局部坐标）。 */
    private fun hitEditCorner(event: MotionEvent): Int {
        if (!::glSurfaceView.isInitialized) return -1
        val r = EDIT_CORNER_HIT_DP * density
        val x = event.x
        val y = event.y
        val w = glSurfaceView.width
        val h = glSurfaceView.height
        if (w <= 0 || h <= 0) return -1
        val nearL = x < r
        val nearR = x > w - r
        val nearT = y < r
        val nearB = y > h - r
        return when {
            nearL && nearT -> 0
            nearR && nearT -> 1
            nearL && nearB -> 2
            nearR && nearB -> 3
            else -> -1
        }
    }

    /** 编辑模式的触摸入口（仅 editMode=true 时被调；事件不进 OverlayTouchHandler）。 */
    private fun handleEditTouch(event: MotionEvent) {
        val lp = layoutParams ?: return
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                editMoved = false
                editStartRawX = event.rawX
                editStartRawY = event.rawY
                editStartWinX = lp.x
                editStartWinY = lp.y
                editStartWinW = lp.width
                editStartWinH = lp.height
                editStartArtHDp = effectiveArtHDp()
                editDragCorner = hitEditCorner(event)
            }

            MotionEvent.ACTION_POINTER_DOWN -> {
                // 多指：放弃当前角拖（角拖只认单指）
                editDragCorner = -1
            }

            MotionEvent.ACTION_MOVE -> {
                val corner = editDragCorner
                if (corner < 0) {
                    val dx = event.rawX - editStartRawX
                    val dy = event.rawY - editStartRawY
                    val slop = EDIT_TAP_SLOP_DP * density
                    if (dx * dx + dy * dy >= slop * slop) editMoved = true
                    return
                }
                editMoved = true
                resizeFromCorner(corner, event, lp)
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                val corner = editDragCorner
                editDragCorner = -1
                if (corner >= 0 && editMoved) {
                    // 拖过角：落盘并同步子窗锚点；编辑模式保持（退出靠轻触/窗外点/再长按）
                    persistSpec()
                    repositionOverlayAnchors()
                } else if (event.actionMasked == MotionEvent.ACTION_UP && corner < 0 && !editMoved) {
                    // 窗内轻触（没碰手柄、没挪动）→ 退出编辑模式
                    exitEditMode()
                }
            }
        }
    }

    /**
     * 角拖缩放：被拖角跟手，对角锚定不动；尺寸夹进 [MIN,MAX]，位置夹回屏幕。
     * 立绘随窗高同比例缩放——「保留在悬浮窗内，放大放小」（用户 2026-12-26）。
     */
    private fun resizeFromCorner(corner: Int, event: MotionEvent, lp: WindowManager.LayoutParams) {
        val dm = resources.displayMetrics
        val minPx = (OverlayTouchHandler.MIN_WIN_DP * density).toInt()
        val maxPx = (OverlayTouchHandler.MAX_WIN_DP * density).toInt()
        var w: Int
        var h: Int
        var x: Int
        var y: Int
        when (corner) {
            0 -> { // 左上：右下锚定
                val ax = editStartWinX + editStartWinW
                val ay = editStartWinY + editStartWinH
                w = (ax - event.rawX).toInt()
                h = (ay - event.rawY).toInt()
                x = ax - w
                y = ay - h
            }
            1 -> { // 右上：左下锚定
                val ax = editStartWinX
                val ay = editStartWinY + editStartWinH
                w = (event.rawX - ax).toInt()
                h = (ay - event.rawY).toInt()
                x = ax
                y = ay - h
            }
            2 -> { // 左下：右上锚定
                val ax = editStartWinX + editStartWinW
                val ay = editStartWinY
                w = (ax - event.rawX).toInt()
                h = (event.rawY - ay).toInt()
                x = ax - w
                y = ay
            }
            else -> { // 右下：左上锚定
                w = (event.rawX - editStartWinX).toInt()
                h = (event.rawY - editStartWinY).toInt()
                x = editStartWinX
                y = editStartWinY
            }
        }
        w = w.coerceIn(minPx, maxPx)
        h = h.coerceIn(minPx, maxPx)
        x = x.coerceIn(0, (dm.widthPixels - w).coerceAtLeast(0))
        y = y.coerceIn(0, (dm.heightPixels - h).coerceAtLeast(0))
        if (w == lp.width && h == lp.height && x == lp.x && y == lp.y) return
        lp.width = w
        lp.height = h
        lp.x = x
        lp.y = y
        windowManager?.updateViewLayout(glSurfaceView, lp)
        // 立绘随窗高等比缩放；规格同步落内存（UP 时 persistSpec 写盘）
        val sm = (applicationContext as? MeaPetApplication)?.container?.settingsManager
        if (sm != null && editStartWinH > 0) {
            val ratio = h.toFloat() / editStartWinH
            val newArt = sm.clampOverlayWinDp(editStartArtHDp * ratio)
            spec = spec.copy(
                ratioW = w / density,
                ratioH = h / density,
                winHDp = h / density,
                artHDp = newArt
            )
        }
        touchHandler.aspect = w.toFloat() / h
        refreshWinSnap()
        pushDrawTarget()
        syncBoundsSize()
    }

    private fun setShowBounds(show: Boolean) {
        if (!::glSurfaceView.isInitialized) return
        runCatching { glSurfaceView.queueEvent { renderer?.setShowBounds(show) } }
    }

    /** 落盘当前规格；先落内存再写盘，收到自己发的回声时按值相等跳过。 */
    private fun persistSpec() {
        val sm = (applicationContext as? MeaPetApplication)?.container?.settingsManager ?: return
        val snapshot = spec
        serviceScope.launch {
            runCatching {
                sm.updateOverlayWinSpec(
                    ratioW = snapshot.ratioW, ratioH = snapshot.ratioH,
                    winHDp = snapshot.winHDp, artHDp = snapshot.artHDp, auto = snapshot.auto
                )
            }
        }
    }

    /** 设置页改比例或拨「启用自动」时原地生效。 */
    private fun observeOverlayWinSize() {
        val sm = (applicationContext as? MeaPetApplication)?.container?.settingsManager ?: return
        serviceScope.launch {
            sm.overlayWinSpecFlow.collect { incoming ->
                if (incoming == spec) return@collect
                // 只接受「人从设置页改的两格」：比例与开关。
                // 高与立绘高是手势那侧的真值，不能被这条流反向覆盖（否则捏完又被旧值抬回去）。
                spec = spec.copy(
                    ratioW = incoming.ratioW,
                    ratioH = incoming.ratioH,
                    auto = incoming.auto
                )
                applyOverlaySpec()
            }
        }
    }

    /**
     * 订阅「触摸穿透锁定」（overlay-touch-lock）：变更时重建主窗换 FLAG_NOT_TOUCHABLE。
     * 两个入口都会走到这：设置页开关、五连击询问窗确认。首帧跳过（建窗时已按当前值加过旗）。
     */
    private fun observeOverlayTouchLock() {
        val sm = (applicationContext as? MeaPetApplication)?.container?.settingsManager ?: return
        var first = true
        serviceScope.launch {
            sm.overlayTouchLockedFlow.collect { locked ->
                if (first) {
                    first = false
                    return@collect
                }
                if (locked == overlayTouchLocked) return@collect
                overlayTouchLocked = locked
                recreateFloatingWindow()
            }
        }
    }

    /**
     * 重建主悬浮窗（保位置）：锁定态变了要换窗口旗标，旗标只能在 addView 时定。
     * 收尾顺序照 [onDestroy]：GL 线程释放模型 → onPause → 延迟 removeView → 重新建窗。
     */
    private fun recreateFloatingWindow() {
        if (!::glSurfaceView.isInitialized) return
        // 被前台摘掉（窗未挂载）：此刻不重建——下次 showFloatingWindow 会按当前设置建
        //（overlayTouchLocked 等已落字段，createFloatingWindow 建窗时读最新值）
        if (!glSurfaceView.isAttachedToWindow) return
        val oldX = layoutParams?.x ?: 80
        val oldY = layoutParams?.y ?: 160
        // 重建前先把当前位置落盘（轮询可能还没来得及写最后一笔）
        layoutParams?.let { savePositionNow(it.x, it.y) }
        glSurfaceView.queueEvent { renderer?.releaseModel() }
        glSurfaceView.onPause()
        mainHandler.post {
            try { windowManager?.removeView(glSurfaceView) } catch (_: Exception) {}
            createFloatingWindow()
            layoutParams?.let {
                it.x = oldX
                it.y = oldY
                runCatching { windowManager?.updateViewLayout(glSurfaceView, it) }
            }
            startWindowPosPolling()
            repositionOverlayAnchors()
            Log.d(TAG, "Overlay window recreated (touchLocked=$overlayTouchLocked)")
        }
    }

    /**
     * fa-asr：麦克风按钮显隐绑**此功能是否开启**＝功能开关开 ∧ 模型已导入
     * （人裁 2026-12-15：「隐藏应绑定是否开启此功能」，推翻此前只看开关、模型没导入
     * 按钮仍在给回执的实现）。缺模型或开关关都隐藏——没开启的功能不露入口。
     * 模型态还兼一条职责：删模型时若正在录音，停下避免卡住（录音生命周期，与显隐无关）。
     */
    private fun observeAsrAvailability() {
        val container = (applicationContext as? MeaPetApplication)?.container ?: return
        serviceScope.launch {
            kotlinx.coroutines.flow.combine(
                container.settingsManager.asrMainEnabledFlow,
                container.asrModelManager.state,
            ) { enabled, modelState ->
                enabled && modelState is com.meapet.mobile.asr.AsrModelState.Ready
            }.collect { available ->
                inputWindow?.setAsrAvailable(available)
            }
        }
        serviceScope.launch {
            container.asrModelManager.state.collect { state ->
                if (state !is com.meapet.mobile.asr.AsrModelState.Ready) {
                    // 删模型时若正在录音，停下避免卡住
                    voiceHeld = false
                    voiceEnsureJob?.cancel()
                    asrController?.stop()
                }
            }
        }
    }

    /**
     * 悬浮菜单「小工具」折叠组显隐绑**功能开关** `TOOLBOX_ENABLED`
     * （人裁 2026-12-15：Toolbox 需要允许是否启用功能）。口径与 `observeAsrAvailability` 同：
     * 功能开关关掉 ⇒ 入口隐藏是合法的显隐；这一组从不靠导入态/声明存在。
     */
    private fun observeToolboxAvailability() {
        val container = (applicationContext as? MeaPetApplication)?.container ?: return
        serviceScope.launch {
            container.settingsManager.toolboxEnabledFlow.collect { enabled ->
                menuWindow?.setToolboxAvailable(enabled)
                refreshToolboxItems()
            }
        }
        // 每一项开关变化都重算可用集合（读同步 getter，多条 collect 无状态竞争）
        container.settingsManager.toolboxItemFlows.values.forEach { flow ->
            serviceScope.launch { flow.collect { refreshToolboxItems() } }
        }
        serviceScope.launch { container.settingsManager.translationEnabledFlow.collect { refreshToolboxItems() } }
        // 模型态变化（导入/删除）也要即时刷新：没模型的功能不进菜单
        serviceScope.launch { container.ppOcrModelManager.state.collect { refreshToolboxItems() } }
        serviceScope.launch { container.translationModelManager.state.collect { refreshToolboxItems() } }
        serviceScope.launch { container.ttsModelManager.state.collect { refreshToolboxItems() } }
    }

    /**
     * 重算「当前可用的小工具」集合并推给菜单：每项开关开 ∧ 依赖模型已就绪才进菜单。
     * 没开启的功能不显示（人裁 2026-12-15）。翻译那项真值在 translationEnabled。
     */
    private fun refreshToolboxItems() {
        val container = (applicationContext as? MeaPetApplication)?.container ?: return
        val sm = container.settingsManager
        val ids = buildSet {
            val ocrReady = container.ppOcrModelManager.isModelReady()
            val translateReady = container.translationModelManager.isModelReady()
            val ttsReady = container.ttsModelManager.state.value is com.meapet.mobile.tts.model.TtsModelState.Ready
            if (sm.isToolboxEnabled() && sm.isToolboxItemEnabled(ToolboxCapabilities.OCR_COPY) && ocrReady) {
                add(ToolboxCapabilities.OCR_COPY)
            }
            // OCR 朗读要识字 + TTS 语音包两套模型（triggerOcrReadAloudFromOverlay 查的是 TTS），
            // 缺任一都是「没开启的功能」，不进菜单。
            if (sm.isToolboxEnabled() && sm.isToolboxItemEnabled(ToolboxCapabilities.OCR_READ_ALOUD) &&
                ocrReady && ttsReady
            ) {
                add(ToolboxCapabilities.OCR_READ_ALOUD)
            }
            // 整屏翻译走 readScreen(ocrOnly)，要识字 + 翻译两套模型（triggerScreenTranslateFromOverlay）。
            if (sm.isToolboxEnabled() && sm.isTranslationEnabled() && ocrReady && translateReady) {
                add(ToolboxCapabilities.SCREEN_TRANSLATE)
            }
            if (sm.isToolboxEnabled() && sm.isToolboxItemEnabled(ToolboxCapabilities.CLEAR_TRANSLATION)) {
                add(ToolboxCapabilities.CLEAR_TRANSLATION)
            }
            if (sm.isToolboxEnabled() && sm.isToolboxItemEnabled(ToolboxCapabilities.FPS_OVERLAY)) {
                add(ToolboxCapabilities.FPS_OVERLAY)
            }
        }
        menuWindow?.setToolboxItemsAvailable(ids)
    }

    // ================ Overlay sub-windows ================

    /**
     * 写「上次窗在」旗标（I7 复活判据输入格，人裁 2026-12-28）。
     * 只在**窗宿主自己知道**的三个出口调：加窗成功真、三击关窗假、菜单关窗假。
     * `onDestroy` 不调它——服务被系统杀时 onDestroy 也照跑，在那儿落假会把「意外」写成「真退出」。
     * 统一委托容器的写入口（Mutex 串行 + 落假一并撤在场），不再自开一条并发 launch。
     */
    private fun markOverlayPresent(present: Boolean) {
        (application as? MeaPetApplication)?.container?.markOverlayLastPresent(present)
    }

    private fun initOverlayWindows() {
        bubbleWindow = OverlayBubbleWindow(this).also { it.setAnchor(anchorRect()) }
        menuWindow = OverlayMenuWindow(
            context = this,
            onCloseOverlay = {
                markOverlayPresent(false)   // 窗菜单关 = 主动关窗 = 真退出（I7）
                stopSelf()
            },
            onOpenInput = { toggleInputWindow() },
            isLocked = { touchHandler.locked },
            onToggleLock = { toggleLock() },
            onOpenAlpha = { toggleAlphaWindow() },
            onTriggerScreenRecognition = { triggerScreenRecognitionFromOverlay() },
            // 小工具五项内置（dlc-as-plain-import 步 6：导入态与装载开关都不决定能力存在）；
            // 这一组在菜单里的显隐绑功能开关 TOOLBOX_ENABLED（人裁 2026-12-15，见 setToolboxAvailable）。
            // 开着时点了跑不跑由各能力自己的前置条件决定，跑不了给回执（见 trigger*FromOverlay 各自的 not_ready 支）
            // 能力点击分发：按 id 路由到对应动作，未知 id 留日志不静默
            onToolboxAction = { id ->
                when (id) {
                    com.meapet.mobile.screen.dlc.ToolboxCapabilities.OCR_COPY -> triggerOcrCopyFromOverlay()
                    com.meapet.mobile.screen.dlc.ToolboxCapabilities.OCR_READ_ALOUD -> triggerOcrReadAloudFromOverlay()
                    com.meapet.mobile.screen.dlc.ToolboxCapabilities.SCREEN_TRANSLATE -> triggerScreenTranslateFromOverlay()
                    com.meapet.mobile.screen.dlc.ToolboxCapabilities.CLEAR_TRANSLATION -> {
                        translationOverlay?.clear()
                    }
                    com.meapet.mobile.screen.dlc.ToolboxCapabilities.FPS_OVERLAY -> toggleFpsReadout()
                    else -> android.util.Log.w("FloatingLive2dService", "未知小工具能力: $id")
                }
            },
            // 菜单内部关闭（点菜单项/点遮罩）也走统一关闭意图：作废待显示 + 状态归 HIDDEN，
            // 与点人物的 closeMenuIntent 保持同一个决策口径（单指串行的唯一真值）。
            onHidden = {
                mainHandler.removeCallbacks(pendingShowMenu)
                menuPhase = MenuPhase.HIDDEN
            },
        )
        inputWindow = OverlayInputWindow(
            this,
            onSend = ::sendFromOverlay,
            onClose = { inputWindow?.hide() },
            petName = (applicationContext as? MeaPetApplication)?.container?.settingsManager?.getPetName().orEmpty(),
            // fa-asr：按钮显隐绑「此功能是否开启」＝开关开 ∧ 模型就绪（人裁 2026-12-15），
            // 没开启就不显示。下面两条回执仅兜底竞态（按住瞬间模型被删/开关被关），非常态路径。
            onVoiceStart = asrController?.let { ctrl ->
                {
                    voiceHeld = true
                    val container = (applicationContext as? MeaPetApplication)?.container
                    when {
                        container?.asrModelManager?.isModelReady() != true ->
                            bubbleWindow?.addBubble(getString(R.string.asr_need_import))
                        container.settingsManager.isAsrMainEnabled() != true -> {
                            // 按钮照在、按了不录音：得说一句为什么，否则看起来像坏了
                            bubbleWindow?.addBubble(getString(R.string.asr_switch_off))
                            android.util.Log.d("FloatingLive2d", "ASR 功能开关关闭，忽略按住说话")
                        }
                        // 缺录音权限：Shizuku 已授权就先补，补完仍按住才 start（异步竞态见 voiceHeld）
                        !ShizukuAutoGrant.isGranted(this@FloatingLive2dService, ManagedPermission.RECORD_AUDIO) -> {
                            voiceEnsureJob?.cancel()
                            voiceEnsureJob = serviceScope.launch {
                                val result = ShizukuAutoGrant.ensure(
                                    this@FloatingLive2dService, ManagedPermission.RECORD_AUDIO)
                                withContext(Dispatchers.Main) {
                                    if (voiceHeld && result == ShizukuAutoGrant.Result.GRANTED) {
                                        ctrl.start()
                                    } else if (voiceHeld) {
                                        bubbleWindow?.addBubble(getString(R.string.asr_need_record_permission))
                                    }
                                }
                            }
                        }
                        else -> ctrl.start()
                    }
                }
            },
            onVoiceStop = asrController?.let { ctrl ->
                {
                    voiceHeld = false
                    voiceEnsureJob?.cancel()   // 补权限在途时松手：取消，补完就不会再 start
                    voiceEnsureJob = null
                    ctrl.stop()
                }
            },
        )
        // flow collect 不会给"尚未创建"的窗推值——构造后立刻按当前「开关 ∧ 模型就绪」同步一次
        val container = (applicationContext as? MeaPetApplication)?.container
        inputWindow?.setAsrAvailable(
            container?.settingsManager?.isAsrMainEnabled() == true &&
                container.asrModelManager.isModelReady()
        )
        menuWindow?.setToolboxAvailable(container?.settingsManager?.isToolboxEnabled() == true)
        refreshToolboxItems()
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
        refreshWinSnap()   // 窗口位置/尺寸任何变更都同步快照（getevent IO 回调读它）
        val r = anchorRect()
        bubbleWindow?.setAnchor(r)
        menuWindow?.takeIf { it.isVisible }?.reposition(r)
        alphaWindow?.takeIf { it.isVisible }?.reposition(r)
        fpsWindow?.takeIf { it.isVisible }?.reposition(r)
    }

    /**
     * 统一的"关闭菜单"意图出口（单指串行决策点）。
     * 关闭意图到达时：作废尚未执行的显示意图（cancel pending）+ 把状态置 HIDDEN + 真正隐藏。
     * 这样 pendingShowMenu 即使还在队列，执行时也会因 phase != PENDING 而跳过——结构上杜绝闪现。
     */
    private fun closeMenuIntent() {
        mainHandler.removeCallbacks(pendingShowMenu)
        menuPhase = MenuPhase.HIDDEN
        menuWindow?.hide()
    }

    /**
     * 轻触人物悬浮窗：
     * - 菜单开着 → 任意轻触收起菜单；
     * - 双击（[TAP_INTERVAL_MS] 内两击）→ 延迟确认后开菜单；
     * - 快速三连击 → 直接关闭整个悬浮窗（无需打开菜单）。
     */
    private fun onOverlayTap() {
        val now = System.currentTimeMillis()
        // 连击串判定：前两击已发生且本击间隔在窗口内 → 这一击属于连击串。
        // 没有它，第二击后弹出的菜单会把第三击截成「点菜单收起」并重置计数，五连击永远数不满。
        val burstContinuing = tapCount >= 2 && now - lastTapTime <= TAP_INTERVAL_MS

        // 菜单开着：轻触收起（统一关闭意图）。
        // 连击串中的一击只收菜单、**不重置计数**——菜单是第二击的待显示产物，不能截胡连击。
        if (menuWindow?.isVisible == true) {
            closeMenuIntent()
            if (!burstContinuing) {
                lastTapTime = now
                tapCount = 1
                return
            }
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
                // 双击确认：进入 PENDING 意图。任何后续关闭意图会把 phase 改掉，
                // 使 pendingShowMenu 执行时校验失败而不显示——单指串行，新的意图作废旧意图。
                mainHandler.removeCallbacks(pendingShowPoetry)
                mainHandler.removeCallbacks(pendingShowMenu)
                menuPhase = MenuPhase.PENDING
                mainHandler.postDelayed(pendingShowMenu, TAP_CONFIRM_MS)
            }
            tapCount >= 3 -> {
                // 第 3 击起：作废待显示的菜单（closeMenuIntent 会 removeCallbacks + phase 归 HIDDEN，
                // 菜单不可能再中途弹出来截胡连击），然后挂延迟裁决：
                // 等连击窗口过去再看最终计数——==3 关悬浮窗（旧语义延后判定），
                // >=5 问是否锁定（否则第 3 击就把窗关了，数不到 5）。
                closeMenuIntent()
                mainHandler.removeCallbacks(pendingShowPoetry)
                mainHandler.removeCallbacks(pendingBurstResolve)
                mainHandler.postDelayed(pendingBurstResolve, TAP_INTERVAL_MS)
            }
        }
    }

    /** 五连击裁决出口：弹「要锁定悬浮窗吗」。锁定确认 → 落设置 → 流驱动重建窗口换 FLAG_NOT_TOUCHABLE。 */
    private fun askLockOverlay() {
        if (lockAskWindow?.isVisible == true) return
        val sm = (applicationContext as? MeaPetApplication)?.container?.settingsManager ?: return
        lockAskWindow = OverlayLockAskWindow(
            ctx = this,
            onLock = {
                lockAskWindow?.hide()
                lockAskWindow = null
                bubbleWindow?.addBubble(getString(R.string.overlay_touch_locked_on))
                serviceScope.launch { sm.setOverlayTouchLocked(true) }
            },
            onCancel = {
                lockAskWindow?.hide()
                lockAskWindow = null
            },
        ).also { it.show(anchorRect()) }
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
                    container.petUtteranceLog.add(text)
                } else {
                    bubbleWindow?.addBubble(
                        getString(R.string.poetry_search_line_failed, outcome.failureReason.orEmpty().take(60))
                    )
                }
            } else {
                val text = container.clickPoetryFetcher.fetch() ?: return@launch
                bubbleWindow?.addBubble(text)
                speakOverlay(text)
                // RANDOM 档的诗句是取来的不是模型产的，但它是桌宠在主体交互里的应答——
                // 判据在交互不在产出器（人裁 2026-11-20），照收
                container.petUtteranceLog.add(text)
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

    /** 输入框可见则隐藏，隐藏则显示（菜单项"唤起输入框"的 toggle 语义）。 */
    private fun toggleInputWindow() {
        if (inputWindow?.isVisible == true) inputWindow?.hide() else inputWindow?.show(anchorRect())
    }

    /** 从悬浮窗输入框发送消息：走主界面同一个 chat 包，回复以气泡展示。 */
    private fun sendFromOverlay(text: String) {
        val container = (applicationContext as? MeaPetApplication)?.container ?: return
        inputWindow?.setSending(true)
        serviceScope.launch {
            try {
                // sendMessage 内部已 withContext(IO)，返回后回到 Main 直接更新 UI
                val result = container.chatService.sendMessage(text)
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
            } catch (e: kotlinx.coroutines.CancellationException) {
                // 主界面插队/清除会取消共享 ChatService 的在途 turn：不是发送失败，
                // 不回"发送失败"气泡，但要退出发送中状态（llz 3adf7df）
                Log.i(TAG, "Overlay send cancelled: ${e.message}")
                throw e
            } finally {
                // 成功/失败/取消都要恢复输入框，否则一直卡在"发送中"禁用态
                inputWindow?.setSending(false)
            }
        }
    }

    /**
     * 双击菜单「识屏」：即时读一次当前前台屏幕，读到就并入一条消息发出、回复进气泡。
     *
     * 走 [com.meapet.mobile.screen.ScreenAskFlow]（与聊天页关键词同一条编排）：
     * 路由决定是本地读字、整屏直发，还是识图模型先出描述；云端失败这一次自动落本地并提示。
     * 读不到（黑名单 / 熄屏 / 未连接 / 聚焦窗是自家 / 空屏）给一句简短气泡——显式触发须有反馈。
     */
    /** 悬浮窗菜单「整屏翻译」：截图取文 → 端侧 Hy-MT3 翻译 → 气泡展示译文（可复制）。 */
    /**
     * 悬浮窗菜单「整屏翻译」（对齐 FA CaptureStateRouter.runInPlace）：
     * 逐框 OCR 文字 → 逐框短段翻译（短框是轻量模型强项，避长输入坍缩）→ 译文贴图回原位。
     */
    private fun triggerScreenTranslateFromOverlay() {
        // 菜单收起由子项点击的 OverlayMenuWindow.hide() 负责；截屏前的同步摘除由
        // SelfCaptureShield.onHide() → menuWindow.detachForCapture() 负责。此处不再 hide——
        // 曾因这里再 hide 一次造成"消失两次"的闪烁（200ms 动画被 cancel 重播）。
        val container = (applicationContext as? MeaPetApplication)?.container ?: return
        // 两重防护各自回执（同 ASR 口径）：缺模型说缺模型，开关关掉说开关关掉——
        // 混成一句会让「在本页打开开关」这个指引指错地方
        if (!container.translationModelManager.isModelReady()) {
            bubbleWindow?.addBubble(getString(R.string.overlay_translate_not_ready))
            return
        }
        if (!container.settingsManager.isTranslationEnabled()) {
            bubbleWindow?.addBubble(getString(R.string.translation_switch_off))
            return
        }
        serviceScope.launch {
            val overlay = com.meapet.mobile.tts.translation.TranslationOverlay(this@FloatingLive2dService).also {
                translationOverlay = it
            }
            try {
                when (val read = container.screenRecognitionController.readScreen(ocrOnly = true)) {
                    is com.meapet.mobile.screen.ScreenRead.Ok -> {
                        if (read.items.isEmpty()) {
                            bubbleWindow?.addBubble(getString(R.string.overlay_translate_empty))
                            return@launch
                        }
                        val target = container.settingsManager.getTranslationTargetLang()
                        val engine = com.meapet.mobile.tts.translation.TranslationEngine(
                            container.translationModelManager,
                        )
                        try {
                            val translated = mutableListOf<com.meapet.mobile.tts.translation.TranslatedItem>()
                            // 进度气泡：同一条更新文本（addBubble 每次新增会淡出，不持久）
                            var progressBubble: android.widget.TextView? = bubbleWindow?.addBubble(
                                getString(R.string.overlay_translate_progress_fmt, 0, read.items.size))
                            // 一次算好全量框的静态最大扩张边界（横向对称、不压邻居），逐框翻译时按 idx 取用
                            val maxRects = overlay.prepare(read.items.map { it.box }, read.srcW, read.srcH)
                            for ((idx, item) in read.items.withIndex()) {
                                progressBubble?.text = getString(
                                    R.string.overlay_translate_progress_fmt, idx + 1, read.items.size)
                                val out = withContext(Dispatchers.IO) { engine.translate(item.text, target) }
                                if (out.isNotBlank()) {
                                    val ti = com.meapet.mobile.tts.translation.TranslatedItem(
                                        item.text, out.trim(), item.box)
                                    translated.add(ti)
                                    overlay.addOne(ti, read.srcW, read.srcH, maxRects[idx])  // 译完一块立即贴；在静态边界内自适应译文宽度
                                }
                            }
                        } finally {
                            engine.close()
                        }
                    }
                    else -> bubbleWindow?.addBubble(getString(R.string.overlay_translate_read_fail))
                }
            } catch (e: Exception) {
                android.util.Log.w("FloatingLive2d", "翻译失败", e)
                overlay.clear()
                bubbleWindow?.addBubble(getString(R.string.overlay_translate_failed_fmt, e.message ?: "未知"))
            }
        }
    }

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
     * 小工具 OCR 公共链路：弹全屏框选层（模态、拖出选区）→ 松手按选区抠图端侧 OCR →
     * 把识别文本交给 [onText]。做法照 FloatingAssistant 原项目 RegionSelectView，
     * 文字不上传、不落盘。服务未连/未识别均给明确提示，不静默。
     * OCR复制与OCR朗读共用此链路，只在拿到文本后的动作不同。
     */
    private fun pickRegionThen(onText: (String) -> Unit) {
        val container = (applicationContext as? MeaPetApplication)?.container ?: return
        val controller = container.screenRecognitionController
        serviceScope.launch {
            val shown = controller.showRegionSelect(
                getString(R.string.overlay_region_hint),
                object : RegionSelectView.Listener {
                    override fun onSelected(x0: Int, y0: Int, x1: Int, y1: Int) {
                        // 先移除框选层再取帧，否则遮罩被拍进源图污染 OCR
                        controller.hideRegionSelect()
                        serviceScope.launch {
                            val text = controller.recognizeRegion(intArrayOf(x0, y0, x1, y1))
                            if (text.isEmpty()) {
                                bubbleWindow?.addBubble(getString(R.string.toolbox_ocr_no_text))
                                return@launch
                            }
                            onText(text)
                        }
                    }

                    override fun onCancelled() {
                        controller.hideRegionSelect()
                    }
                },
            )
            if (!shown) {
                bubbleWindow?.addBubble(screenReadFailureText(ScreenRead.ServiceUnavailable))
            }
        }
    }

    /** 小工具「OCR复制」：框选 → 文本写系统剪贴板 + 气泡回执。 */
    private fun triggerOcrCopyFromOverlay() {
        pickRegionThen { text ->
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
            cm.setPrimaryClip(android.content.ClipData.newPlainText("MeaPet OCR", text))
            bubbleWindow?.addBubble(getString(R.string.toolbox_ocr_copy_done))
            Log.i(TAG, "OCR复制(框选)成功：${text.length} 字")
        }
    }

    /**
     * 小工具「OCR朗读」：框选 → 文本交 TTS 分段链播（复用 speakLongText）。
     * 语音包未就绪时提示（不静默），与系统气泡朗读入口同一口径。
     */
    private fun triggerOcrReadAloudFromOverlay() {
        val container = (applicationContext as? MeaPetApplication)?.container ?: return
        if (container.ttsModelManager.state.value !is com.meapet.mobile.tts.model.TtsModelState.Ready) {
            bubbleWindow?.addBubble(getString(R.string.read_aloud_model_not_ready))
            return
        }
        pickRegionThen { text ->
            // 合成阶段先给一条等待气泡（TTS 首次加载模型要数秒），出声/失败时收起换成结果
            val waitBubble = bubbleWindow?.addBubble(getString(R.string.toolbox_ocr_read_aloud_synthesizing))
            serviceScope.launch {
                container.ttsManager.speakLongText(text)
                // TtsManager 的 isPlaying 在首块合成完、真正出声时才置 true（合成/排队阶段为 false）。
                // 等它翻 true 再提示，否则用户会看到"开始朗读"却没声音。
                // speakLongText 内部先把 isPlaying 置 false，故这里 first{it} 只会等本次的首块。
                val started = kotlinx.coroutines.withTimeoutOrNull(15_000L) {
                    container.ttsManager.isPlaying.first { it }
                }
                waitBubble?.let { bubbleWindow?.dismissBubble(it) }
                if (started == true) {
                    bubbleWindow?.addBubble(getString(R.string.toolbox_ocr_read_aloud_started))
                    Log.i(TAG, "OCR朗读(框选)开始发声：${text.length} 字")
                } else {
                    bubbleWindow?.addBubble(getString(R.string.toolbox_ocr_read_aloud_failed))
                    Log.w(TAG, "OCR朗读(框选)未能在 15s 内开始发声：${text.length} 字")
                }
            }
        }
    }

    /** 读屏失败各档文案（识屏提问与小工具 OCR 复制共用，避免两处重复 when）。 */
    private fun screenReadFailureText(read: ScreenRead): String = getString(
        when (read) {
            ScreenRead.MasterOff -> R.string.overlay_bubble_screen_master_off
            ScreenRead.Blacklisted -> R.string.overlay_bubble_screen_blacklisted
            ScreenRead.SelfWindow -> R.string.overlay_bubble_screen_self_window
            ScreenRead.NotInteractive -> R.string.overlay_bubble_screen_not_interactive
            ScreenRead.ServiceUnavailable -> if (
                ScreenRecognitionAccess.stateOf(
                    applicationContext,
                    (applicationContext as? MeaPetApplication)?.container?.screenRecognitionController?.isServiceAttached == true,
                ) == ScreenRecognitionAccess.ServiceState.ENABLED_NOT_BOUND
            ) R.string.overlay_bubble_screen_enabled_not_bound
            else R.string.overlay_bubble_screen_service_unavailable
            else -> R.string.overlay_bubble_screen_no_text
        }
    )

}
