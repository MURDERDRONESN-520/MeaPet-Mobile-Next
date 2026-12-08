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

package com.meapet.mobile.live2d

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.opengl.GLES20
import android.util.Log
import com.live2d.sdk.cubism.framework.CubismFramework
import com.live2d.sdk.cubism.framework.rendering.android.CubismShaderAndroid
import com.meapet.mobile.live2d.audio.VoicePlayer
import java.security.SecureRandom

/**
 * Singleton application delegate — manages Cubism SDK lifecycle,
 * OpenGL state, and owns the View + TextureManager.
 */
@SuppressLint("StaticFieldLeak")
class Live2dDelegate private constructor() {

    companion object {
        private const val TAG = "Live2dDelegate"
        private const val STARTUP_TAG = "StartupStub"

        // ── 语音分区目录常量 ──
        private const val VOICE_DIR_UPPER    = "voice/upper"
        private const val VOICE_DIR_LOWER_L  = "voice/lower_left"
        private const val VOICE_DIR_LOWER_R  = "voice/lower_right"

        /** 从文件名提取显示文本："jp_哼。.ogg" → "哼。" */
        fun textFromFilename(name: String): String =
            name.substringAfter("_").substringBeforeLast(".")

        @Volatile
        private var instance: Live2dDelegate? = null

        /**
         * TTS 语音停止回调（互斥：触摸语音响起时停掉 TTS）。
         * 由 app 容器注入，避免 live2d 包反向依赖 TTS。
         */
        @Volatile
        var ttsStopper: (() -> Unit)? = null

        /** TTS 是否正在播放（触摸语音触发时用于决定是否先停 TTS）。 */
        @Volatile
        var ttsPlayingChecker: (() -> Boolean)? = null

        /**
         * 单击取诗 hook（app 容器注入，见 AppContainer.wireMainScreenClickPoetry）。
         * 轻触命中模型区域时调用，坐标一并传入——检索线失败时容器要靠它把这一发
         * 交还 [Live2dDelegate.triggerZoneFeedback]（人工裁决 2026-10-18）。
         * 返回 true = 本次轻触被取诗流程认领（不再触发分区语音）；false = 走原分区语音。
         * GL 线程调用，须快速返回。
         */
        @Volatile
        var clickPoetryTapHandler: ((Float, Float) -> Boolean)? = null

        fun getInstance(): Live2dDelegate {
            return instance ?: synchronized(this) {
                instance ?: Live2dDelegate().also { instance = it }
            }
        }
    }

    @Volatile
    private var _activity: Activity? = null
    /** 安全获取 Activity，可能为 null（GL 线程中可能尚未赋值或被销毁）。 */
    val activity: Activity? get() = _activity
    // 各调用方已用 try-catch 保护，使用时注意空安全

    /** Application context——资源加载用，不随 Activity 生命周期失效，避免泄漏 Activity。 */
    @Volatile
    private var _appContext: Context? = null
    val appContext: Context? get() = _appContext

    val textureManager = Live2dTextureManager()
    var view = Live2dView()
        private set

    /** 主界面背景壁纸渲染器（GL 线程内绘制，无壁纸时 no-op）。 */
    val wallpaper = WallpaperRenderer()

    /** 静态立绘渲染器（PNG 形象；内置/Live2D 形象下不画）。 */
    val portrait = PortraitRenderer()

    /** 主界面背景壁纸文件绝对路径；null = 默认纯色。主线程写、GL 线程每帧读。 */
    var wallpaperPath: String?
        get() = wallpaper.desiredPath
        set(value) { wallpaper.desiredPath = value }

    /** 主界面背景壁纸模糊强度（0~1）。主线程写、GL 线程每帧读。 */
    var wallpaperBlur: Float
        get() = wallpaper.blur
        set(value) { wallpaper.blur = value }

    var windowWidth = 0
        private set
    var windowHeight = 0
        private set

    private var isCaptured = false

    /** 触摸分区是否启用（设置页内禁用，防止穿透触发语音）。 */
    @Volatile
    var zoneTouchEnabled = true

