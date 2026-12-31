/*
 * Copyright (c) 2026 llz121517
 * Copyright (c) 2026 FlexiAtom
 * Copyright (c) 2026 furina315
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

package com.meapet.mobile.ui

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.ColorDrawable
import android.net.Uri
import android.opengl.GLSurfaceView
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.util.Log
import android.view.MotionEvent
import android.view.WindowManager
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.meapet.mobile.core.AppInfo
import com.meapet.mobile.core.isDarkTheme
import com.meapet.mobile.app.AppContainer
import com.meapet.mobile.app.MeaPetApplication
import com.meapet.mobile.R
import com.meapet.mobile.diary.DiaryBackfillOutcome
import com.meapet.mobile.viewmodel.BackupViewModel
import com.meapet.mobile.viewmodel.DiaryViewModel
import com.meapet.mobile.keepalive.KeepAliveKind
import com.meapet.mobile.keepalive.PetKeepAlive
import com.meapet.mobile.keepalive.RestartPolicy
import com.meapet.mobile.live2d.Live2dDelegate
import com.meapet.mobile.live2d.Live2dRenderState
import com.meapet.mobile.live2d.Live2dRenderer
import com.meapet.mobile.live2d.PetPlacement
import com.meapet.mobile.live2d.overlay.FloatingLive2dService
import com.meapet.mobile.shizuku.ManagedPermission
import com.meapet.mobile.shizuku.ShizukuAutoGrant
import com.meapet.mobile.shizuku.ShizukuAuth
import rikka.shizuku.Shizuku
import com.meapet.mobile.ui.component.UpgradeBackupDialog
import com.meapet.mobile.ui.screen.ChatScreenContent
import com.meapet.mobile.ui.theme.MeaPetTheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

/** 强等待弹窗的进度态：writingDay ≠ null 表示那天的生成请求在路上（「等API」就算一个状态）。 */
private data class DiaryBackfillWait(val done: Int, val total: Int, val writingDay: LocalDate?)

/**
 * 主入口 Activity。
 *
 * ## 设计原则
 * - `launchMode="singleTask"` 防止重复实例
 * - `isTaskRoot` 防护 Android 15+ 兼容性
 * - GLSurfaceView + ComposeView 混合渲染
 * - 所有系统回调均 try-catch 保护
 */
class MainActivity : ComponentActivity() {

    private lateinit var glSurfaceView: GLSurfaceView

    /** 系统文本气泡入口带来的待注入文字；StateFlow 保证冷启首次组合也能拿到。 */
    private val pendingTalk = MutableStateFlow<String?>(null)
    /** 应用快捷方式「设置」条目：待跳转设置页的一次性信号（onCreate/onNewIntent 两路都写这里）。 */
    private val pendingShortcutSettings = MutableStateFlow(false)
    /** 主界面 ASR「关掉仅填写」时的待发送文字（与 pendingTalk 区分：这个直接发送不进输入框）。 */
    private val pendingAsrSend = MutableStateFlow<String?>(null)

    /**
     * 授权后「权限没授完」激活卡（Shizuku 权限补全，人裁 2026-12-31）：旧版启动时用 Shizuku
     * 静默补全所有权限，已废除——改为 Shizuku 授权完成后检测到缺失权限时弹小卡片问是否
     * 一键激活，不激活就什么都不动。授权结果监听器置值，composable 树渲染卡片；null = 不显示。
     */
    private val shizukuGrantOffer = mutableStateOf<List<ManagedPermission>?>(null)

    /** Shizuku 授权结果监听：激活完成（GRANTED）后跑一次缺失权限检测。 */
    private val shizukuPermResultListener =
        Shizuku.OnRequestPermissionResultListener { _, grantResult ->
            if (grantResult == PackageManager.PERMISSION_GRANTED) {
                runOnUiThread { checkShizukuGrantOffer() }
            }
        }

    // ── fa-asr 主界面语音输入（与悬浮窗各自独立实例，只共用 AsrModelManager 模型目录）──
    /**
     * 主界面语音阶段，驱动输入框占位文案（AsrController 只有回调、无 StateFlow，故这里存一份）。
     * 「正在录音」/「识别中」换的是整条占位串（人裁 2026-12-15，见 asr-press-capture-first-feedback）。
     */
    private val mainAsrState =
        MutableStateFlow<com.meapet.mobile.asr.AsrController.State>(
            com.meapet.mobile.asr.AsrController.State.Idle,
        )
    /** 按住说话竞态：权限弹窗在途时松手，补完不再 start（对齐悬浮窗 voiceHeld 口径）。 */
    private var mainVoiceHeld = false

    /**
     * 主界面 AsrController：lifecycleScope 让 onSegment/onState 回调在主线程，可直接更新 Compose/ViewModel。
     * by lazy 首次访问在首次点语音按钮之后，此时 container 已在 onCreate 赋值。
     */
    private val mainAsrController by lazy {
        val c = container
        com.meapet.mobile.asr.AsrController(
            scope = lifecycleScope,
            callbackScope = lifecycleScope,
            modelDirPath = c.asrModelManager.modelDirPath(),
            onSegment = { text ->
                if (c.settingsManager.isAsrOnlyFill()) {
                    // 复用「系统气泡说说」现成通道：空输入框填入，非空写剪贴板（两头都保住）
                    pendingTalk.value = text
                } else {
                    // 关掉仅填写：走独立通道直接发送（ChatScreen 里 ChatEvent.SendMessage）
                    pendingAsrSend.value = text
                }
            },
            onStopSpeech = { c.ttsManager.stop(); true },
            onState = { state -> mainAsrState.value = state },
        )
    }

    /** 开发者选项「显示触摸 T 字」的覆盖层，与 glSurfaceView 同坐标空间。 */
    private lateinit var tapZoneOverlay: com.meapet.mobile.live2d.TapZoneOverlayView
    private lateinit var container: AppContainer

    /** onCreate 同步读出的壁纸真值，作 Compose collectAsState 的 initial（见 onCreate 预置段注释）。 */
    @Volatile private var initialWallpaperPath: String = ""
    @Volatile private var initialWallpaperBlur: Double = 0.0
    private var insetsController: WindowInsetsControllerCompat? = null


    /**
     * Shizuku 按需授权在途标记（**悬浮窗 / 运行时权限各自独立**，互不吞点击）。
     *
     * 关键教训：曾把两个检查点共用一个 ensureJob，并在在途时 `return` 吞掉点击——结果启动补全的
     * job 一旦在途，用户点「悬浮窗」全被吞，无法进入悬浮窗模式。现改为在途时**直接重放原检查点**
     * （原流程有 requestPermissions / 跳设置兜底，绝不让点击失效），且 ensure 走 IO 线程
     * （Shizuku binder 是跨进程调用，不能占主线程）。
     */
    private var overlayEnsureJob: Job? = null
    private var runtimeEnsureJob: Job? = null