    /**
     * 主界面被全屏 Compose 层独占（对局页）时置位：这条触摸观察器挂在**根布局**上，
     * 早于子 View 分发就收到每个事件，Compose 侧怎么吞都拦不住它——不闸的话，
     * 在棋盘上落子会同时触发形象分区语音/单击取诗（装机实证第 5 轮）。
     *
     * 只作用于主界面窗口这条链路：悬浮窗的触摸不走这三个方法，不受这里影响。
     */
    @Volatile
    var fullScreenLayerOwnsTouch = false

    /**
     * 立绘此刻在不在台上。档3（全白）把白区铺满全屏，形象被整个盖住，
     * 而这条旁路观察器照收不误——不闸的话点一片纯白也会放出分区语音与取诗
     * （人 2026-11-16 裁：档3 的触摸区要抛弃所有接收到的输入）。
     */
    @Volatile
    var petOnStage = true

    /**
     * 启动期独占页（迁移 / 统一知情 / 升级备份 / 转换失败）在屏时置位
     * （人 2026-12-02 报：升级前导出页点进触摸区会播放音频）。
     *
     * 与 [fullScreenLayerOwnsTouch] 分开，因为那条归 ChatScreen/GameScreen 的
     * save-restore 生命周期：独占页把 ChatScreen 移出组合时，它的 onDispose 会把
     * 共用字段按进入时的旧值抹回去，两条链互相踩踏。这条只由独占页自己的
     * DisposableEffect 单向置位/复位，不与那条交叉。
     */
    @Volatile
    var startupExclusivePageOwnsTouch = false

    /**
     * 开场白面板（daily-opening-story）在屏时置位。它与上面的启动期独占页闸**分开**：
     * 独占页替换主界面、由启动链的 DisposableEffect 单向置位；开场白面板压在照常可用的
     * ChatScreen 上、由面板自己的 DisposableEffect 置位。两条链各自独立、不共用布尔，
     * 免得一方 onDispose 把另一方刚设的闸抹回旧值（同 fullScreenLayerOwnsTouch 的竞态教训）。
     */
    @Volatile
    var storyOverlayOwnsTouch = false

    /** 上面五道闸的并集：任何一道成立，这次输入就不属于形象。 */
    private val touchBypassed: Boolean
        get() = PetPlacement.adjusting || fullScreenLayerOwnsTouch ||
            startupExclusivePageOwnsTouch || storyOverlayOwnsTouch || !petOnStage

    /** 背景色 RGBA（0~1），跟随主题变化。默认浅色。
     *  Kotlin 的 @Volatile 只作用于单个属性，四个通道需各自标注。 */
    @Volatile
    var bgR = 0.98f
    @Volatile
    var bgG = 0.98f
    @Volatile
    var bgB = 0.98f
    @Volatile
    var bgA = 1.0f

    private val cubismOption = CubismFramework.Option()

    /**
     * Cubism SDK 是否已成功启动（32 位 ARM 无原生核心时降级为壁纸/静态立绘模式）。
     * 所有 native 调用入口都先看它，避免任何一处漏判走到 UnsatisfiedLinkError。
     */
    private val cubismReady: Boolean

    init {
        // 探测必须最先：不可用时连 startUp 都不能调（它会加载 .so）。
        val available = Live2dSupport.isAvailable
        if (available) {
            cubismOption.logFunction = Live2dPal.PrintLogFunction()
            cubismOption.loggingLevel = Live2dDefine.CUBISM_LOGGING_LEVEL
            cubismOption.loadFileFunction = Live2dPal.LoadFileFunction()

            CubismFramework.cleanUp()
            CubismFramework.startUp(cubismOption)
            Log.d(TAG, "CubismFramework started")
        } else {
            Log.w(TAG, "Live2D unavailable on this ABI, running in wallpaper-only mode")
        }
        cubismReady = available
    }

    /** 本设备是否真的能渲染 Live2D 模型（false = 降级为壁纸/静态立绘背景）。 */
    val isModelAvailable: Boolean get() = cubismReady

    fun onStart(activity: Activity) {
        this._activity = activity
        this._appContext = activity.applicationContext
    }

    fun onStop() { /* no-op */ }

    /** 悬浮窗 Service 单独入口：只提供 application context，供无 Activity 时加载资源。 */
    fun attachContext(context: Context) {
        if (_appContext == null) _appContext = context.applicationContext
    }

    /**
     * Activity 销毁时清除对它的强引用，避免共享单例长期持有已销毁的 Activity。
     * appContext 保留（application 级，不会泄漏）。仅当传入的正是当前持有者时清除，
     * 防止竞态下误清后来者。
     */
    fun onActivityDestroyed(activity: Activity) {
        if (_activity === activity) {
            _activity = null
        }
    }

    fun onDestroy() {
        if (cubismReady) {
            // A4：解析已后台化，dispose 前等在途解析跑完——framework 不能对着
            // 还在解析的线程析构（moc3/动作解析要读 framework 侧的 id 管理与日志钩子）。
            try {
                Live2dManager.getInstance().joinLoad()
            } catch (_: Exception) { /* 单例已释放等边缘：不挡销毁 */ }
            view.close()
            CubismShaderAndroid.getInstance().releaseInvalidShaderProgram()
            CubismShaderAndroid.deleteInstance()
            Live2dManager.releaseInstance()
            CubismFramework.dispose()
            Log.d(TAG, "CubismFramework disposed")
        }
        instance = null
    }

    fun onSurfaceCreated() {
        // 启动归因桩：各段耗时（uptime ms），实测完随 A1/A2 修正一并删除或降级
        val tStart = android.os.SystemClock.uptimeMillis()
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glEnable(GLES20.GL_BLEND)
        GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA)
        // 只有这里能问设备"单张纹理最大多大"，导入侧在非 GL 线程问不到，只能缓存这一份
        PetGlLimits.readFromContext()

        // 背景壁纸/立绘不依赖 Cubism：降级模式下也要重建，否则背景变裸清屏色。
        wallpaper.reset()
        portrait.reset()

        if (!cubismReady) {
            Log.i(TAG, "onSurfaceCreated: Live2D degraded, only wallpaper/portrait active")
            return
        }

        // 旧 GL 上下文已失效，彻底清理并重建（CSDN 文章指出的关键）
        textureManager.releaseInvalidTextures()
        view.close()
        view = Live2dView()           // ← 创建新 View，官方示例就是这样做的
        Log.d(STARTUP_TAG, "surfaceCreated: gl-reset ${elapsed(tStart)} ms")

        Live2dPal.updateTime()

        if (!CubismFramework.isInitialized()) {
            CubismFramework.initialize()
        }
        Log.d(STARTUP_TAG, "surfaceCreated: framework-init ${elapsed(tStart)} ms")

        // 旧实现 getInstance().releaseInvalidShaderProgram() + deleteInstance()：
        // getInstance 在冷启动会全量生成 494 个 shader program（实测 671 ms），下一行
        // deleteInstance 又立刻全部丢弃，首帧渲染再重编一遍（444 ms）——白扔一遍。
        // 只 deleteInstance：null 时安全 no-op（冷启动），上下文重建时释放旧句柄，
        // 首次渲染自行重建。实测见 evidence/startup-speed-optimization/startup-attribution-stubs-2026-11-10.md
        CubismShaderAndroid.deleteInstance()
        Log.d(STARTUP_TAG, "surfaceCreated: shader-delete-instance ${elapsed(tStart)} ms")

        // 强制重新加载模型（A4：本行只做 GL 侧清理 + 后台解析排程，立即返回；
        // 首帧起壁纸/清屏照常绘制，模型就绪后经 run() 里的 adoptPending 上屏——A3）
        Live2dManager.getInstance().resetModel()
        Log.d(STARTUP_TAG, "surfaceCreated: resetModel ${elapsed(tStart)} ms")