    companion object {
        private const val TAG = "MainActivity"
        /** 应用快捷方式 action（值与 res/xml/shortcuts.xml 的 android:action 一致）。 */
        private const val ACTION_SHORTCUT_OVERLAY = "com.meapet.mobile.SHORTCUT_OVERLAY"
        private const val ACTION_SHORTCUT_SETTINGS = "com.meapet.mobile.SHORTCUT_SETTINGS"
        private const val OVERLAY_PERMISSION_REQUEST = 1001
        private const val NOTIFICATION_PERMISSION_REQUEST = 1002
        /** fa-asr 录音权限请求码（悬浮窗「按住说话」前置）。 */
        private const val RECORD_AUDIO_PERMISSION_REQUEST = 1003
        /**
         * 主界面语音输入录音权限请求码。**绝不复用 1003**——1003 的授权回调会顺带启动悬浮窗
         * 并 moveTaskToBack，主界面录音不能用那条路径。
         */
        private const val MAIN_ASR_RECORD_AUDIO_REQUEST = 1004

    }

    // ── 生命周期 ──────────────────────────────────────

    /**
     * 语言兜底（i18n L2）：仅 <33 生效——包一层 createConfigurationContext 把存储语言带上。
     * 33+ 系统自动应用 per-app locale，AppLocales 原样放行。须在 super 之前包好。
     */
    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(com.meapet.mobile.ui.i18n.AppLocales.applyBaseContext(newBase))
    }

    @SuppressLint("ClickableViewAccessibility", "SourceLockedOrientationActivity")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // isTaskRoot 防护（Android 15+ 兼容）
        // 注意：必须先把 super.onCreate 走完再判断退出，否则系统会因
        // "did not call through to super.onCreate()" 抛 SuperNotCalledException 直接崩溃。
        if (!isTaskRoot) {
            finish()
            return
        }

        // Shizuku 授权结果监听（权限补全卡）：激活完成后检测缺失权限 → 弹卡片问是否一键激活。
        // 旧版启动静默补全已废除（人裁 2026-12-31），见 shizukuGrantOffer 字段注释。
        Shizuku.addRequestPermissionResultListener(shizukuPermResultListener)

        // 交给 Compose 自己处理系统栏/软键盘 inset：
        // 非 edge-to-edge 时框架会在 DecorView 层把系统窗口 inset（含 IME）消费掉，
        // Compose 侧 `WindowInsets.ime` 恒为 0，`Modifier.imePadding()` 因此完全失效
        // ——表现就是「键盘弹起时底部撤销条 / 输入栏不会被顶上来」。
        // 本应用本来就是沉浸式全屏（系统栏由 hideSystemBars() 隐藏），改成
        // edge-to-edge 不改变视觉；IME 避让由各页面根节点的 imePadding() 负责
        // （见 ChatPage / SettingsScreen）。
        // API 30 以下 Compose 拿不到可靠的 IME inset，保持系统默认（窗口 resize/pan），
        // 不能切：切了反而会让输入栏被键盘盖住。
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            WindowCompat.setDecorFitsSystemWindows(window, false)
            // 视口完全交给 Compose：默认的 adjustPan 会在键盘弹起时把整个窗口往上推
            // （输入框在最底部的主页必中），再叠上页面自己的 imePadding 就是"顶两次"，
            // 输入栏与撤销条会错位。关掉系统位移后，IME 避让只剩 imePadding 一次。
            window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING)
        }

        container = MeaPetApplication.from(applicationContext as android.app.Application)

        // 冷启动也是 AppLaunch 事件（self-initiative M2）：记近因边界 + 派发。
        // 与热启同一入口；开场白开着时 talkNow 让位，周期拍由共享 BeatClock 吸收撞车。
        container.noteAppLaunchForInitiative()

        // 系统文本气泡入口：取一次待注入文字（onCreate 冷启路径）。
        readTalkIntent(intent)

        // LaTeX 符号表/字体表解析（实测 1s+）投递到后台：MarkdownText 首次渲染时若在主线程
        // 触发，会把首帧直接卡住（2026-11-15 真机排查结论）。这里在后台提前做完。
        container.applicationScope.launch {
            com.meapet.mobile.ui.component.warmUpLatex(applicationContext)
        }

        // 启动即按持久化主题设定 Live2D 背景与窗口背景，让首帧直接是主题色，
        // 避免"先浅后深"的闪烁（Compose 内 themeModeFlow 异步收集稍后才会接管）。
        // 快照未就绪时 getThemeMode 落到默认值且不读盘：首帧可能浅色一闪，随后由
        // themeModeFlow 订阅修正——onCreate 无法挂起，这个极短窗口只能接受。
        try {
            val themeMode = container.settingsManager.getThemeMode()
            val isDark = isDarkTheme(this, themeMode)
            val bg = if (isDark) intArrayOf(0x14, 0x14, 0x14) else intArrayOf(0xF7, 0xF7, 0xF7)
            Live2dDelegate.getInstance().let { d ->
                d.bgR = bg[0] / 255f; d.bgG = bg[1] / 255f; d.bgB = bg[2] / 255f; d.bgA = 1.0f
            }
            window.setBackgroundDrawable(ColorDrawable(0xFF000000.toInt() or (bg[0] shl 16) or (bg[1] shl 8) or bg[2]))
        } catch (e: Exception) {
            window.setBackgroundDrawable(ColorDrawable(0xFFF7F7F7.toInt()))
        }

        // 首帧即预置背景壁纸路径与模糊强度（从 DataStore 读），避免旋转/重建后先闪纯色再上壁纸；
        // 后续由 Compose 内 wallpaperPathFlow / wallpaperBlurFlow 响应式接管（见 setContent）。
        // 读出的真值同时存进成员变量：Compose collectAsState 的 initial 必须用它——
        // 曾用 initial=""（空串）让首帧把 wallpaperPath 经 ifBlank{null} 篡改回 null、
        // 存储回放再写回真值，每次冷启触发第二次 GL 线程同步解码（wallpaper-initial-clobber）。
        try {
            val d = Live2dDelegate.getInstance()
            initialWallpaperPath = container.settingsManager.getWallpaperPath()
            initialWallpaperBlur = container.settingsManager.getWallpaperBlur()
            d.wallpaperPath = initialWallpaperPath.ifBlank { null }
            d.wallpaperBlur = initialWallpaperBlur.toFloat()
        } catch (_: Exception) {}

        // 主界面单击取诗：与悬浮窗同一道门控（开关 + 概率），命中即异步取诗走 tap 消息通路
        container.wireMainScreenClickPoetry()

        insetsController = WindowCompat.getInsetsController(window, window.decorView).apply {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
        hideSystemBars()

        // GLSurfaceView
        glSurfaceView = GLSurfaceView(this).apply {
            setEGLContextClientVersion(2)
            setRenderer(Live2dRenderer())
            renderMode = GLSurfaceView.RENDERMODE_CONTINUOUSLY
            setPreserveEGLContextOnPause(true)
        }

        // 调试覆盖层：默认藏起来，等设置的流把它打开
        tapZoneOverlay = com.meapet.mobile.live2d.TapZoneOverlayView(this).apply {
            visibility = android.view.View.GONE
        }

        // ComposeView
        val composeView = ComposeView(this).apply {
            setContent {
                val themeMode by container.settingsManager.themeModeFlow
                    .collectAsState(initial = "system")
                val enableDynamicColor by container.settingsManager.enableDynamicColorFlow
                    .collectAsState(initial = true)
                val colorPreset by container.settingsManager.colorPresetFlow
                    .collectAsState(initial = "default")

                // Live2D 背景色跟随主题（onCreate 已同步预置首帧主题色，此处响应后续切换）
                val bgColor = remember(themeMode) {
                    val isDark = isDarkTheme(this@MainActivity, themeMode)
                    if (isDark) floatArrayOf(0.08f, 0.08f, 0.08f)
                    else floatArrayOf(0.97f, 0.97f, 0.97f)
                }
                LaunchedEffect(bgColor) {
                    Live2dDelegate.getInstance().let { d ->
                        d.bgR = bgColor[0]; d.bgG = bgColor[1]; d.bgB = bgColor[2]; d.bgA = 1.0f
                    }
                    // 窗口背景同步跟随主题：onCreate 那一刻设的是当时的（若快照未就绪则可能是
                    // 默认）底色；之后切换主题或 Activity 重建，GL Surface 短暂不可见时露出来的
                    // 窗口底色不会再停留在旧主题上。
                    val r = (bgColor[0] * 255).toInt()
                    val g = (bgColor[1] * 255).toInt()
                    val b = (bgColor[2] * 255).toInt()
                    window.setBackgroundDrawable(
                        ColorDrawable(0xFF000000.toInt() or (r shl 16) or (g shl 8) or b)
                    )
                }

                // 背景壁纸：设置变化实时同步到 GL（GL 线程每帧读，下帧即生效）
                val wallpaperPath by container.settingsManager.wallpaperPathFlow
                    .collectAsState(initial = initialWallpaperPath)
                val wallpaperBlur by container.settingsManager.wallpaperBlurFlow
                    .collectAsState(initial = initialWallpaperBlur)
                LaunchedEffect(wallpaperPath) {
                    Live2dDelegate.getInstance().wallpaperPath = wallpaperPath.ifBlank { null }
                }
                LaunchedEffect(wallpaperBlur) {
                    Live2dDelegate.getInstance().wallpaperBlur = wallpaperBlur.toFloat()
                }

                // ── 统一知情闸（unified-ack-gates）──
                val scope = rememberCoroutineScope()
                val settingsManager = container.settingsManager

                // 本轮启动是否已处理完知情闸（没有 pending，或统一页里全部确认/暂不）；
                // showAckPage = 统一页在展示（启动 pending 时出现，或「现在写日记」撞闸后交回）
                var ackChecked by remember { mutableStateOf(false) }
                var showAckPage by remember { mutableStateOf(false) }

                // 老单份配置 → 多 provider 迁移（multi-provider）：检测出老配置必须先起名迁移，
                // 迁移完成前不放行升级门/补记——它们都依赖 provider 配置存在。
                var showProviderMigration by remember { mutableStateOf(false) }
                var providerMigrationChecked by remember { mutableStateOf(false) }

                // 覆盖升级备份门状态：声明提前——老配置迁移检测依赖它，必须先用后引。
                val backupViewModel: BackupViewModel = viewModel()
                var showUpgradeBackupGate by remember { mutableStateOf(false) }
                var upgradeGateResolved by remember { mutableStateOf(false) }
                // 覆盖升级的**来源** versionCode：必须在备份闸盖章写版本号前捕获，
                // 否则总线启动时会读到新版本号→判成 CURRENT→不跑任何转换。
                var sourceVersionCode by remember { mutableStateOf(0) }
                var currentVersionCode by remember { mutableStateOf(0) }

                // 首次启动（first_launch）：落 first_launch=false；更新检查 opt-in 不再在这弹，
                // 由统一知情页承载（CHOICE 闸，见下）。
                var startupChecked by remember { mutableStateOf(false) }
                // 首装判定要给备份门复用（markFirstLaunchDone 消费掉 first_launch 前先拍下来）
                var wasFirstLaunch by remember { mutableStateOf(false) }
                LaunchedEffect(Unit) {
                    // 快照未就绪时 isFirstLaunch() / 计数自增都会落到空快照的默认值：
                    // 误判首启会 markFirstLaunchDone() 并写持久化状态、无法自愈，
                    // 计数自增则会把真实打开次数清掉——都必须先等预热完成。
                    settingsManager.awaitLoaded()
                    val firstLaunch = settingsManager.isFirstLaunch()
                    wasFirstLaunch = firstLaunch
                    if (firstLaunch) {
                        settingsManager.markFirstLaunchDone()
                    }
                    // 启动判定跑完才允许后续逻辑读这两个弹窗状态——否则会读到"尚未置位"的 false
                    startupChecked = true
                }

                // 老配置迁移检测：必须在 startupChecked 后（等快照就绪），
                // 且【必须在升级备份门放行之后】——老三键→provider 是"转换动手"，
                // 按 data-forward-conversion 承诺「先导出再动数据」，升级首开的迁移页
                // 不许抢在备份门之前弹（否则用户还没导出，migrateLegacy 就把数据搬了）。
                // 依赖 upgradeGateResolved（导出 / 接受风险两选项之一关门），不再依赖 providerMigrationChecked
                // 出现在它的条件里——否则与下方备份门互相等待成死锁。
                LaunchedEffect(startupChecked, upgradeGateResolved) {
                    if (!startupChecked || !upgradeGateResolved || providerMigrationChecked) return@LaunchedEffect
                    if (container.providerStore.needsMigration()) {
                        showProviderMigration = true
                    } else {
                        providerMigrationChecked = true
                    }
                }

                // ── 统一知情页（unified-ack-gates，人裁 2026-12-02「第一次启动时统一展示」）──
                // 插在升级备份门、老配置迁移之后、补记之前：启动链独占序不变，
                // 全部未确认的告知一屏看全。没有 pending 就直接放行（老用户零打扰——
                // acked 读各自 DataStore 键，确认过的不进 pending）。
                LaunchedEffect(startupChecked, upgradeGateResolved, providerMigrationChecked) {
                    if (!startupChecked || !upgradeGateResolved || !providerMigrationChecked || ackChecked) return@LaunchedEffect
                    if (container.ackRegistry.pendingGates().isEmpty()) {
                        ackChecked = true
                    } else {
                        showAckPage = true
                    }
                }

                // ── 覆盖升级备份门（data-forward-conversion-module）──
                // 覆盖升级＝版本升级后的首次开启：转换动手前复用导出界面要求导出备份，
                // 与导入路径「包即原件」取得同一个保证（转换前原件在手）。
                // 首装（first_launch）不问：没有旧数据就没有要保的原件。
                // 两选项（导出 / 接受风险）都盖章、都不再重问——数据一旦转换，
                // 再导出的是改后数据、已无原件意义，所以取消导出后不能反复询问。
                LaunchedEffect(startupChecked) {
                    if (!startupChecked) return@LaunchedEffect
                    currentVersionCode = AppInfo.readVersionCode(context)
                    if (wasFirstLaunch) {
                        sourceVersionCode = currentVersionCode
                        settingsManager.setLastSeenVersionCode(currentVersionCode)
                        upgradeGateResolved = true
                    } else if (settingsManager.getLastSeenVersionCode() < currentVersionCode) {
                        sourceVersionCode = settingsManager.getLastSeenVersionCode() // 闸盖章前捕获来源
                        showUpgradeBackupGate = true
                    } else {
                        sourceVersionCode = currentVersionCode
                        upgradeGateResolved = true
                    }
                }

                // ── 旧记忆→日记一次性迁移（记忆系统废止）──
                // 必须等升级备份闸放行（导出或接受风险）后才动数据；首装/已过闸也走这里。
                // 迁移成功清记忆库+写完成标记；导入旧备份包里的记忆会经同一迁移器转日记。
                LaunchedEffect(startupChecked, upgradeGateResolved) {
                    if (!startupChecked || !upgradeGateResolved) return@LaunchedEffect
                    container.runStartupConversion(sourceVersionCode)
                }

                // ── 迁移转换失败弹窗（data-forward-conversion-module）──
                // 旧数据转不过来时，读源登记在 DataConversionNotice（文件原样留着、库侧照
                // Refused 处置）；这里收了再弹——等备份门与更新窗收场，避免三窗叠一帧。
                var showConversionBlocked by remember { mutableStateOf(false) }
                var conversionBlockedWhat by remember { mutableStateOf("") }
                LaunchedEffect(startupChecked, upgradeGateResolved) {
                    if (!startupChecked || !upgradeGateResolved) return@LaunchedEffect
                    com.meapet.mobile.dataconv.DataConversionNotice.pending.collect { event ->
                        if (event != null) {
                            conversionBlockedWhat = event.what
                            showConversionBlocked = true
                        }
                    }
                }

                // ── 日切补记（diary④）：当天首次打开，把「上一次总结到现在」的日记补齐 ──
                // 等启动判定与更新弹窗收场再起，避免遮罩叠着遮罩。
                // 备份门（上面）未放行前不起——升级首开的转换动手在导出之后。
                // 跑批放 applicationScope：不随重组取消；Idle/Done/Failed 都静默——
                // 失败不记账，下次打开缺日区间还在，从断点接着补。
                // 首开确认后的爆量是例外（人裁 2026-11-21「必须强制告知并强制等待」）：
                // forceWait 挂上不可关的进度弹窗，写完才放行；日常单天补记保持静默。
                // 与日记页共用 activity 级同一 VM（同一 ViewModelStoreOwner）：
                // 补记收场后由这里刷列表、递一次性回执
                val diaryViewModel: DiaryViewModel = viewModel()
                // 聊天页 VM：与 ChatScreenContent 里的默认 `viewModel()` 是同一个 activity 级实例。
                // 这里要它只为开场白落史后递一次重读——ConversationManager.addMessage 不递增
                // snapshotRevision（那是整体替换专用的），不重读就要等下次 ON_RESUME 才看见这条。
                val chatViewModel: com.meapet.mobile.viewmodel.ChatViewModel = viewModel()
                // 记事本页 VM（notes-todo）：复用 container 的独立 note 库。
                val notesViewModel = remember {
                    com.meapet.mobile.viewmodel.NotesViewModel(container.noteStore, container.noteSemanticSearch)
                }
                var backfillWait by remember { mutableStateOf<DiaryBackfillWait?>(null) }
                var diaryWriteRunning by remember { mutableStateOf(false) }
                // talkNow 页内路由（I3「App 在前台 → 页内」）：消息已落历史，presenter 只递
                // 计数信号（container 反不到 Activity 级 VM），这里 collect 后递重读——开场白先例同款。
                LaunchedEffect(Unit) {
                    container.talkNowPresenter.inAppPresent.collect { revision ->
                        if (revision > 0L) chatViewModel.reloadHistory()
                    }
                }
                // 开场白面板（daily-opening-story）：null = 不弹。生成完成后才写（人裁 2026-12-03）。
                var openingStory by remember { mutableStateOf<String?>(null) }
                // M4 结局单向消费：实例经内核事件跑完 OpeningController 后投递，Activity 只更新 UI。
                // Channel.UNLIMITED 缓冲，收集器晚于 signal 注册也不丢结局；Key 只取 container 不随重组重订阅。
                LaunchedEffect(container) {
                    for (outcome in container.openingOutcomes) {
                        when (outcome) {
                            is com.meapet.mobile.opening.OpeningOutcome.Generated -> {
                                openingStory = outcome.text
                                // 这条已经进历史，但 addMessage 不递增 snapshotRevision（那是导入/
                                // 整体替换专用的信号），聊天页不会自己重读——递一次合并重读，
                                // 面板关掉后这条就在对话里（人裁 2026-12-02：后续对话可见可引用）。
                                chatViewModel.reloadHistory()
                            }
                            is com.meapet.mobile.opening.OpeningOutcome.Fallback -> {
                                // 兜底文案由 ResponseSelector 按日期/节日选出（dynamic-opening-fallback）；
                                // 不进对话历史（人裁「仅成功场景算通过」）。
                                openingStory = outcome.text
                            }
                            // NeedsAck（防御路径）：闸（enabled && notified）未开 → 交回统一知情页。
                            // 新口径下正常走不到：统一页本就阻塞启动（ackChecked 挡住）。
                            com.meapet.mobile.opening.OpeningOutcome.NeedsAck -> showAckPage = true
                        }
                    }
                }
                // 主界面语音（tts_main_enabled）：开场白在主界面、算聊天，朗读按此开关（人裁 2026-12-03 纠正口径）
                val ttsMainEnabled by container.settingsManager.ttsMainEnabledFlow.collectAsState(initial = false)
                suspend fun runDiaryBackfillOnce(forceWait: Boolean = false): DiaryBackfillOutcome {
                    val outcome = container.diaryBackfill.run(
                        onProgress = { done, total, writingDay ->
                            if (forceWait) backfillWait = DiaryBackfillWait(done, total, writingDay)
                        },
                    )
                    if (forceWait) backfillWait = null
                    // NeedsAck（防御路径）：生成闸（enabled && notified）未开 → 交回统一知情页。
                    // 新口径下正常走不到这里：「已启用但没告知过」时统一页本就阻塞启动（ackChecked 挡住）；
                    // 留这一支是闸语义兜底——谁绕过装配撞上生成器的闸，页就把告知补上。
                    if (outcome is DiaryBackfillOutcome.NeedsAck && forceWait) {
                        showAckPage = true
                    }
                    return outcome
                }
                LaunchedEffect(
                    startupChecked, ackChecked, showAckPage, upgradeGateResolved,
                    diaryWriteRunning,
                ) {
                    if (!startupChecked || !ackChecked || showAckPage || !upgradeGateResolved) return@LaunchedEffect
                    // 统一页里刚选「开启」日记的路径已经带着强等待开跑（onGateDecision），在飞旗挡住双跑
                    if (diaryWriteRunning) return@LaunchedEffect
                    container.applicationScope.launch {
                        // 日记先 settle 才轮到开场白：人裁 2026-12-02「日记先生成落库，开场白后生成并把
                        // 刚落库的日记作为『昨天的回归』」。日记关着不跑补记（运行时闸本就不发请求，
                        // 白算一遍缺日区间没有意义）；跑了也不看结局——失败隔离，开场白不依赖日记成功。
                        if (settingsManager.isDiaryGenerationEnabled()) runDiaryBackfillOnce()
                        // M4：开场白触发已收编为 DailyOpeningInstance（内核 AppLaunch 事件派发），
                        // Activity 不再直调 openingController.runIfNeeded()。这里只 signal 启动期
                        // 前置门（日记已 settle + 统一页/升级页门控全过），结局由下方收集器单向消费。
                        container.signalOpeningReady()
                    }
                }

                MeaPetTheme(themeMode = themeMode, dynamicColor = enableDynamicColor, colorPreset = colorPreset) {
                    // 启动期独占全屏页：返回键不放行（必经，不可跳过到主界面）
                    androidx.activity.compose.BackHandler(
                        enabled = showProviderMigration || showAckPage || showUpgradeBackupGate ||
                            showConversionBlocked
                    ) { /* 吞掉，等待用户在页内做出明确选择 */ }
                    // 启动期独占页期间闸掉 Live2D 触摸旁路（人 2026-12-02 报「升级前导出页
                    // 点到触摸区会播放音频」）：这条观察器挂在根布局上、早于子 View 分发就
                    // 吃到每个事件，Compose 吞不住它——不闸的话在独占页空白处点一下，按坐标
                    // 落进立绘触摸区就放出分区语音/单击取诗（同 GameScreen 那一招）。
                    // 用独占页专属字段（非 ChatScreen 的 fullScreenLayerOwnsTouch）：独占页会把
                    // ChatScreen 移出组合，两条 save-restore 链共用同一字段会互相抹回旧值。
                    // 只作用于主窗口这条链路，悬浮窗触摸不走这三个方法。
                    DisposableEffect(
                        showProviderMigration, showAckPage, showUpgradeBackupGate, showConversionBlocked
                    ) {
                        val delegate = Live2dDelegate.getInstance()
                        delegate.startupExclusivePageOwnsTouch =
                            showProviderMigration || showAckPage || showUpgradeBackupGate || showConversionBlocked
                        onDispose { delegate.startupExclusivePageOwnsTouch = false }
                    }
                    if (showProviderMigration) {
                        com.meapet.mobile.ui.screen.settings.ProviderMigrationDialog(
                            onConfirm = { id ->
                                scope.launch {
                                    container.providerStore.migrateLegacy(id)
                                    // 迁移只搬数据、不写"当前选择"镜像——当前选择的唯一写入时机是 /model
                                    showProviderMigration = false
                                    providerMigrationChecked = true
                                }
                            },
                        )
                    }
                    if (showAckPage) {
                        // 统一知情页：每条闸「不开启/开启」选一，全部处理完才放行后续启动链
                        // 选「开启」日记闸后立刻重跑补记（同一协程串行写再读，
                        // 用户不该再等一次「下次打开」才见到第一篇日记）；选「不开启」不跑——
                        // 功能布尔关着，运行时闸（diaryGenerator）本就不发请求。
                        UnifiedAckPage(
                            registry = container.ackRegistry,
                            onGateDecision = { gate ->
                                if (gate.id == com.meapet.mobile.ack.AckGate.DIARY && gate.enabled()) {
                                    diaryWriteRunning = true
                                    container.applicationScope.launch {
                                        runDiaryBackfillOnce(forceWait = true)
                                        diaryWriteRunning = false
                                        diaryViewModel.refresh()
                                    }
                                }
                            },
                            onResolved = {
                                showAckPage = false
                                ackChecked = true
                            },
                        )
                    }
                    // Shizuku 授权后激活卡（权限补全，人裁 2026-12-31）：授权监听检测到
                    // 缺失权限时置 shizukuGrantOffer，卡片在此渲染。「暂不」= 什么都不动。
                    shizukuGrantOffer.value?.let { missing ->
                        AlertDialog(
                            onDismissRequest = { shizukuGrantOffer.value = null },
                            title = { Text(stringResource(R.string.shizuku_grant_offer_title)) },
                            text = { Text(stringResource(R.string.shizuku_grant_offer_body)) },
                            confirmButton = {
                                TextButton(onClick = { activateMissingPermissions(missing) }) {
                                    Text(stringResource(R.string.shizuku_grant_offer_confirm))
                                }
                            },
                            dismissButton = {
                                TextButton(onClick = { shizukuGrantOffer.value = null }) {
                                    Text(stringResource(R.string.shizuku_grant_offer_cancel))
                                }
                            },
                        )
                    }
                    if (showUpgradeBackupGate) {
                        UpgradeBackupDialog(
                            viewModel = backupViewModel,
                            onExported = {
                                scope.launch { settingsManager.setLastSeenVersionCode(currentVersionCode) }
                                showUpgradeBackupGate = false
                                upgradeGateResolved = true
                            },
                            onSkipWithRisk = {
                                // 「不导出并接受风险」是确定性选择：盖章不再重问，转换照常进行
                                scope.launch { settingsManager.setLastSeenVersionCode(currentVersionCode) }
                                showUpgradeBackupGate = false
                                upgradeGateResolved = true
                            },
                        )
                    }
                    if (showConversionBlocked) {
                        // init-fullscreen 第二批：去掉 Dialog 容器（悬浮窗造的假全屏），
                        // 直接作为独占全屏页渲染；主界面由下方条件 suppression 不渲染，返回键已吞。
                        InitPageScaffold(
                            title = stringResource(R.string.migration_convert_blocked_title),
                            body = {
                                Text(
                                    stringResource(R.string.migration_convert_blocked_body, conversionBlockedWhat),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            },
                            actions = {
                                androidx.compose.foundation.layout.Row(modifier = Modifier.fillMaxWidth()) {
                                    Spacer(Modifier.weight(1f))
                                    TextButton(onClick = {
                                        com.meapet.mobile.dataconv.DataConversionNotice.consume()
                                        showConversionBlocked = false
                                    }) {
                                        Text(stringResource(R.string.backup_convert_failed_ok))
                                    }
                                }
                            },
                            mandatory = true,
                        )
                    }
                    // 强制等待（人裁 2026-11-21）：补写完成前不可关——返回键与点外部都不放行。
                    // 正文两段：状态行随进度变（「在等API」就算一个状态，人裁 2026-11-21），
                    // 安全说明固定不动、不随状态闪。
                    backfillWait?.let { w ->
                        AlertDialog(
                            onDismissRequest = {},
                            confirmButton = {},
                            dismissButton = {},
                            title = { Text(stringResource(R.string.knowledge_backfill_wait_title)) },
                            text = {
                                Column {
                                    val writingDay = w.writingDay
                                    Text(
                                        if (writingDay != null) {
                                            stringResource(
                                                R.string.knowledge_backfill_wait_status_api,
                                                writingDay.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)),
                                                w.done, w.total,
                                            )
                                        } else {
                                            stringResource(R.string.knowledge_backfill_wait_status, w.done, w.total)
                                        }
                                    )
                                    Spacer(Modifier.height(6.dp))
                                    Text(
                                        stringResource(R.string.knowledge_backfill_wait_note),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            },
                        )
                    }
                    // 独占全屏页未走完时，不渲染主界面——真正独占屏，不是叠 Dialog。
                    // 统一知情页（unified-ack-gates）接管了旧的首启更新窗与日记首用告知。
                    if (!showProviderMigration && !showAckPage && !showUpgradeBackupGate &&
                        !showConversionBlocked
                    ) {
                    ChatScreenContent(
                        notesViewModel = notesViewModel,
                        onToggleOverlay = { toggleOverlay() },
                        onDiaryWriteNow = {
                            // 「现在写日记」（人裁 2026-11-22）：纯复用同一条补记路，
                            // 确认闸与强等待弹窗全套照走；在飞旗防双击双跑（双跑=同日双花 API）
                            if (!diaryWriteRunning) {
                                diaryWriteRunning = true
                                container.applicationScope.launch {
                                    val outcome = runDiaryBackfillOnce(forceWait = true)
                                    diaryWriteRunning = false
                                    diaryViewModel.onWriteNowFinished(outcome)
                                }
                            }
                        },
                        pendingTalk = pendingTalk,
                        onPendingTalkConsumed = { pendingTalk.value = null },
                        pendingShortcutSettings = pendingShortcutSettings,
                        onPendingShortcutSettingsConsumed = { pendingShortcutSettings.value = false },
                        pendingAsrSend = pendingAsrSend,
                        onPendingAsrSendConsumed = { pendingAsrSend.value = null },
                        asrState = mainAsrState,
                        onVoiceStart = { mainVoiceStart() },
                        onVoiceStop = { mainVoiceStop() },
                    )
                    }
                    // 开场白面板（daily-opening-story）：压在照常可用的主界面上，不是独占页。
                    // 挂在 ChatScreenContent 之后 = 后组合 = 覆盖在它上面；启动期独占页在屏时
                    // 触发链根本不会发起（ackChecked / showAckPage 都挡住了）。
                    openingStory?.let { story ->
                        OpeningStoryOverlay(
                            text = story,
                            onClose = { openingStory = null },
                            readAloud = ttsMainEnabled,
                            ttsManager = container.ttsManager,
                        )
                    }
                }
            }
        }

        // 根布局 + 触摸透传
        val root = object : FrameLayout(this) {
            /**
             * 兜底认领没人要的手势。
             *
             * 父 ViewGroup 只在「本次 DOWN 有子 View 认领」时才把后续的 MOVE/UP 继续发进子树；
             * 一个都没认领时，它后续只调自己的 onTouchEvent，整棵子树被跳过。
             * 而下面这个旁路观察器要的是**完整一次手势**——UP 到不了它，
             * `onTouchEnd` 就永远不执行，症状是「点桌宠毫无反应」（装机实证：
             * 点在立绘区、纯净档整屏都没有认领者时必现；点在气泡/输入框上则正常，
             * 因为 Compose 认领了 DOWN）。
             * 悬浮窗那条链路没这个毛病，因为它的 GLSurfaceView 自己 `return true`。
             */
            override fun onTouchEvent(event: MotionEvent): Boolean = true

            override fun dispatchTouchEvent(event: MotionEvent?): Boolean {
                try {
                    if (event != null && ::glSurfaceView.isInitialized) {
                        // MotionEvent 会被系统回收复用，先在主线程拷贝出基本类型，
                        // 再交给 GL 线程延迟读取
                        val action = event.actionMasked
                        val x = event.x
                        val y = event.y
                        glSurfaceView.queueEvent {
                            try {
                                when (action) {
                                    MotionEvent.ACTION_DOWN -> Live2dDelegate.getInstance().onTouchBegan(x, y)
                                    MotionEvent.ACTION_UP -> Live2dDelegate.getInstance().onTouchEnd(x, y)
                                    MotionEvent.ACTION_MOVE -> Live2dDelegate.getInstance().onTouchMoved(x, y)
                                }
                            } catch (_: Exception) {}
                        }
                    }
                } catch (_: Exception) {}
                return super.dispatchTouchEvent(event)
            }
        }.apply {
            addView(glSurfaceView, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            addView(composeView, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            // 调试覆盖层与 glSurfaceView 用同一套 LayoutParams，才能保证坐标一致；
            // 它不可点击，所以不会吞掉自己要观测的那次触摸。
            addView(tapZoneOverlay, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        }

        setContentView(root)

        // 开发者选项与调位「长按激活」并集决定 T 字覆盖层显隐：
        // armed（长按成功的信号）优先，关了之后才交给开发者选项的设定值
        var developerTapZones = false
        fun syncTapZoneOverlay() {
            val on = PetPlacement.adjustArmed || developerTapZones
            tapZoneOverlay.visibility = if (on) android.view.View.VISIBLE else android.view.View.GONE
            tapZoneOverlay.invalidate()
        }

        lifecycleScope.launch {
            container.settingsManager.showTapZonesFlow.collect { on ->
                developerTapZones = on
                syncTapZoneOverlay()
            }
        }
        lifecycleScope.launch {
            // armed 只在主线程由 ViewModel 翻转，CollectLatest 足够及时——
            // 长按成功的那一帧 T 就要浮出，不能等下一次 invalidate
            PetPlacement.tick.collect { syncTapZoneOverlay() }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        readTalkIntent(intent)
        // 热启动（回到已存在的 Activity）也是 AppLaunch：更新近因边界并派发（self-initiative M2）。
        container.noteAppLaunchForInitiative()
    }

    /** 系统文本气泡入口：取一次待注入文字（onCreate 冷启与 onNewIntent 两路都走这里）。 */
    private fun readTalkIntent(intent: Intent?) {
        when (intent?.action) {
            TalkToMeaActivity.ACTION_TALK_TO_MEA -> {
                val text = intent.getStringExtra(TalkToMeaActivity.EXTRA_TALK_TEXT)
                if (!text.isNullOrBlank()) pendingTalk.value = text
            }
            // 应用快捷方式（app-shortcuts-floating-window-settings）：两条都进 MainActivity 按 action 分流。
            ACTION_SHORTCUT_OVERLAY -> {
                // 走完整权限链（悬浮窗 → 通知/录音 → startOverlayAndGoBack），不裸起 service。
                // onCreate 冷启时 glSurfaceView 可能未初始化——startOverlayAndGoBack 内有 isInitialized 守卫。
                toggleOverlay()
            }
            ACTION_SHORTCUT_SETTINGS -> {
                pendingShortcutSettings.value = true
            }
        }
    }

    override fun onStart() {
        super.onStart()
        try {
            Live2dDelegate.getInstance().onStart(this)
            // 悬浮窗保持常驻（用户 2026-12-19 裁）：从悬浮窗回到软件、再退出软件，
            // 悬浮窗不消失。只有三种情况会关：
            // 1. 悬浮窗菜单「关闭悬浮窗」；2. 设置里「悬浮窗」开关关掉；3. 进程被杀。
            // （原来这里有个「从桌面返回时自动关悬浮窗」——它导致「开悬浮窗→进软件→退软件」
            // 时悬浮窗被杀，本次删掉。）
            // Activity 重新回到前台：清零「销毁 Activity 时托付 Service 收尾共享单例」的标记，
            // 否则之后关悬浮窗时 Service onDestroy 会把本 Activity 正在用的 PetRenderBackend 单例释放掉。
            Live2dRenderState.setPendingSharedDispose(false)
        } catch (e: Exception) {
            Log.e(TAG, "onStart error: ${e.message}")
        }
    }

    override fun onResume() {
        super.onResume()
        hideSystemBars()
        // 悬浮窗保持常驻后，Service 存活时主界面也要恢复渲染（用户 2026-12-19 裁）。
        // 两条 GL 线程并发调共享 PetRenderBackend 是安全的：JNI 侧 `INSTANCE: Mutex`
        // 串行化；各自的 PetTexturePresenter（纹理/shader）本就按 GL 上下文独立。
        // 旧逻辑「等 Service 停止再 resume GL」已删（那是悬浮窗一进软件就被杀时的产物）。
        try {
            glSurfaceView.onResume()
        } catch (e: Exception) {
            Log.e(TAG, "onResume error: ${e.message}")
        }
    }

    override fun onPause() {
        super.onPause()
        try {
            glSurfaceView.onPause()
        } catch (e: Exception) {
            Log.e(TAG, "onPause error: ${e.message}")
        }
    }

    override fun onStop() {
        super.onStop()
        try {
            Live2dDelegate.getInstance().onStop()
        } catch (e: Exception) {
            Log.e(TAG, "onStop error: ${e.message}")
        }
        // 会话历史补写一次：persistAsync 是合并写队列，进程被系统回收时可能来不及落盘。
        // 放到应用级 IO 作用域执行，主线程不阻塞；store 的 writer 永远写「最近记录的快照」，
        // 因此这次补写与排队的合并写之间不会互相覆盖（见 ConversationStore 类注释）。
        container.applicationScope.launch(Dispatchers.IO) {
            try {
                container.conversationManager.flush()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "conversation flush on stop failed: ${e.message}")
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        runCatching { Shizuku.removeRequestPermissionResultListener(shizukuPermResultListener) }
        try {
            if (Live2dRenderState.isRunning.value) {
                // 悬浮窗 Service 的 GL 线程还在使用共享的 PetRenderBackend
                // （Ayagami 进程级 JNI 单例），此处不能释放，置位标记交给 Service onDestroy 收尾。
                // 但必须清除单例对本 Activity 的强引用，否则悬浮窗存活期间
                // 已销毁的 Activity 及其视图树会被长期持有（内存泄漏）。
                Live2dRenderState.setPendingSharedDispose(true)
                Live2dDelegate.getInstance().onActivityDestroyed(this)
            } else {
                Live2dDelegate.getInstance().onDestroy()
            }
        } catch (e: Exception) {
            Log.e(TAG, "onDestroy error: ${e.message}")
        }
    }

    @Deprecated("Use registerForActivityResult")
    @Suppress("DEPRECATION")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == OVERLAY_PERMISSION_REQUEST) {
            // minSdk 26 > API 23，SDK_INT < M 恒 false，直接判断悬浮窗权限
            if (Settings.canDrawOverlays(this)) {
                requestNotificationPermissionThenStartOverlay()
            } else {
                Log.w(TAG, "Overlay permission not granted")
            }
        }
    }

    @Suppress("DEPRECATION")
    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == RECORD_AUDIO_PERMISSION_REQUEST) {
            // 录音权限被拒不阻塞悬浮窗本身：只是「按住说话」不可用（模型/权限未就绪不显示按钮）
            requestNotificationPermissionThenStartOverlay()
        } else if (requestCode == NOTIFICATION_PERMISSION_REQUEST) {
            // 通知权限被拒不阻塞悬浮窗：前台服务仍可运行，只是不显示常驻通知
            startOverlayAndGoBack()
        } else if (requestCode == MAIN_ASR_RECORD_AUDIO_REQUEST) {
            // 主界面语音：授权成功且仍按住才开始，拒绝给明确提示（不误启悬浮窗）
            if (grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED && mainVoiceHeld) {
                mainAsrController.start()
            } else if (grantResults.firstOrNull() != PackageManager.PERMISSION_GRANTED) {
                android.widget.Toast.makeText(
                    this, R.string.asr_need_record_permission, android.widget.Toast.LENGTH_SHORT,
                ).show()
                mainVoiceHeld = false
            }
        }
    }

    /** 主界面「按住说话」开始：模型就绪 + 功能开关 + 权限，授权在途时松手不误启动（对齐悬浮窗竞态防护）。 */
    private fun mainVoiceStart() {
        mainVoiceHeld = true
        val c = container
        if (!c.asrModelManager.isModelReady()) {
            android.widget.Toast.makeText(this, R.string.asr_need_import, android.widget.Toast.LENGTH_SHORT).show()
            mainVoiceHeld = false
            return
        }
        if (!c.settingsManager.isAsrMainEnabled()) {
            // 语音键照在、按了不录音：给一句为什么，否则看起来像坏了
            android.widget.Toast.makeText(this, R.string.asr_switch_off, android.widget.Toast.LENGTH_SHORT).show()
            mainVoiceHeld = false
            return
        }
        if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            mainAsrController.start()
        } else {
            requestPermissions(
                arrayOf(android.Manifest.permission.RECORD_AUDIO), MAIN_ASR_RECORD_AUDIO_REQUEST,
            )
        }
    }

    /** 主界面「按住说话」松开：停识别（不 cancel job——会丢识别文本，见 AsrController.stop 注释）。 */
    private fun mainVoiceStop() {
        mainVoiceHeld = false
        if (mainAsrController.active) mainAsrController.stop()
    }

    // ── 悬浮窗 ──────────────────────────────────────

    /**
     * Shizuku 按需授权桥接：缺 + 要用 + 有 Shizuku → 补。
     *
     * 无论 ensure 结果如何（已授权/Shizuku 不可用/补失败）都重放 [original]——原检查点自己会
     * 再判一次权限：补成功则放行，补失败则照旧走 requestPermissions / 跳设置。这就是回退机制。
     *
     * 两条铁律（踩过坑）：
     * - ensure 必须在 IO 线程跑：[ShizukuAutoGrant.ensure] 同步做 Shizuku binder 调用，占主线程会卡死 UI；
     * - 在途时**不吞点击**：直接同步重放原检查点（原流程有弹窗兜底），绝不因补权限在途而让点击失效。
     *   [jobRef] 是各检查点自己的 job 字段（悬浮窗/运行时各自独立，互不干扰）。
     */
    private fun ensureThen(
        permission: ManagedPermission,
        jobRef: kotlin.reflect.KMutableProperty0<Job?>,
        original: () -> Unit,
    ) {
        if (jobRef.get()?.isActive == true) {
            original()   // 不吞点击：原检查点自行判权限、弹窗兜底
            return
        }
        jobRef.set(lifecycleScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    ShizukuAutoGrant.ensure(this@MainActivity, permission)
                }
            } catch (e: CancellationException) {
                throw e   // Activity 销毁取消，不重放
            } catch (e: Exception) {
                Log.w(TAG, "ensureThen $permission 异常", e)
            } finally {
                jobRef.set(null)   // 无论如何释放，绝不留下 permanent-active job 吞后续点击
            }
            withContext(Dispatchers.Main) {
                if (isActive) original()
            }
        })
    }

    /**
     * Shizuku 授权完成（GRANTED）→ 检测缺失权限 → 弹激活卡（人裁 2026-12-31：
     * 不静默补权限，先问再激活）。什么都不缺、或卡片已在显示时，什么都不做。
     */
    private fun checkShizukuGrantOffer() {
        if (shizukuGrantOffer.value != null) return
        if (ShizukuAuth.state(this) != ShizukuAuth.State.GRANTED) return
        val missing = ManagedPermission.entries.filter { !ShizukuAutoGrant.isGranted(this, it) }
        if (missing.isEmpty()) return
        shizukuGrantOffer.value = missing
    }

    /** 一键激活：缺失权限逐个经 Shizuku 补（IO），Toast 报结果。 */
    private fun activateMissingPermissions(missing: List<ManagedPermission>) {
        shizukuGrantOffer.value = null
        lifecycleScope.launch {
            val results = withContext(Dispatchers.IO) {
                missing.map { it to ShizukuAutoGrant.ensure(this@MainActivity, it) }
            }
            val ok = results.count {
                it.second == ShizukuAutoGrant.Result.GRANTED ||
                    it.second == ShizukuAutoGrant.Result.ALREADY_GRANTED
            }
            Toast.makeText(
                this@MainActivity,
                getString(R.string.shizuku_grant_offer_result_fmt, ok, results.size - ok),
                Toast.LENGTH_SHORT,
            ).show()
        }
    }

    private fun toggleOverlay() {
        if (Live2dRenderState.overlayActive.value) {
            Live2dRenderState.setOverlayActive(false)
            FloatingLive2dService.stop(this)
            // M 迁移（12-26）：窗停 → 撤回窗在场需求（最后一个需求撤回时链与机器一并下线）
            container.petKeepAlive.release(PetKeepAlive.WINDOW_CONSUMER)
            // 主动关窗 = 真退出（I7 人裁 2026-12-28）：旗标落假，下次 BOOT 按复活档不该复活。
            container.markOverlayLastPresent(false)
        } else {
            ensureThen(ManagedPermission.SYSTEM_ALERT_WINDOW, ::overlayEnsureJob) { proceedOverlayToggle() }
        }
    }

    /** 悬浮窗权限检查点：缺则跳系统设置；已授权则继续录音/通知权限。 */
    private fun proceedOverlayToggle() {
        // minSdk 26 > API 23，SDK_INT >= M 恒 true，直接判断悬浮窗权限
        if (!Settings.canDrawOverlays(this)) {
            startActivityForResult(
                Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")),
                OVERLAY_PERMISSION_REQUEST
            )
            return
        }
        requestNotificationPermissionThenStartOverlay()
    }

    /**
     * 运行时权限入口：先经 Shizuku 按需补录音 + 通知，再重放原检查点。
     * 两个权限串行 ensure（一次只补一个权限，避免批量 shell 叠加耗时），结果无关一律重放。
     */
    private fun requestNotificationPermissionThenStartOverlay() {
        if (runtimeEnsureJob?.isActive == true) {
            proceedRuntimePermissions()   // 不吞点击
            return
        }
        runtimeEnsureJob = lifecycleScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    ShizukuAutoGrant.ensure(this@MainActivity, ManagedPermission.RECORD_AUDIO)
                    ShizukuAutoGrant.ensure(this@MainActivity, ManagedPermission.POST_NOTIFICATIONS)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "运行时权限 ensure 异常", e)
            } finally {
                runtimeEnsureJob = null
            }
            withContext(Dispatchers.Main) {
                if (isActive) proceedRuntimePermissions()
            }
        }
    }

    /** 原运行时权限检查点：缺则弹系统权限框，已授权则启动悬浮窗服务。 */
    private fun proceedRuntimePermissions() {
        // fa-asr：录音权限必须先于悬浮窗服务授予——service 无法弹权限对话框，
        // 只能由 Activity 在启动悬浮窗前申请。与通知权限分开请求（不同请求码）。
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), RECORD_AUDIO_PERMISSION_REQUEST)
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(
                arrayOf(Manifest.permission.POST_NOTIFICATIONS),
                NOTIFICATION_PERMISSION_REQUEST
            )
            return
        }
        startOverlayAndGoBack()
    }

    private fun startOverlayAndGoBack() {
        // 先让本 Activity 的 GL 线程静止：GLSurfaceView.onPause 会阻塞到
        // GL 线程完成当前帧并暂停。之后 Service 的 GL 线程在 onSurfaceCreated
        // 里新建自己的 PetTexturePresenter（每上下文独立的纹理/shader），
        // 不会与这条仍在跑的 GL 线程并发。Activity 侧要到 onResume 才会恢复渲染，
        // 而 moveTaskToBack 之后不会发生 onResume。
        if (::glSurfaceView.isInitialized) {
            try { glSurfaceView.onPause() } catch (_: Exception) {}
        }
        Live2dRenderState.setOverlayActive(true)
        // M 迁移（12-26）：先 acquire 窗在场需求（起保活机器、抬进程），再起窗宿主（纯渲染）
        container.petKeepAlive.acquire(
            PetKeepAlive.WINDOW_CONSUMER, KeepAliveKind.WithWindow, RestartPolicy.NotSticky,
        )
        FloatingLive2dService.start(this)
        moveTaskToBack(true)
    }

    private fun hideSystemBars() {
        insetsController?.hide(
            WindowInsetsCompat.Type.navigationBars() or WindowInsetsCompat.Type.statusBars()
        )
    }
}