        Log.d(STARTUP_TAG, "surfaceCreated: total ${elapsed(tStart)} ms")
    }

    private fun elapsed(from: Long): Long = android.os.SystemClock.uptimeMillis() - from

    fun onSurfaceChanged(width: Int, height: Int) {
        GLES20.glViewport(0, 0, width, height)
        windowWidth = width
        windowHeight = height

        if (!cubismReady) return

        view.initialize()
        view.initializeSprite()

        Live2dManager.getInstance().setRenderTargetSize(width, height)
        Log.d(TAG, "onSurfaceChanged: ${width}x$height")
    }

    fun run() {
        if (Live2dRenderState.consumeShaderResetRequest()) {
            // 悬浮窗的 GL 上下文已销毁，它的 shader 在当前上下文无效。
            // 跳过 releaseInvalidShaderProgram（跨上下文 GL 操作会崩溃），直接重建。
            CubismShaderAndroid.deleteInstance()
            Log.d(TAG, "Shader state reset after overlay closed")
        }

        if (Live2dRenderState.overlayActive.value) return

        if (cubismReady) {
            // 用户切换了形象：在本帧（GL 线程）重建模型 / 释放旧立绘纹理
            if (PetFormReload.consumeMain()) {
                Live2dManager.getInstance().resetModel()
                portrait.reset()
            }

            // A4：后台解析完成的模型在此认领（GL 线程建 renderer + 纹理上传后发布）。
            // 未就绪时是零开销 volatile 读；就绪前本帧只画壁纸/立绘（A3 壁纸先于模型）。
            Live2dManager.getInstance().adoptPending()

            Live2dPal.updateTime()
        }

        GLES20.glClearColor(bgR, bgG, bgB, bgA)
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT or GLES20.GL_DEPTH_BUFFER_BIT)
        GLES20.glClearDepthf(1.0f)

        // ── 背景壁纸层：清屏（纯色兜底）之后、Live2D 模型绘制之前 ──
        // 无壁纸时 onFrame 是 no-op，清屏纯色照旧。悬浮窗走独立渲染器，不受影响。
        // 启动归因桩：壁纸首帧会同步解码，只有解码帧（>16ms）才值得打一行，稳态帧全静默
        val tWall = android.os.SystemClock.uptimeMillis()
        try {
            wallpaper.onFrame(windowWidth, windowHeight)
        } catch (e: Exception) {
            Log.e(TAG, "Wallpaper render error: ${e.message}")
        }
        val wallCost = elapsed(tWall)
        if (wallCost > 16) Log.d(STARTUP_TAG, "run: wallpaper-onFrame $wallCost ms")

        // ── 静态立绘：不吃 Live2D，画一张图就够（壁纸照旧在下层）──
        val imagePath = PetFiles.imageFile()
        if (imagePath != null) {
            portrait.desiredPath = imagePath
            try {
                portrait.onFrame(windowWidth, windowHeight)
            } catch (e: Exception) {
                Log.e(TAG, "Portrait render error: ${e.message}")
            }
            return
        }

        // 降级模式：壁纸/静态立绘已画完，没有 Live2D 模型可渲染。
        if (!cubismReady) return

        try {
            view.render()
        } catch (e: Exception) {
            Log.e(TAG, "Render error: ${e.message}")
        }
    }

    // ── 触摸跟随 ──
    // 像素坐标 → 归一化 [-1, 1]（Y 轴翻转：Android 顶部=0，OpenGL 底部=-1）

    fun onTouchBegan(x: Float, y: Float) {
        // 调位期间整条旁路闸掉：这条观察器不分层级地喂每个事件，
        // 不闸的话拖形象的同时会触发视角跟随、松手还会放出取诗或分区语音。
        // 全屏对局页同理——棋盘上的落子不该同时摸到形象。
        if (touchBypassed || !cubismReady) return
        mouseX = x; mouseY = y
        touchDownX = x; touchDownY = y; touchDownTime = System.currentTimeMillis()
        isCaptured = true
        if (windowWidth > 0 && windowHeight > 0) {
            Live2dManager.getInstance().onDrag(
                ((x / windowWidth) * 2f - 1f).coerceIn(-1f, 1f),
                (-((y / windowHeight) * 2f - 1f)).coerceIn(-1f, 1f)
            )
        }
    }

    fun onTouchMoved(x: Float, y: Float) {
        if (touchBypassed || !cubismReady) return
        mouseX = x; mouseY = y
        if (isCaptured && windowWidth > 0 && windowHeight > 0) {
            Live2dManager.getInstance().onDrag(
                ((x / windowWidth) * 2f - 1f).coerceIn(-1f, 1f),
                (-((y / windowHeight) * 2f - 1f)).coerceIn(-1f, 1f)
            )
        }
    }

    private val secureRandom = SecureRandom()
    private var mouseX = 0f
    private var mouseY = 0f

    // ── 触摸分区系统 ──

    private var touchDownX = 0f
    private var touchDownY = 0f
    private var touchDownTime = 0L

    /** 已创建的 VoicePlayer 缓存，按子目录 key 存储，复用同一个播放器。
     *  用 ConcurrentHashMap：ensureVoicePlayer 在 GL 线程（触摸事件），
     *  stopTouchVoices 经 TtsManager 在协程线程，两线程并发访问需线程安全容器。 */
    private val voicePlayers = java.util.concurrent.ConcurrentHashMap<String, VoicePlayer>()

    /** 获取或创建 VoicePlayer（需要 Context，在 onStart 后可用）。 */
    private fun ensureVoicePlayer(dir: String): VoicePlayer? {
        voicePlayers[dir]?.let { return it }
        val ctx = _appContext ?: _activity?.applicationContext ?: return null
        return VoicePlayer(ctx, dir).also { voicePlayers[dir] = it }
    }

    /** 停止当前所有正在播放的语音，确保新触发的语音立即生效。 */
    private fun stopAllVoices() {
        voicePlayers.values.forEach { it.stop() }
    }

    /** 供外部（TTS 互斥）停止所有触摸语音。 */
    fun stopTouchVoices() = stopAllVoices()

    /** 判断是否为轻触（非拖动）。阈值：移动≤30px、时长≤400ms。 */
    private fun isTap(x: Float, y: Float): Boolean {
        val dx = x - touchDownX
        val dy = y - touchDownY
        val dist = kotlin.math.sqrt((dx * dx + dy * dy).toDouble()).toFloat()
        val duration = System.currentTimeMillis() - touchDownTime
        return dist < 30f && duration < 400L
    }

    // ── 触摸分区定义 ──

    /**
     * 检测触摸分区。调用前须已过 [isInsideModel]。
     * @return (显示文本, 子目录名, 文件名)，语音目录为空则 null
     */
    private fun detectZone(x: Float, y: Float): Triple<String, String, String>? {
        val rect = currentRect() ?: return null
        val zone = PortraitFit.zoneOf(rect, x, y)
        val dir = when (zone) {
            PortraitFit.TapZone.UPPER -> VOICE_DIR_UPPER
            PortraitFit.TapZone.LOWER_LEFT -> VOICE_DIR_LOWER_L
            PortraitFit.TapZone.LOWER_RIGHT -> VOICE_DIR_LOWER_R
        }

        val vp = ensureVoicePlayer(dir) ?: return null
        val files = vp.listVoices()
        if (files.isEmpty()) return null

        val file = files[secureRandom.nextInt(files.size)]
        return Triple(textFromFilename(file), dir, file)
    }

    /**
     * 形象当前占屏的矩形——命中判定与分区 T 都从它推。
     *
     * **基准每种形态各一个**：PNG 是 `containRect`（贴底最大内接框）；
     * Live2D 是 `PortraitFit.live2dBaseRect`，它近似的是 `Live2dManager` 的 Cubism 投影
     * 把模型画到哪，根本不经过 containRect。
     * 摆位变换只有一份：`PortraitFit.place(基准, 屏幕, Placement)`；
     * Live2D 的绘制侧用 `PortraitFit.clipAffine` 把同一个变换表达成 clip 仿射喂给投影，
     * 两边同源，所以画面与命中框不会分家（这条不变量有单测直接断言）。
     */
    private fun currentRect(): PortraitFit.Rect? = hitRect()

    /**
     * GL surface 的尺寸。**摆位的所有比例都以它为基准**，手势侧也必须用它换算。
     *
     * 之前调位层拿自己的 `size` 去除增量，而命中框拿这个尺寸去乘——两者一旦不等
     * （inset、父容器 padding、分屏都可能造成），框跟着手指走、画面按另一个速率走，
     * 症状就是"不跟手、像匀速爬向手指"加上"交点脱离模型"。用同一个数就没这个变量了。
     */
    fun surfaceSize(): Pair<Int, Int>? =
        if (windowWidth > 0 && windowHeight > 0) windowWidth to windowHeight else null

    /**
     * 当前形态的**基准**矩形（还没施加摆位）。
     *
     * 调位的可达带要的是它：带随形态（PNG 的 contain 框 vs Live2D 的手调框）、
     * 画布尺寸与当前缩放一起变，写死任何一个数都会在另一种形态上算错。
     */
    fun baseRect(): PortraitFit.Rect? {
        if (windowWidth <= 0 || windowHeight <= 0) return null
        return if (PetFiles.imageFile() != null) {
            val aspect = portrait.imageAspect ?: return null
            PortraitFit.containRect(windowWidth, windowHeight, aspect)
        } else {
            PortraitFit.live2dBaseRect(windowWidth, windowHeight)
        }
    }

    /**
     * 命中判定实际用的矩形。公开只给开发者选项的「显示触摸 T 字」覆盖层用——
     * 它必须画**这个函数算出来的东西**，而不是自己再算一遍，
     * 否则这个调试工具本身就成了第二个真值。
     */
    fun hitRect(): PortraitFit.Rect? {
        val base = baseRect() ?: return null
        return PortraitFit.place(base, windowWidth, windowHeight, PetPlacement.placement())
    }

    /** 分区与取诗的命中判定基准（PNG 走摆位后的实际显示框，Live2D 走手调矩形）。 */
    private fun isInsideModel(x: Float, y: Float): Boolean {
        val r = currentRect() ?: return false
        return x >= r.left && x <= r.right && y >= r.top && y <= r.bottom
    }

    /**
     * 分区语音反馈：检测分区、互斥停 TTS、随机播一条并广播 tap 消息。
     *
     * 从 [onTouchEnd] 抽出，供取诗流程失败时容器**交还这一发**复用（人工裁决 2026-10-18：
     * 检索线全部失败档统一 → 回退预制语音 + 报错提示）。线程口径与 onTouchEnd 现状一致：
     * VoicePlayer 全读写走锁、emitTapMessage 是 tryEmit，GL 线程与协程线程皆可调用；
     * 但**不做** isTap/isInsideModel 检查——那是触摸判定的事，交还时坐标早已成立。
     */
    fun triggerZoneFeedback(x: Float, y: Float) {
        val zone = detectZone(x, y)
        if (zone != null) {
            val (text, dir, file) = zone
            // 互斥：TTS 正在朗读时先停掉，再播触摸语音
            if (ttsPlayingChecker?.invoke() == true) ttsStopper?.invoke()
            // 先停止所有正在播放的语音（包括其他分区的），再播放新语音
            stopAllVoices()
            ensureVoicePlayer(dir)?.play(file)
            // 广播消息到 ChatViewModel
            Live2dManager.emitTapMessage(text)
        }
    }

    fun onTouchEnd(x: Float, y: Float) {
        // 调位期间不放任何反馈，但要把捕获态收干净——不然摆位是在一次拖拽中途开始的，
        // isCaptured 会一直挂着，退出调位后第一次触摸表现得像还在拖。
        if (touchBypassed) {
            isCaptured = false
            return
        }
        mouseX = x; mouseY = y
        isCaptured = false
        if (!cubismReady) return
        Live2dManager.getInstance().onDrag(0.0f, 0.0f)

        // 检测轻触 → 分区反馈（仅在聊天页启用，防止设置页穿透）
        if (zoneTouchEnabled && isTap(x, y) && isInsideModel(x, y)) {
            // 单击取诗优先于分区语音：handler 返回 true = 本次轻触已被取诗流程认领
            if (clickPoetryTapHandler?.invoke(x, y) == true) return
            triggerZoneFeedback(x, y)
        }
    }
}
