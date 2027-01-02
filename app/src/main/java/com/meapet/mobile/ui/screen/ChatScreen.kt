/*
 * Copyright (c) 2026 llz121517
 * Copyright (c) 2026 FlexiAtom
 * Copyright (c) 2026 furina315
 * Copyright (c) 2026 MuXue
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

package com.meapet.mobile.ui.screen

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import com.meapet.mobile.R
import com.meapet.mobile.app.MeaPetApplication
import com.meapet.mobile.viewmodel.ChatEvent
import com.meapet.mobile.chat.ChatUiState
import com.meapet.mobile.ui.screen.settings.SettingsPage
import androidx.compose.ui.layout.onGloballyPositioned
import com.meapet.mobile.ui.theme.GoogleDotsLoading
import com.meapet.mobile.ui.theme.MD3Motion
import com.meapet.mobile.ui.theme.bounceClick
import com.meapet.mobile.settings.SettingsKeys
import com.meapet.mobile.ui.component.AppSnackbarHost
import com.meapet.mobile.ui.component.ChatBubble
import com.meapet.mobile.ui.component.ChatInputBar
import com.meapet.mobile.ui.component.ErrorBubble
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import com.meapet.mobile.ui.component.OverlayMenu
import com.meapet.mobile.ui.component.PetAdjustLayer
import com.meapet.mobile.ui.component.SlashPreviewPopup
import com.meapet.mobile.ui.component.UndoSnackbarEffect
import com.meapet.mobile.ui.screen.settings.SettingsScreen
import com.meapet.mobile.ui.screen.diary.DiaryPage
import com.meapet.mobile.viewmodel.ChatViewModel
import com.meapet.mobile.viewmodel.SettingsViewModel
import androidx.compose.runtime.mutableStateListOf
import com.meapet.mobile.chat.ChatMessage
import com.meapet.mobile.ui.component.MessageRow
import com.meapet.mobile.ui.component.BatchRecallBar
import com.meapet.mobile.ui.component.EditMessageDialog
import com.meapet.mobile.ui.component.filePickerHost
import com.meapet.mobile.ui.component.MorphingFlowerLoader

/** 内部页面导航。 */
private enum class Page { CHAT, SETTINGS, DIARY, DIARY_SEARCH, NOTES, AFFECTION, MUSIC }

/**
 * 聊天界面入口。
 *
 * 内部管理 CHAT / SETTINGS 页面切换，带滑动过渡动画。设置页内部的二级子页
 * （含隐私政策全文）由 SettingsScreen 自己持有。
 */
@Composable
fun ChatScreenContent(
    onToggleOverlay: () -> Unit = {},
    /** 日记页「现在写日记」（人裁 2026-11-22）：纯复用主界面的补记路（确认闸+强等待照走）。 */
    onDiaryWriteNow: () -> Unit = {},
    chatViewModel: ChatViewModel = viewModel(),
    /**
     * 与设置页共用 activity-scoped 的同一个实例（同一个 ViewModelStoreOwner）。
     *
     * 调位态必须由主界面发起、又要把值写进形象那套设置，两边拿同一个 VM 比再造一个
     * 全局状态对象干净：跨 Activity 生命周期的全局件这里不需要。
     */
    settingsViewModel: SettingsViewModel = viewModel(),
    /** 记事本页 VM（notes-todo）；null=不提供入口。 */
    notesViewModel: com.meapet.mobile.viewmodel.NotesViewModel? = null,
    /** 系统文本气泡入口带来的待注入文字（一次一格，消费后回调清空）。 */
    pendingTalk: kotlinx.coroutines.flow.Flow<String?> = kotlinx.coroutines.flow.emptyFlow(),
    onPendingTalkConsumed: () -> Unit = {},
    /** 应用快捷方式「设置」条目的一次性跳转信号（消费后回调清空）。 */
    pendingShortcutSettings: kotlinx.coroutines.flow.Flow<Boolean> = kotlinx.coroutines.flow.emptyFlow(),
    onPendingShortcutSettingsConsumed: () -> Unit = {},
    /** 主界面 ASR「关掉仅填写」时的待发送文字（直接发送，不进输入框）。 */
    pendingAsrSend: kotlinx.coroutines.flow.Flow<String?> = kotlinx.coroutines.flow.emptyFlow(),
    onPendingAsrSendConsumed: () -> Unit = {},
    /** 主界面语音阶段（驱动输入框占位文案：采音期「正在录音」、松手后「识别中」）。 */
    asrState: kotlinx.coroutines.flow.StateFlow<com.meapet.mobile.asr.AsrController.State>? = null,
    /** 主界面「按住说话」开始/结束（MainActivity 持有 AsrController + 权限）。 */
    onVoiceStart: () -> Unit = {},
    onVoiceStop: () -> Unit = {},
) {
    // rememberSaveable：语言切换（<33 的 recreate）等配置重建后回到原页，不再被踢回主界面
    var currentPage by rememberSaveable { mutableStateOf(Page.CHAT) }

    // 日记页与搜索页共享同一 activity 级 VM（搜索结果 open(id) 后切回详情能直接命中 selected）
    val diaryViewModel: com.meapet.mobile.viewmodel.DiaryViewModel = viewModel()
    // 音乐页 VM（music-player）：档位/搜索/映射这些页面态只有本页消费，activity 级一份即可
    val musicViewModel: com.meapet.mobile.viewmodel.MusicViewModel = viewModel()

    // 后台切前台时固定刷新一次聊天历史：悬浮窗期间对话发生在共享的会话里，
    // 主界面内存状态不会自动同步。ON_RESUME 每次前台都会触发（首次启动时
    // observer 已在 RESUMED 之后注册，由 ViewModel 初始化加载兜底）。
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                chatViewModel.reloadHistory()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    // 在设置页/日记页时拦截系统返回键 → 回到聊天页。
    // 搜索的父页是日记：系统返回与顶栏返回一致回日记列表（source-audit-fixes）。
    // 输入法会先处理用于收键盘的返回；到达这里后才退页面。
    // 设置页内部的子页返回由 SettingsScreen 自己的 BackHandler 处理（内层优先）。
    BackHandler(enabled = currentPage != Page.CHAT) {
        currentPage = if (currentPage == Page.DIARY_SEARCH) Page.DIARY else Page.CHAT
    }

    // 切换页面时同步触摸分区开关（设置页内禁止穿透）——经 ViewModel 访问领域单例
    LaunchedEffect(currentPage) {
        chatViewModel.updateZoneTouchEnabled(currentPage == Page.CHAT)
        // 记事/日记页 VM 都是 activity 级实例，只在 init 和自身写操作后重读；
        // 数据管理页清除、备份导入等外部改动直接落库，它们不知情。进页即重读，
        // 否则清完回页面还看见旧条目，像没清一样（真机实测 2026-12-04）。
        if (currentPage == Page.NOTES) notesViewModel?.reload()
        if (currentPage == Page.DIARY || currentPage == Page.DIARY_SEARCH) diaryViewModel.refresh()
        // 曲库是「目录扫描 ∩ 元数据」，备份导入等外部改动它不知情——进页即重读（同上一条的日记口径）
        if (currentPage == Page.MUSIC) musicViewModel.refresh()
    }

    val chatState = chatViewModel.state.collectAsState().value

    // 系统文本气泡「和 MeaPet 说说」：文字进输入框但不发送；已有草稿则写剪贴板，两头都保住。
    val talkContext = LocalContext.current
    LaunchedEffect(Unit) {
        pendingTalk.collect { text ->
            if (text.isNullOrBlank()) return@collect
            if (chatViewModel.state.value.inputText.isNotBlank()) {
                val clip = android.content.ClipData.newPlainText("MeaPet talk", text)
                val cm = talkContext.getSystemService(android.content.Context.CLIPBOARD_SERVICE)
                    as android.content.ClipboardManager
                cm.setPrimaryClip(clip)
                android.widget.Toast.makeText(
                    talkContext, R.string.talk_to_mea_draft_kept, android.widget.Toast.LENGTH_SHORT
                ).show()
            } else {
                chatViewModel.onEvent(ChatEvent.UpdateInput(text))
            }
            chatViewModel.onEvent(ChatEvent.OpenChatTier2)
            onPendingTalkConsumed()
        }
    }

    // 主界面 ASR「关掉仅填写」：识别结果直接发送（不进输入框）
    LaunchedEffect(Unit) {
        pendingAsrSend.collect { text ->
            if (text.isNullOrBlank()) return@collect
            chatViewModel.onEvent(ChatEvent.SendMessage(text))
            onPendingAsrSendConsumed()
        }
    }

    // 系统气泡在非聊天页触发时直接跳回聊天页（chatOpenRequest 计数器，同 /diary 口径）。
    LaunchedEffect(chatState.chatOpenRequest) {
        if (chatState.chatOpenRequest > 0) currentPage = Page.CHAT
    }

    // /diary 命令：计数器自增 → 切到日记页（与菜单「日记」同开一页，不用 boolean：连敲两次也各切一次）
    LaunchedEffect(chatState.diaryOpenRequest) {
        if (chatState.diaryOpenRequest > 0) currentPage = Page.DIARY
    }
    // /affection 命令：计数器自增 → 切到关系页（与菜单「关系」同开一页）。
    LaunchedEffect(chatState.affectionOpenRequest) {
        if (chatState.affectionOpenRequest > 0) currentPage = Page.AFFECTION
    }
    // /notes 命令：计数器自增 → 切到记事本页（与「记事本入口」组件同开一页）。
    LaunchedEffect(chatState.notesOpenRequest) {
        if (chatState.notesOpenRequest > 0 && notesViewModel != null) currentPage = Page.NOTES
    }
    // /model 命令：计数器自增 → 弹当前模型选择框（单开分组列表）
    var showModelPicker by remember { mutableStateOf(false) }
    LaunchedEffect(chatState.modelPickerRequest) {
        if (chatState.modelPickerRequest > 0) showModelPicker = true
    }
    val appContext = LocalContext.current.applicationContext as MeaPetApplication
    val settingsManager = remember(appContext) { appContext.container.settingsManager }

    // /provider 命令：计数器自增 → 跳设置→供应商页（无子命令，流程树承载在供应商页）
    LaunchedEffect(chatState.providerOpenRequest) {
        if (chatState.providerOpenRequest > 0) {
            currentPage = Page.SETTINGS
        }
    }

    // 自测快捷键：按 N 直接进记事本页（避免截图+点击找入口）
    val notesShortcutFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) { notesShortcutFocus.requestFocus() }
    // 按 D 直接进设置页「数据与备份」子页（验证数据管理节用，退出设置即复位）
    var dataShortcutLanding: com.meapet.mobile.ui.screen.settings.SettingsPage? by rememberSaveable { mutableStateOf(null) }

    // 应用快捷方式「设置」条目：直达设置页（清掉可能残留的子页落点）
    LaunchedEffect(Unit) {
        pendingShortcutSettings.collect { go ->
            if (!go) return@collect
            dataShortcutLanding = null
            currentPage = Page.SETTINGS
            onPendingShortcutSettingsConsumed()
        }
    }

    Box(Modifier.fillMaxSize()
        .focusRequester(notesShortcutFocus)
        .focusable(true)
        .onKeyEvent { e ->
            if (e.type == KeyEventType.KeyDown && e.key == Key.N) {
                if (notesViewModel != null) currentPage = Page.NOTES
                true
            } else if (e.type == KeyEventType.KeyDown && e.key == Key.D) {
                dataShortcutLanding = com.meapet.mobile.ui.screen.settings.SettingsPage.DATA
                currentPage = Page.SETTINGS
                true
            } else if (e.type == KeyEventType.KeyDown && e.key == Key.S) {
                // 直达日记搜索页（验证 source-audit 返回语义：系统返回应回日记而非聊天）
                currentPage = Page.DIARY_SEARCH
                true
            } else if (e.type == KeyEventType.KeyDown && e.key == Key.Escape && chatState.isLoading) {
                // Esc 打断在途生成（cancel-interrupted-transcript，人裁 2026-12-05）
                chatViewModel.onEvent(ChatEvent.InterruptTurn)
                true
            } else false
        }) {
    AnimatedContent(
        targetState = currentPage,
        transitionSpec = {
            // Shared Axis X（M3 指南 6.3）：MD3 强调型减速曲线 + 1/4 位移 + 淡入淡出，
            // 快速启动柔和减速（md3_animations_kotlin_guide 二）。
            val forward = targetState.ordinal > initialState.ordinal
            val slideSpec = tween<androidx.compose.ui.unit.IntOffset>(
                durationMillis = 320,
                easing = MD3Motion.EmphasizedDecelerate
            )
            if (forward) {
                // 进入深层页面：新页从右滑入，当前页向左滑出
                (slideInHorizontally(animationSpec = slideSpec) { width -> width / 4 } +
                    fadeIn(animationSpec = tween(250)))
                    .togetherWith(
                        slideOutHorizontally(animationSpec = slideSpec) { width -> -width / 4 } +
                            fadeOut(animationSpec = tween(200))
                    )
            } else {
                // 返回浅层页面：新页从左滑入，当前页向右滑出
                (slideInHorizontally(animationSpec = slideSpec) { width -> -width / 4 } +
                    fadeIn(animationSpec = tween(250)))
                    .togetherWith(
                        slideOutHorizontally(animationSpec = slideSpec) { width -> width / 4 } +
                            fadeOut(animationSpec = tween(200))
                    )
            }
        },
        label = "pageTransition"
    ) { page ->
        when (page) {
            Page.SETTINGS -> SettingsScreen(
                requestedPage = dataShortcutLanding,
                onBack = { dataShortcutLanding = null; currentPage = Page.CHAT }
            )

            Page.DIARY -> DiaryPage(
                onBack = { currentPage = Page.CHAT },
                onWriteNow = onDiaryWriteNow,
                onOpenSearch = { currentPage = Page.DIARY_SEARCH },
                diaryViewModel = diaryViewModel,
            )

            Page.DIARY_SEARCH -> com.meapet.mobile.ui.screen.diary.DiarySearchPage(
                diaryViewModel = diaryViewModel,
                onBack = { currentPage = Page.DIARY },
                onOpened = { currentPage = Page.DIARY },
            )

            Page.NOTES -> if (notesViewModel != null) {
                com.meapet.mobile.ui.screen.notes.NotesPage(
                    vm = notesViewModel!!, onBack = { currentPage = Page.CHAT },
                )
            }

            Page.AFFECTION -> AffectionPage(
                days = diaryViewModel.state.collectAsState().value.days,
                affection = settingsManager.getAffection(),
                onBack = { currentPage = Page.CHAT },
            )

            Page.MUSIC -> com.meapet.mobile.ui.screen.music.MusicPage(
                vm = musicViewModel,
                onBack = { currentPage = Page.CHAT },
            )

            Page.CHAT -> ChatPage(
                chatViewModel = chatViewModel,
                settingsViewModel = settingsViewModel,
                onToggleOverlay = onToggleOverlay,
                onOpenSettings = {
                    currentPage = Page.SETTINGS
                },
                onOpenDiary = { currentPage = Page.DIARY },
                onShowNotes = { if (notesViewModel != null) currentPage = Page.NOTES },
                onOpenAffection = { currentPage = Page.AFFECTION },
                onOpenMusic = { currentPage = Page.MUSIC },
                asrState = asrState,
                notesFlow = notesViewModel?.notes,
                notesViewModel = notesViewModel,
                onVoiceStart = onVoiceStart,
                onVoiceStop = onVoiceStop,
            )
        }
    }

    if (showModelPicker) {
        val currentWire = settingsManager.getReasoningEffort()
        com.meapet.mobile.ui.component.ModelPickerDialog(
            providers = appContext.container.providerStore.providersSnapshot(),
            currentModel = settingsManager.getModel(),
            currentEffort = currentWire.ifBlank { "off" }, // wire 即档位名（无 catalog 表时原样写）
            onSelect = { providerId, modelId ->
                chatViewModel.selectCurrentModel(providerId, modelId)
                showModelPicker = false
            },
            onSelectEffort = { providerId, modelId, level ->
                chatViewModel.selectEffort(providerId, modelId, level)
            },
            onDismiss = { showModelPicker = false },
        )
    }
    }
}

/**
 * 主界面三档显示（main-screen-display-tiers）。
 * - TIER1 纯净档：只留立绘 + 右上 3 点 + 纸飞机，聊天相关全撤。
 * - TIER2 浮现档：底部 1/4 纯色白衬 + 上沿外渐变带 + 最后两条气泡 + 输入框。
 * - TIER3 全白档：全量聊天搬上纯白全屏底，立绘与 3 点撤去。
 */
private enum class DisplayTier { TIER1, TIER2, TIER3 }

/** 档2 白区高度比例：原定 1/4，人裁 2026-11-07 加到 1/3（≈多一行气泡的高度）。 */
private const val TIER2_HEIGHT_FRACTION = 1f / 3f

/** 白区上沿之外的渐变带高（人裁 2026-11-07：白区本体纯色，过渡只在这带里）。 */
private val TRANSITION_BAND_HEIGHT = 64.dp

/**
 * 聊天主页面。
 */
@Composable
private fun ChatPage(
    chatViewModel: ChatViewModel,
    settingsViewModel: SettingsViewModel,
    onToggleOverlay: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenDiary: () -> Unit,
    onShowNotes: () -> Unit,
    onOpenAffection: () -> Unit,
    /** 音乐页入口（music-player，人裁 2026-12-21：进专门音乐页的入口＝桌宠主界面菜单）。 */
    onOpenMusic: () -> Unit = {},
    /** 主界面语音输入：阶段流（驱动占位文案）+ 按住说话回调（MainActivity 持有 AsrController + 权限）。 */
    asrState: kotlinx.coroutines.flow.StateFlow<com.meapet.mobile.asr.AsrController.State>? = null,
    /** 记事本待办流（calendar-notes-linkage）：null=无记事本入口，日历不显示待办标贴。 */
    notesFlow: kotlinx.coroutines.flow.StateFlow<List<com.meapet.mobile.notes.NoteItem>>? = null,
    /** 待办弹窗内完整交互（勾选/编辑/回填/新建）所需 VM（widget-calendar-todo-popup，人裁「完全照抄含编辑」）。 */
    notesViewModel: com.meapet.mobile.viewmodel.NotesViewModel? = null,
    onVoiceStart: () -> Unit = {},
    onVoiceStop: () -> Unit = {},
) {
    val state by chatViewModel.state.collectAsState()
    val petSettings by settingsViewModel.state.collectAsState()
    // 主界面 ASR：语音键显隐绑**此功能是否开启**＝功能开关开 ∧ 模型已导入
    // （人裁 2026-12-15：「隐藏应绑定是否开启此功能」；此前只看开关、模型没导入键仍在给
    // 回执的实现与之冲突）。缺模型或开关关都隐藏——没开启的功能不该露入口。
    // 与之分工：设置页 AsrSection 照渲染、开关 enabled=modelReady（没模型拨不动、给人去导入），
    // 「小节不渲染」才是被判死的 DLC 入口显隐。
    val asrPhase by (asrState ?: kotlinx.coroutines.flow.MutableStateFlow(
        com.meapet.mobile.asr.AsrController.State.Idle,
    )).collectAsState()
    val asrListening = asrPhase is com.meapet.mobile.asr.AsrController.State.Listening ||
        asrPhase is com.meapet.mobile.asr.AsrController.State.Recognizing
    val asrAvailable = petSettings.asrMainEnabled &&
        petSettings.asrModelState is com.meapet.mobile.asr.AsrModelState.Ready
    val petAdjusting = petSettings.petAdjusting
    val petAdjustArmed = petSettings.petAdjustArmed
    // 会话代际变化（清空/撤销恢复）时重建滚动状态：LazyListState 里存着旧列表的
    // 可见下标，原地从数百条切到 0 条会让 LazyLayout 回收 item 时触发内部 NPE（llz b392560）
    val listState = remember(state.conversationEpoch) { LazyListState() }

    // 多选（批量撤回）态。放这一层是因为进入它要同时隐藏底部输入栏——
    // 状态压在 MessageList 里管不到隔壁那一层
    var recalling by remember { mutableStateOf(false) }
    val pickedIds = remember { mutableStateListOf<String>() }

    // 消息被撤回或清除后，选择态里不能留着已经不存在的 id
    LaunchedEffect(state.messages) {
        val alive = state.messages.mapTo(HashSet()) { it.id }
        pickedIds.removeAll { it !in alive }
    }
    val snackbarHostState = remember { SnackbarHostState() }

    // 破坏性操作是「立即执行 + 可撤销」：执行结果与撤销快照都在
    // state.pendingUndo 里，本页只负责把撤销条显示出来。
    UndoSnackbarEffect(
        pending = state.pendingUndo,
        hostState = snackbarHostState,
        onUndo = { chatViewModel.undoPending() }
    )

    // 主页聊天气泡透明度：订阅设置流（默认 1.0 不透明），实时反映设置页的滑杆
    // /export：exportRequest 计数器自增时拉起 SAF「创建文档」，用户选完落点把 uri 送回 VM 写文件
    val context = LocalContext.current

    // ── 组件数据线：地点名 + 天气读数 ──
    // 仓库是进程级单例挂 AppContainer；这里只负责把「地区真值变更」与「TTL 过期」喂给它。
    val appContainer = remember { (context.applicationContext as MeaPetApplication).container }
    val weatherRepo = remember { appContainer.weatherRepository }
    val weatherState by weatherRepo.state.collectAsState()
    // 最小组件只投影内核那份播放态（组件不另持状态、不建 MusicViewModel）
    val musicPlayback = appContainer.musicPlayback
    val musicPlaybackState by musicPlayback.state.collectAsState()
    val regionTable = remember { com.meapet.mobile.region.DivisionTable.load(context) }

    // 日历↔记事本联动（calendar-notes-linkage）：把 noteStore 的 remindAt 落成待办日期集合，
    // 口径与 NotesPage.kt:215 完全一致（remindAt 落日、含已完成，只认 remindAt）。
    // notesViewModel 为 null（无记事本入口）时 todoDays=null → 日历不显示标贴，行为不变。
    val notesForWidget = notesFlow?.collectAsState()?.value.orEmpty()
    // 口径单一真值：NoteCalendar.todoDays 与 NotesPage.kt:215 逐字一致（remindAt 落日、含已完成）。
    val todoDays: Set<LocalDate>? = notesFlow?.let {
        com.meapet.mobile.notes.NoteCalendar.todoDays(notesForWidget).ifEmpty { null } // 无待办 → null，widget 零影响
    }
    // widget-calendar-todo-popup：点月格日期就地弹待办区（不跳页，但人裁「完全照抄含编辑」——
    // 勾选/编辑/回填/新建都在弹窗内原地完成）。状态放这层是因为数据与弹窗都在这层；
    // 无记事本入口时 onDateClick=null，日历不响应点按。
    var widgetDate by remember { mutableStateOf<LocalDate?>(null) }
    // 弹窗内的原地编辑态：note=null 且 open=true 是「新建」，非 null 是「编辑某条」。
    var widgetEditingNote by remember { mutableStateOf<com.meapet.mobile.notes.NoteItem?>(null) }
    var widgetEditorOpen by remember { mutableStateOf(false) }
    // 地区真值变更 → 换查询串/名并立即重取（repo 内部地区未变时无感重装）。
    LaunchedEffect(petSettings.regionCode) {
        weatherRepo.updateQuery(
            regionTable.weatherQuery(petSettings.regionCode) ?: "",
            regionTable.labelOf(petSettings.regionCode) ?: "",
        )
    }
    // TTL 30 分钟一跳：每分钟醒一次检查，过期才 refresh（failure 保留旧值，显示层挡陈）。
    LaunchedEffect(petSettings.regionCode) {
        while (true) {
            kotlinx.coroutines.delay(60_000L)
            if (weatherRepo.isStale(weatherState, System.currentTimeMillis())) {
                weatherRepo.refresh()
            }
        }
    }

    // 两个入口的双路宿主（built-in-file-picker）：开关关时出口仍是 SAF launcher，
    // 打开时弹仓内选择器；两条出口同形（Uri?），ChatEvent 那一侧一字不改。
    val useBuiltin = chatViewModel.useBuiltinFilePicker()
    val exportHost = filePickerHost(useBuiltin, saveMime = "application/json") { uri ->
        if (uri != null) chatViewModel.onEvent(ChatEvent.Export(uri))
    }

    // 附件选择器（attachment-input）：单一入口，不限 MIME——
    // SAF 通吃（缩略图/顺路径/私有目录都能进），回来后由 AttachmentStore 按白名单过滤（人裁）。
    val attachHost = filePickerHost(useBuiltin) { uri ->
        if (uri != null) chatViewModel.onEvent(ChatEvent.AddAttachment(uri))
    }
    LaunchedEffect(state.exportRequest) {
        if (state.exportRequest > 0) {
            exportHost.openSave("meapet_conversation_${System.currentTimeMillis()}.json")
        }
    }

    // /quit：退出整个 APP——先停悬浮服务再结束 Activity（不是缩回悬浮宠的 moveTaskToBack）。
    // 计数器自增触发，连敲两次也各走一次；进程是否还要 exitProcess 由真机反证实验定。
    LaunchedEffect(state.exitRequest) {
        if (state.exitRequest > 0) {
            com.meapet.mobile.live2d.overlay.FloatingLive2dService.stop(context.applicationContext)
            com.meapet.mobile.live2d.Live2dRenderState.setOverlayActive(false)
            // M 迁移（12-26，/quit 全撤裁定，voice 签字）：退出整个 APP = 撤回全部在场需求 →
            // 注册表清空 → PetKeepAlive 回调自动撤链、停机器、1002 通知消失。
            // 「声明不得在消费者已死时残留」（契约推导稿审阅点③）——只撤窗会留下 music 与
            // DEBUG skeleton 两个假在场，进程被 FGS 吊着、常驻通知不散。
            val container = (context.applicationContext as? com.meapet.mobile.app.MeaPetApplication)?.container
            container?.petKeepAlive?.release(com.meapet.mobile.keepalive.PetKeepAlive.WINDOW_CONSUMER)
            container?.musicPlayback?.shutdown()   // 停播 + releasePlayer → release(MUSIC_CONSUMER)、清桥
            // self-initiative M1（A6 交接「/quit 全撤时须一并 release」）：内核的常驻在场需求随退出
            // 撤回——不撤它就只剩它一个需求，机器与常驻通知不散，「最后一个需求撤回才下线」不成立。
            // 实例自治、注册即上线 ⇒ /quit 撤的是「注册」而非某个总控函数里的节拍清单。
            container?.initiativeKernel?.unregister(com.meapet.mobile.initiative.NoopInstance.NOOP_ID)
            container?.initiativeKernel?.unregister(com.meapet.mobile.initiative.TalkNowInstance.TALK_NOW_ID)
            container?.initiativeKernel?.unregister(com.meapet.mobile.initiative.CycleScreenInstance.CYCLE_SCREEN_ID)
            container?.initiativeKernel?.unregister(com.meapet.mobile.initiative.DailyOpeningInstance.DAILY_OPENING_ID)
            container?.petKeepAlive?.release(com.meapet.mobile.keepalive.PetKeepAlive.INITIATIVE_CONSUMER)
            // /quit = 真退出（I7 人裁 2026-12-28）：窗在旗标落假，下次 BOOT 按复活档不该复活。
            container?.markOverlayLastPresent(false)
            (context as? android.app.Activity)?.finishAffinity()
        }
    }

    // 主页聊天气泡透明度：订阅设置流（默认 1.0 不透明），实时反映设置页的滑杆
    val bubbleAlphaFlow = remember(context) {
        (context.applicationContext as MeaPetApplication).container.settingsManager
            .chatBubbleAlphaFlow
    }
    val bubbleAlphaState = bubbleAlphaFlow.collectAsState(initial = SettingsKeys.Defaults.CHAT_BUBBLE_ALPHA)

    val bubbleAlpha = bubbleAlphaState.value.toFloat()

    // 助手头像（外观 → 头像 那两档）：订阅同一格设置，实时跟着改
    val avatarFlow = remember(context) {
        (context.applicationContext as MeaPetApplication).container.settingsManager.avatarFlow
    }
    val avatarRaw by avatarFlow.collectAsState(initial = SettingsKeys.Defaults.AVATAR)
    val showAvatarFlow = remember(context) {
        (context.applicationContext as MeaPetApplication).container.settingsManager.showAvatarFlow
    }
    val showAvatar by showAvatarFlow.collectAsState(initial = SettingsKeys.Defaults.SHOW_AVATAR)
    val avatar = if (showAvatar) com.meapet.mobile.avatar.AvatarSpec.decode(avatarRaw) else null

    // ── 三档状态（默认纯净档；跨配置变更/进程保存）──
    var tier by rememberSaveable { mutableStateOf(DisplayTier.TIER1) }
    // 系统文本气泡「和 MeaPet 说说」：带进来的文字要能看见输入框，强制进档2（浮现档）。
    // 档1 纯净档没有输入框，用户会以为入口没生效（人裁 2026-11-26）。
    LaunchedEffect(state.talkTier2Request) {
        if (state.talkTier2Request > 0) tier = DisplayTier.TIER2
    }
    val effectiveTier = when {
        petAdjusting -> DisplayTier.TIER1
        else -> tier
    }

    // 档3 白区盖满全屏，立绘其实还在渲染只是看不见——不告诉触摸区，点一片纯白会放出
    // 一只看不见的宠物说话（分区语音 + 单击取诗都照触发）。闸口在 Live2dDelegate.petOnStage。
    LaunchedEffect(effectiveTier) {
        chatViewModel.updatePetOnStage(effectiveTier != DisplayTier.TIER3)
    }

    // 触摸归属：档2/档3 由聊天层认领所有触摸，旁路观察器（MainActivity.dispatchTouchEvent
    // → Live2dDelegate.onTouchEnd）必须闸掉——否则点白区/输入框的 DOWN/UP 按坐标落到
    // T 字触摸区，会放出预制分区语音（人 2026-11-26 报）。只有档1 纯净档立绘全屏时
    // 触摸才归宠物。此前这条 DisposableEffect 在某次重构中丢失，等于闸一直没设。
    DisposableEffect(effectiveTier) {
        val delegate = com.meapet.mobile.live2d.Live2dDelegate.getInstance()
        val previous = delegate.fullScreenLayerOwnsTouch
        delegate.fullScreenLayerOwnsTouch = effectiveTier != DisplayTier.TIER1
        onDispose { delegate.fullScreenLayerOwnsTouch = previous }
    }

    // 启动首屏：等历史加载完成后用「无动画」定位到底——否则会先滚到启动时那批消息的
    // 底部，随后首屏更早的消息插到头部，LazyColumn 按 key 锚定原位置 → 停在半途且看到
    // 一段滚下来的动画（llz c1f8536 同类修复）。之后新消息/错误卡片才带动画滚动。
    var pendingInitialScroll by remember(state.conversationEpoch) { mutableStateOf(true) }
    // 纯净档下列表未挂载，不去 scroll 一个脱管的 LazyListState。
    LaunchedEffect(effectiveTier, state.initialLoadDone, state.messages.lastOrNull()?.id, state.error) {
        if (effectiveTier == DisplayTier.TIER1) return@LaunchedEffect
        if (!state.initialLoadDone) return@LaunchedEffect
        val lastIndex = state.messages.size - 1 + if (state.error != null) 1 else 0
        if (lastIndex >= 0) {
            if (pendingInitialScroll) {
                listState.scrollToItem(lastIndex)
                pendingInitialScroll = false
            } else {
                listState.animateScrollToItem(lastIndex)
            }
        }
    }

    // 识屏回落等一次性提示（不是错误，用完即清）
    LaunchedEffect(state.notice) {
        val notice = state.notice ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(notice)
        chatViewModel.onEvent(ChatEvent.DismissNotice)
    }

    // 清除记忆/对话后回显 Snackbar
    LaunchedEffect(state.memoryContextInfo) {
        state.memoryContextInfo?.let {
            snackbarHostState.showSnackbar(it)
            chatViewModel.onEvent(ChatEvent.DismissMemoryInfo)
        }
    }

    // 启动静默更新提示：有新版本时底部轻提示，可点「查看」打开 Release 页
    val uriHandler = LocalUriHandler.current
    val updateViewLabel = stringResource(R.string.chat_update_view)
    LaunchedEffect(state.updateNotice) {
        val notice = state.updateNotice ?: return@LaunchedEffect
        val result = snackbarHostState.showSnackbar(
            message = notice.message,
            actionLabel = updateViewLabel,
            duration = SnackbarDuration.Long,
            withDismissAction = true
        )
        if (result == SnackbarResult.ActionPerformed) {
            // 防御：无浏览器/URL 异常时静默忽略，不影响主流程
            try {
                uriHandler.openUri(notice.url)
            } catch (_: Exception) {
                // ignore
            }
        }
        chatViewModel.onEvent(ChatEvent.DismissUpdateNotice)
    }

    // 主窗口在屏幕上的原点：Popup 里的目标只拿得到屏幕坐标，减去它才能和遮罩同一坐标系
    var rootOrigin by remember { mutableStateOf(androidx.compose.ui.geometry.Offset.Zero) }
    // 三个实时量测（px）：根盒高度、底部控件 Column 总高、斜杠预览层高。
    // 前两者之差 = 控件堆（输入药丸/附件 chip 行/用量条/忙碌条）的真实高度，
    // 作为消息列表、反馈字幕、Snackbar 的动态下缘留白——文字与弹窗永远保持在
    // 输入框上方、不被控件堆遮盖（用户要求 2027-01）。
    var rootHeightPx by remember { mutableStateOf(0f) }
    var composerTotalPx by remember { mutableStateOf(0f) }
    var previewHeightPx by remember { mutableStateOf(0f) }
    // 左下角表情按钮对齐用的两个锚点（都在同一 BoxWithConstraints 内容坐标系里）：
    // [0]=底部控件 Column、[1]=发送键 Box。用两者相对位置算垂直对齐，
    // 键盘弹出/收起（imePadding）时两者一起移动，不会像屏幕绝对坐标那样算飞把按钮推没。
    val exprAnchors = remember { arrayOfNulls<androidx.compose.ui.layout.LayoutCoordinates>(2) }
    var exprAnchorTick by remember { mutableStateOf(0) }

    // 整页躲开软键盘：输入栏、撤销条、消息列表都随键盘收窄（窗口不再替我们
    // resize/pan，见 MainActivity 的 edge-to-edge 说明）
    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .imePadding()
            .onGloballyPositioned {
                rootOrigin = it.localToScreen(androidx.compose.ui.geometry.Offset.Zero)
                rootHeightPx = it.size.height.toFloat()
            }
    ) {
        // 白区/过渡带/贴线的基准高：键盘未弹时的整屏。imePadding 已把盒子削矮，
        // 把 ime 高度加回去——键盘弹出时白区保持原大、整块上移，而不是跟着缩
        // （2026-11-19 装机报「唤起输入法后档2的白区被缩小而非保持」）。
        // ime 高度是窗口级读数，不受本节点 imePadding 的 inset 消费影响。
        val density = LocalDensity.current
        val screenHeight = maxHeight + with(density) { WindowInsets.ime.getBottom(density).toDp() }

        // 白区高度比例：档3=全屏，其余=TIER2_HEIGHT_FRACTION。档1 也保持该值（只是 alpha=0），
        // 这样档1↔档2 是纯淡入淡出；档2↔档3 才是高度伸缩。
        val heightFraction by animateFloatAsState(
            targetValue = if (effectiveTier == DisplayTier.TIER3) 1f else TIER2_HEIGHT_FRACTION,
            animationSpec = tween(durationMillis = 300),
            label = "whiteAreaHeight"
        )
        // 聊天内容（白衬 + 气泡 + 输入框）透明度：档1=0，其余=1。纸飞机不在此列（永不淡）。
        val chatAlpha by animateFloatAsState(
            targetValue = if (effectiveTier == DisplayTier.TIER1) 0f else 1f,
            animationSpec = tween(durationMillis = 250),
            label = "chatAlpha"
        )
        val surface = MaterialTheme.colorScheme.surface

        // 8. 状态栏字色：跟随 surface 明暗自动反色（浅底深字、深底浅字）。
        // 系统栏平时沉浸隐藏，只在用户 swipe  transient 唤出时生效，故按主题兜底即可。
        val view = LocalView.current
        LaunchedEffect(surface) {
            var ctx = view.context
            while (ctx is android.content.ContextWrapper && ctx !is android.app.Activity) {
                ctx = ctx.baseContext
            }
            val activity = ctx as? android.app.Activity ?: return@LaunchedEffect
            androidx.core.view.WindowInsetsControllerCompat(activity.window, view)
                .isAppearanceLightStatusBars = surface.luminance() > 0.5f
        }

        // 淡出收尾（alpha→0）后整块撤出组合，避免隐形列表拦截触摸；淡出过程中仍保留。
        val chatVisible = chatAlpha > 0f || effectiveTier != DisplayTier.TIER1

        // ── 底部控件堆高度（用户要求 2027-01：文字与弹窗永远在输入框上方、界面不遮盖）──
        // slashPreview/modelArgPreview 与底部 Column 的分支条件同口径。预览层是悬在
        // 输入框上方的临时命令候选板，不计入留白——计入会把档2 白区的消息区挤没。
        val slashPreview = chatVisible && com.meapet.mobile.chat.SlashCommand.isPreviewShown(state.inputText)
        val modelArgPreview = !slashPreview && chatVisible &&
            com.meapet.mobile.chat.SlashCommand.isModelArgInput(state.inputText)
        val composerStackPx = (composerTotalPx - if (slashPreview || modelArgPreview) previewHeightPx else 0f)
            .coerceAtLeast(0f)
        // 留白平滑：附件 chip 行/忙碌条显隐时列表下缘短过渡，不硬跳。
        val composerGuardPx by animateFloatAsState(
            targetValue = composerStackPx,
            animationSpec = tween(durationMillis = 150),
            label = "composerGuard"
        )
        val bottomGuard = with(density) { composerGuardPx.toDp() }
        // 「内容下界」在根坐标里的 y（=控件堆上沿）：长按菜单靠它把自己夹在输入框上方。
        val contentBottomLimitPx = rootHeightPx - composerStackPx

        // ── Layer 0.8: 内嵌小组件（人 2026-11-08 裁「与 Live2D 同处理」）──
        // 放在过渡带与白区**之前**（z 序在下）：档2 的白区/渐变自然盖住组件，
        // 档3 整层不组合。调位界面（恒档1）里带选中框，摆位命中见 PetAdjustLayer。
        if (effectiveTier != DisplayTier.TIER3) {
            com.meapet.mobile.widget.WidgetLayer(
                placements = petSettings.widgets,
                firstChatDate = petSettings.firstChatDate,
                showFrames = petAdjusting,
                heldKey = petSettings.heldWidgetKey,
                regionLabel = weatherState.regionLabel.takeIf { it.isNotBlank() },
                weather = weatherState,
                todoDays = todoDays,
                onGameClick = { style -> chatViewModel.onEvent(ChatEvent.OpenGame(com.meapet.mobile.game.GameType.valueOf(style.uppercase()))) },
                // 播放态与音乐页下区同源：都投影内核那一份（组件不另持状态）。
                // 这一层不建 MusicViewModel——它管的是音乐页的档位/搜索态，组件只需要读数；
                // 开关直接打内核（togglePlay 在无 player 时按当前曲目或队列起播，见 MusicPlayback）。
                musicState = musicPlaybackState,
                onMusicToggle = { musicPlayback.togglePlay() },
                onWidgetOpen = { id ->
                    // 入口组件点按开对应页（menu-to-widget-entry）；调位态 WidgetLayer 已让位（onWidgetOpen=null）。
                    when (id) {
                        com.meapet.mobile.widget.WidgetCatalog.DIARY -> onOpenDiary()
                        com.meapet.mobile.widget.WidgetCatalog.NOTES -> onShowNotes()
                        com.meapet.mobile.widget.WidgetCatalog.AFFECTION -> onOpenAffection()
                    }
                },
                // 调位态 WidgetLayer 内部会置 null 让位给手势；无记事本入口则根本不响应。
                onDateClick = if (notesFlow != null) { d -> widgetDate = d } else null,
                modifier = Modifier.align(Alignment.TopStart).fillMaxSize()
            )
        }

        // widget-calendar-todo-popup：点日期原地弹待办区——照抄记事本待办区 UI（NoteDayList），
        // 人裁「完全照抄含编辑」：勾选/编辑/回填/记一条全保留，都在弹窗内完成、不跳页。
        // 任何日期都弹，无待办走同款「当天暂无记事」空态。
        widgetDate?.let { d ->
            AlertDialog(
                onDismissRequest = { widgetDate = null },
                title = { Text("${d.monthValue}月${d.dayOfMonth}日") },
                text = {
                    com.meapet.mobile.ui.screen.notes.NoteDayList(
                        notes = com.meapet.mobile.notes.NoteCalendar.dayNotes(notesForWidget, d),
                        modifier = Modifier.fillMaxWidth().heightIn(max = 320.dp),
                        onToggle = { n -> notesViewModel?.toggleBool(n) },
                        onEdit = { n -> widgetEditingNote = n; widgetEditorOpen = true },
                        onAdd = { widgetEditingNote = null; widgetEditorOpen = true },
                    )
                },
                confirmButton = { TextButton(onClick = { widgetDate = null }) { Text("关闭") } },
            )
        }
        // 编辑/新建同样原地弹（NoteEditor 从 NotesPage 提出来复用）；不跳记事本页。
        if (widgetEditorOpen) {
            com.meapet.mobile.ui.screen.notes.NoteEditor(
                note = widgetEditingNote,
                onCreate = { content, kind, remindAt, cat ->
                    notesViewModel?.create(content, kind, remindAt, cat)
                    widgetEditorOpen = false
                },
                onUpdate = { n ->
                    notesViewModel?.update(n)
                    widgetEditorOpen = false
                },
                onDismiss = { widgetEditorOpen = false },
            )
        }

        // ── Layer 0.9: 过渡带（白区上沿之外：白与立绘之间的渐变只在这带里；
        //    档3 白区顶到屏幕顶时整带移出屏幕，自然消失）──
        if (chatVisible) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .offset(y = -(screenHeight * heightFraction))
                    .fillMaxWidth()
                    .height(TRANSITION_BAND_HEIGHT)
                    .graphicsLayer { alpha = chatAlpha }
                    .background(
                        Brush.verticalGradient(listOf(surface.copy(alpha = 0f), surface))
                    )
            )
        }

        // ── Layer 1: 白区（纯色衬底 + 消息列表，裁切在白区内）──
        if (chatVisible) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .height(screenHeight * heightFraction)
                    .clipToBounds()
                    .graphicsLayer { alpha = chatAlpha }
                    .background(surface)
            ) {
                MessageList(
                    state = state,
                    streamingPreview = chatViewModel.streamingPreview,
                    listState = listState,
                    bubbleAlpha = bubbleAlpha,
                    avatar = avatar,
                    showReasoning = effectiveTier != DisplayTier.TIER1, // 档1不露
                    onDismissError = { chatViewModel.onEvent(ChatEvent.DismissError) },
                    onRetry = { chatViewModel.onEvent(ChatEvent.RetryLastMessage) },
                    onRetryById = { chatViewModel.onEvent(ChatEvent.RetryMessage(it)) },
                    onRegenerate = { chatViewModel.onEvent(ChatEvent.Regenerate(it)) },
                    onRecall = { ids ->
                        chatViewModel.onEvent(ChatEvent.RecallMessages(ids))
                        recalling = false
                        pickedIds.clear()
                    },
                    onEditMessage = { id, content -> chatViewModel.onEvent(ChatEvent.EditMessage(id, content)) },
                    onReadAloud = { text -> appContainer.ttsManager.speakLongText(text, stripParentheses = true) },
                    selecting = recalling,
                    pickedIds = pickedIds.toList(),
                    onTogglePick = { id -> if (id in pickedIds) pickedIds.remove(id) else pickedIds.add(id) },
                    onEnterSelecting = { recalling = true },
                    onExitSelecting = {
                        recalling = false
                        pickedIds.clear()
                    },
                    onLoadOlder = { chatViewModel.loadOlderHistory() },
                    bottomGuard = bottomGuard,
                    contentBottomLimitPx = contentBottomLimitPx,
                )
            }
        }

        // ── Layer 1.5: 点击反馈字幕（分区语音 / 单击取诗的那一句）──
        // 它不是聊天历史。以前寄生在列表里的 system 行，于是「档1 隐藏所有消息气泡」
        // 顺手把点击反馈也一起藏了——立绘开口说话的字幕要切到档2 才看得见
        // （人 2026-11-16 报）。现在自成一格：摆位照 1.7.x 列表里的原位（底对齐、
        // 离底 88dp、水平居中），透明度仍跟用户的气泡透明度设置。
        // 档3 立绘整层撤去，字幕没有归属体，随立绘一起撤（人已裁）。
        if (effectiveTier != DisplayTier.TIER3) {
            val feedbackLines = state.messages.filter { it.role == com.meapet.mobile.chat.ChatRole.system }
            if (feedbackLines.isNotEmpty()) {
                Column(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        // 下缘随底部控件堆真实高度走（原固定 88dp 挡不住 chip 行/忙碌条），
                        // 字幕永远在输入框上方（用户要求 2027-01）。
                        .padding(bottom = bottomGuard + 8.dp)
                        .padding(horizontal = 4.dp, vertical = 8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Bottom
                ) {
                    feedbackLines.forEach { message ->
                        ChatBubble(message = message, alpha = bubbleAlpha)
                    }
                }
            }
        }

        // ── Layer 2: 顶部菜单（档3 撤去；调位态让位，只留 ❎）──
        if (!petAdjusting && effectiveTier != DisplayTier.TIER3) OverlayMenu(
            onToggleOverlay = onToggleOverlay,
            showOverlayEntry = com.meapet.mobile.live2d.Live2dSupport.isAvailable,
            onCompact = {
                chatViewModel.onEvent(ChatEvent.CompactContext)
            },
            onSettings = onOpenSettings,
            onOpenMusic = onOpenMusic,
            onAdjustPlacement = { settingsViewModel.beginPetAdjust() },
            modifier = Modifier.align(Alignment.TopEnd),
        )

        // ── Layer 3: 底部输入区统一控件（发送键为锚，输入区相对它，人裁 2026-11-26）──
        // 原 Layer 3 输入栏 + Layer 3.1 独立浮层发送键合并为一个 ChatComposer：
        // 两者同一 Row、CenterVertically，垂直中线天然对齐，不再有 bottom=42dp 跨层补偿数字。
        // 档1 只发送键（输入区 lambda 传空）；档2/3 输入区淡入；调位/多选态整控件让位。
        if (!petAdjusting && !recalling) {
            // 发送键与文本同一 Row（ChatInputBar 的 sendSlot）——位置由布局绑定，不再靠跨层 padding。
            // 档1 barVisible=false：药丸/文本透明、只留发送键；档2/3 淡入输入区与用量条。
            // 整个底部控件 Column 量自身高度（onGloballyPositioned）：消息列表、反馈字幕、
            // Snackbar 都拿它当下缘留白——文字与弹窗永远在输入框上方、不被控件堆遮盖。
            // 斜杠预览层多包一层 Box 专门量高：预览本体候选为空时会早退不组合，Box
            // 仍会报 0 高，避免留白计算吃到陈旧值。
            Column(modifier = Modifier
                .align(Alignment.BottomCenter)
                .onGloballyPositioned {
                    composerTotalPx = it.size.height.toFloat()
                    exprAnchors[0] = it
                    exprAnchorTick++
                }) {
                if (slashPreview) {
                    Box(modifier = Modifier.onGloballyPositioned { previewHeightPx = it.size.height.toFloat() }) {
                        SlashPreviewPopup(
                            input = state.inputText,
                            onPick = { name -> chatViewModel.onEvent(ChatEvent.UpdateInput("$name ")) },
                            backgroundAlpha = petSettings.slashPreviewAlpha.toFloat(),
                        )
                    }
                } else if (modelArgPreview) {
                    // /model <供应商>/<模型ID> 参数候选：单独预览页，点选回填完整命令
                    Box(modifier = Modifier.onGloballyPositioned { previewHeightPx = it.size.height.toFloat() }) {
                        com.meapet.mobile.ui.component.ModelArgPreviewPopup(
                            input = state.inputText,
                            providers = (context.applicationContext as com.meapet.mobile.app.MeaPetApplication)
                                .container.providerStore.providersSnapshot(),
                            onPick = { cmd -> chatViewModel.onEvent(ChatEvent.UpdateInput(cmd)) },
                            backgroundAlpha = petSettings.slashPreviewAlpha.toFloat(),
                        )
                    }
                }
                androidx.compose.animation.AnimatedVisibility(
                    visible = chatVisible && state.isCompacting,
                    enter = fadeIn(),
                    exit = androidx.compose.animation.fadeOut()
                ) {
                    com.meapet.mobile.ui.component.MeaBusyBar(
                        text = stringResource(R.string.chat_compacting_busy),
                        alpha = chatAlpha
                    )
                }
                // 附件 chip 行（attachment-input）：贴着输入药丸上侧、随它一起随键盘/档位动。
                // 单入口 OpenDocument 通吃（launch */*，SAF 有缩略图、可顺路径、可进私有目录）；
                // 入口恒开——text-only 模型也收文本附件；图片闸按「这一颗」在落盘前判（人裁 2026-12-03）。
                com.meapet.mobile.ui.component.AttachmentChipRow(
                    attachments = state.pendingAttachments,
                    visible = chatVisible,
                    onAdd = { attachHost.open(listOf("*/*")) },
                    onRemove = { chatViewModel.onEvent(ChatEvent.RemoveAttachment(it)) },
                )
                ChatInputBar(
                    inputText = state.inputText,
                    onInputChange = { chatViewModel.onEvent(ChatEvent.UpdateInput(it)) },
                    onSend = { chatViewModel.onEvent(ChatEvent.SendMessage(state.inputText)) },
                    isLoading = state.isLoading,
                    petName = petSettings.petName,
                    barVisible = chatVisible,
                    // 按住说话期间的占位（人裁 2026-12-15，asr-press-capture-first-feedback）：
                    // **整条**占位串换掉——「给 梅尔 发个消息...」→「正在录音...」，松手装载/解码时
                    // →「识别中...」。变色那条已判死（「变色，还全被手指挡住了，不可能看见的」）：
                    // 变色处正是手指按住的 48dp 本体，按住即被遮。输入框本体照可用、不变暗、不吞点击。
                    placeholder = when (asrPhase) {
                        is com.meapet.mobile.asr.AsrController.State.Listening ->
                            stringResource(R.string.chat_input_recording)
                        is com.meapet.mobile.asr.AsrController.State.Recognizing ->
                            stringResource(R.string.chat_input_recognizing)
                        else -> null
                    },
                    voiceSlot = {
                        // 主界面「按住说话」：功能开关开 ∧ 模型已导入 + 非档1 才显示；
                        // 按住=start、松开=stop。没开启的功能不露入口（人裁 2026-12-15）。
                        if (asrAvailable && chatVisible && effectiveTier != DisplayTier.TIER1) {
                            Box(
                                Modifier.size(48.dp)
                                    .pointerInput(Unit) {
                                        awaitEachGesture {
                                            awaitFirstDown()
                                            onVoiceStart()
                                            // 按住直到所有指针松开/取消——松开即停（对齐悬浮窗 mic 语义）
                                            do {
                                                val event = awaitPointerEvent()
                                            } while (event.changes.any { it.pressed })
                                            onVoiceStop()
                                        }
                                    },
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    painterResource(R.drawable.ic_mic),
                                    stringResource(
                                        if (asrListening) R.string.asr_state_listening
                                        else R.string.overlay_cd_voice_input,
                                    ),
                                    Modifier.size(24.dp),
                                    tint = if (asrListening) MaterialTheme.colorScheme.primary
                                    else MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    },
                    sendSlot = {
                        // 发送键本体：档1 点进档2；档2/3 点发送。与文本同 Row、CenterVertically。
                        Box(
                            Modifier.size(48.dp)
                                .onGloballyPositioned { coords ->
                                    exprAnchors[1] = coords
                                    exprAnchorTick++
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            if (state.isLoading) {
                                // 转圈即打断按钮（cancel-interrupted-transcript，人裁 2026-12-05：
                                // 点击生成中的转圈 = 打断），与 Esc 同一路事件
                                val interruptDesc = stringResource(R.string.chat_cd_interrupt)
                                MorphingFlowerLoader(
                                    modifier = Modifier
                                        .semantics { contentDescription = interruptDesc }
                                        .clickable { chatViewModel.onEvent(ChatEvent.InterruptTurn) },
                                    size = 40.dp,
                                )
                            } else {
                                IconButton(
                                    onClick = if (effectiveTier == DisplayTier.TIER1) {
                                        { tier = DisplayTier.TIER2 }
                                    } else {
                                        { chatViewModel.onEvent(ChatEvent.SendMessage(state.inputText)) }
                                    },
                                    enabled = effectiveTier == DisplayTier.TIER1 ||
                                        state.inputText.isNotBlank() || state.pendingAttachments.isNotEmpty(),
                                    modifier = Modifier.fillMaxSize(),
                                    colors = IconButtonDefaults.iconButtonColors(
                                        containerColor = MaterialTheme.colorScheme.primary,
                                        contentColor = MaterialTheme.colorScheme.onPrimary,
                                        disabledContainerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.4f),
                                        disabledContentColor = MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.4f),
                                    ),
                                ) {
                                    Icon(painterResource(R.drawable.ic_send), stringResource(R.string.chat_cd_send), Modifier.size(20.dp))
                                }
                            }
                        }
                    },
                )
                // 上下文用量：容量条 → 图例文字+百分比，紧贴输入框下侧。
                // 档1 用 ghost 幽灵占位（同高全透明）——保证档1→档2 发送键不跳。
                com.meapet.mobile.ui.component.ContextUsageBar(
                    usage = state.contextUsage,
                    ghost = !chatVisible,
                )
            }
        }

        // ── Layer 3.2: spread / red-fork（档2 过渡带右侧 / 档3 右上角；瞬移不淡）──
        if (!petAdjusting && effectiveTier != DisplayTier.TIER1) {
            val iconRowModifier = if (effectiveTier == DisplayTier.TIER3) {
                // 声明了沉浸式全屏（状态栏 hideSystemBars）：按钮位置固定，不随状态栏显隐浮动——
                // 状态栏偶尔露出时宁可被遮挡，也要保持位置行为一致（人裁 2026-11-29）。
                Modifier
                    .align(Alignment.TopEnd)
                    .padding(end = 16.dp, top = 8.dp)
            } else {
                Modifier
                    .align(Alignment.TopEnd)
                    .padding(
                        // 贴在白渐变上沿线上：白区底锚定，上沿到盒顶的距离是「盒高−白区高」，
                        // 从盒顶推 top 就得按这个差——键盘弹出时白区保持原大上移，按钮跟着走
                        // （按整屏减会把按钮留在无键盘时的屏位，装机报「两按钮没随白区移动」）
                        end = 16.dp,
                        top = maxHeight - screenHeight * TIER2_HEIGHT_FRACTION - TRANSITION_BAND_HEIGHT / 2 - 14.dp
                    )
            }
            Row(
                modifier = iconRowModifier,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                TierIconButton(
                    iconRes = R.drawable.ic_spread,
                    contentDescription = stringResource(R.string.chat_cd_expand_chat),
                    onClick = {
                        tier = if (effectiveTier == DisplayTier.TIER3) DisplayTier.TIER2 else DisplayTier.TIER3
                    }
                )
                TierIconButton(
                    iconRes = R.drawable.ic_red_fork,
                    contentDescription = stringResource(R.string.chat_cd_back_tier1),
                    onClick = { tier = DisplayTier.TIER1 }
                )
            }
        }

        // ── Layer 3.4: 左下角表情按钮（2027-01）──
        // 只在档1（纯净档）显示：打开聊天（档2/档3）即隐藏，不盖住聊天界面（用户 2027-01）。
        // 当前形象有表情文件才出现（无表情不露入口）；点开弹选择列表，选中即触发
        // （执行 3 秒后自动淡出；期间再选或模型回复里的（/名称）指令会把当前表情顶掉）。
        val expressionNames by com.meapet.mobile.live2d.Live2dRenderState.expressions.collectAsState()
        if (!petAdjusting && effectiveTier == DisplayTier.TIER1 && expressionNames.isNotEmpty()) {
            var exprPickerOpen by remember { mutableStateOf(false) }
            // 与右侧发送键中心齐平（同大小：48dp，和发送键圆圈一致）。
            // 用「发送键相对底部控件 Column 的纵向位置」算：两者都在同一内容坐标系里，
            // 键盘弹起导致 imePadding 收缩时一起移动，避免按屏幕绝对坐标算出越界把按钮推没。
            val exprBtnSize = 48.dp
            val exprBtnPx = with(density) { exprBtnSize.toPx() }
            val exprBottomPad = if (exprAnchorTick >= 0) {
                val cc = exprAnchors[0]
                val sc = exprAnchors[1]
                if (cc != null && sc != null && cc.isAttached && sc.isAttached) {
                    val p = cc.localPositionOf(sc, androidx.compose.ui.geometry.Offset.Zero)
                    // 发送键中心距 Column 底边的距离（Column 底对齐 = 内容区底边）
                    val centerFromBottom = cc.size.height - (p.y + sc.size.height / 2f)
                    (((centerFromBottom - exprBtnPx / 2f) / density.density).coerceAtLeast(0f)).dp
                } else 96.dp
            } else 96.dp
            Box(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(start = 16.dp, bottom = exprBottomPad)
                    .size(exprBtnSize)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.92f))
                    .bounceClick(scaleDown = 0.9f)
                    .clickable(onClickLabel = stringResource(R.string.pet_expression_button)) {
                        exprPickerOpen = true
                    },
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_expression),
                    contentDescription = stringResource(R.string.pet_expression_button),
                    tint = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.size(22.dp),
                )
            }
            if (exprPickerOpen) {
                AlertDialog(
                    onDismissRequest = { exprPickerOpen = false },
                    title = { Text(stringResource(R.string.pet_expression_button)) },
                    text = {
                        Column(Modifier.verticalScroll(rememberScrollState())) {
                            expressionNames.forEach { name ->
                                TextButton(onClick = {
                                    // 选中即触发；未知名字（列表已同步过）由后端记日志拒掉
                                    com.meapet.mobile.live2d.core.PetRenderBackend.triggerExpression(name)
                                    exprPickerOpen = false
                                }) { Text(name) }
                            }
                        }
                    },
                    confirmButton = {
                        TextButton(onClick = { exprPickerOpen = false }) {
                            Text(stringResource(R.string.common_close))
                        }
                    },
                )
            }
        }

        // ── Layer 3.5: 调位界面（两段式+多目标持有，用户 2026-11-07/08 定）──
        // 长按形象或组件才持有；❎ 与返回键都走 pressPetAdjustFork——
        // 分流读 VM 当前值，不在 UI 层捕获组合期的 petAdjustArmed（旧捕获会让
        // 激活态连点两下叉都走提交、退不出，装机日志实证）。
        if (petAdjusting) {
            BackHandler { settingsViewModel.pressPetAdjustFork() }
            PetAdjustLayer(
                armed = petAdjustArmed,
                heldWidgetKey = petSettings.heldWidgetKey,
                widgets = petSettings.widgets,
                firstChatDate = petSettings.firstChatDate,
                regionLabel = weatherState.regionLabel.takeIf { it.isNotBlank() },
                weather = weatherState,
                onArm = { settingsViewModel.armPetAdjust() },
                onHoldWidget = { settingsViewModel.holdWidget(it) },
                onAddWidget = { id, x, y -> settingsViewModel.addWidget(id, x, y) },
                onDragBy = { dx, dy -> settingsViewModel.dragPetOffset(dx, dy) },
                onScaleBy = { factor -> settingsViewModel.zoomPetScale(factor) },
                onDragWidget = { id, dx, dy -> settingsViewModel.dragWidget(id, dx, dy) },
                onZoomWidget = { id, f -> settingsViewModel.zoomWidget(id, f) },
                onFork = { settingsViewModel.pressPetAdjustFork() },
                onRemoveHeld = { settingsViewModel.removeHeldWidget() },
                onUpdateWidget = { k, t, sp, c, a, r -> settingsViewModel.updateWidgetAppearance(k, t, sp, c, a, r) },
                onRemoveWidget = { k -> settingsViewModel.removeWidget(k) },
                petCalibX = petSettings.petCalibX,
                petCalibY = petSettings.petCalibY,
                onSavePetCalib = { x, y -> settingsViewModel.savePetCalib(x, y) },
                modifier = Modifier.align(Alignment.TopStart)
            )
        }

        // ── Layer 3.8: 全屏对局页（人裁：小游戏入口=组件点按+/命令，进入即整页）──
        // 玩家在轮时点了棋盘才走 gamePlayerMoved；tick 驱动重画（引擎真值在 VM 的 GameHost）。
        if (!petAdjusting) {
            // 调位进行中不打开游戏，也避免拿旧 host 渲染。
            state.activeGame?.let { gameType ->
                chatViewModel.gameHost()?.let { host ->
                    if (host.type == gameType) {
                        com.meapet.mobile.ui.screen.GameScreen(
                            host = host,
                            tick = state.gameTick,
                            onClose = { chatViewModel.onEvent(ChatEvent.CloseGame) },
                            onPlayerMoved = { chatViewModel.gamePlayerMoved() },
                            onUndo = { chatViewModel.gameUndo() },
                            onResign = { chatViewModel.gameResign() },
                            onPass = { chatViewModel.gamePass() },
                            onNewGame = { chatViewModel.gameNew() },
                            aiPace = settingsViewModel.state.value.gameAiPace,
                            onPaceChange = { settingsViewModel.setGameAiPace(it) },
                            onGoBoardSizeChange = { chatViewModel.gameSetGoBoardSize(it) },
                        )
                    }
                }
            }
        }

        // ── Layer 4: Snackbar（提示 + 破坏性操作的二次确认） ──
        // 动作文案跟随主题 primary，见 AppSnackbarHost
        AppSnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                // 悬在底部控件堆上方，不压住输入框/chip 行（原固定 100dp 会压）。
                .padding(bottom = bottomGuard + 16.dp)
        )

    }
}

/** 档间切换小图标（spread / red-fork）：尺寸贴近文字（≈14sp），保留素材原色。 */
@Composable
private fun TierIconButton(
    iconRes: Int,
    contentDescription: String,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .size(28.dp)
            .clip(CircleShape)
            // 按压弹性缩放（md3_animations_kotlin_guide 5.1）：与既有涟漪共存，不吃事件
            .bounceClick(scaleDown = 0.88f)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            painter = painterResource(iconRes),
            contentDescription = contentDescription,
            modifier = Modifier.size(16.dp),
            tint = Color.Unspecified
        )
    }
}

/** 消息列表：空态提示 + 消息气泡（含消息级操作）+ 加载中 + 错误卡片。 */
@Composable
private fun MessageList(
    state: ChatUiState,
    streamingPreview: kotlinx.coroutines.flow.StateFlow<com.meapet.mobile.chat.ChatService.StreamingDraft?>,
    listState: LazyListState,
    bubbleAlpha: Float,
    avatar: com.meapet.mobile.avatar.AvatarSpec?,
    showReasoning: Boolean = true,
    onDismissError: () -> Unit,
    onRetry: () -> Unit,
    onRetryById: (String) -> Unit,
    onRegenerate: (String) -> Unit,
    onRecall: (List<String>) -> Unit,
    onEditMessage: (String, String) -> Unit,
    /** 长按菜单「朗读」这条消息（主界面语音，受剥括号开关控制）。 */
    onReadAloud: (String) -> Unit,
    selecting: Boolean,
    pickedIds: List<String>,
    onTogglePick: (String) -> Unit,
    onEnterSelecting: () -> Unit,
    onExitSelecting: () -> Unit,
    onLoadOlder: () -> Unit,
    /** 消息列表下缘留白 = 底部控件堆真实高度（+本函数内再加呼吸边距），最后一条永不被遮。 */
    bottomGuard: Dp,
    /** 「内容下界」在根坐标里的 y（控件堆上沿，px）：传给每一行，长按菜单靠它夹在输入框上方。 */
    contentBottomLimitPx: Float,
) {
    // 兜底去重：消息列表出现重复 id 一定是上游 bug，但 LazyColumn 撞到重复 key 是
    // 直接抛 IllegalArgumentException 崩掉整个应用（不是渲染错乱），代价过高，
    // 所以在唯一的消费点加一道保险。真正的修复始终在产生 state 的地方。
    // 归档片翻出来的更早消息排在前面（state.olderMessages），它们只进屏幕不进上下文。
    val uniqueMessages = remember(state.olderMessages, state.messages) {
        (state.olderMessages + state.messages).distinctBy { it.id }
    }
    // 两档全量渲染，「最近一组」只是初始锚位：自动滚动停在底，白区 clipToBounds 负责
    // 视觉截断；上滑翻更早消息是白区的固有交互，不是档3 专属。
    // system（点击反馈字幕）不在这里画：它有自己的浮层（见 Layer 1.5），列表里再留一份
    // 会在档2 同屏出现两遍。空不空仍按 state.messages 判——只有一条字幕时不该冒出占位语。
    val visibleMessages = uniqueMessages.filterNot { it.role == com.meapet.mobile.chat.ChatRole.system }

    // 编辑弹窗是"这一条"的局部状态，留在本组件；多选态在 ChatScreen 那一层
    //（进入多选要同时隐藏底部输入栏，状态不放高一点就管不到那一层）
    var editing by remember { mutableStateOf<ChatMessage?>(null) }
    val picked = pickedIds

    // 上滑翻更早：靠近顶部三行内就触发。原先还要求「确实还能往上滚」（可见 < 总数），
    // 可活跃段一屏装得下时列表根本滚不动，钩子永远等不到上滑——归档池里的旧消息就只剩
    // 误触发一条路：发新消息的自动滚底动画恰好穿过顶部三行（2026-11-19 装机报
    // 「旧消息在发一个新消息后才出现」，logcat 02:02:15 发送 → 02:02:15 Paged in 3）。
    // 防连环触发不靠这条守卫，靠回锚闸：翻一页后视口按回原顶条、落在三行之外，
    // 不会贴着顶连发；池子翻完 hasMoreHistory 落 false，钩子整个摘掉。
    // 加载前记下当前顶条的 id，prepend 之后按回它——不然翻完一跳，眼睛找的位置没了。
    var olderAnchorId by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(listState, state.hasMoreHistory) {
        if (!state.hasMoreHistory) return@LaunchedEffect
        androidx.compose.runtime.snapshotFlow {
            Triple(
                listState.firstVisibleItemIndex,
                listState.firstVisibleItemScrollOffset,
                listState.layoutInfo.let { it.visibleItemsInfo.size to it.totalItemsCount },
            )
        }.collect { (index, _, _) ->
            // 靠近顶部三行内就够，不必滚到像素级的顶：要求 offset==0 时人必须正好停在
            // 第一条的上边缘，实测那样根本触发不了（第一条被遮半截时 offset 已经不为 0）
            if (index <= 2 && olderAnchorId == null) {
                olderAnchorId = listState.layoutInfo.visibleItemsInfo.firstOrNull()?.key as? String
                onLoadOlder()
            }
        }
    }
    LaunchedEffect(uniqueMessages.size) {
        val anchor = olderAnchorId ?: return@LaunchedEffect
        // **先落闸再按位**。scrollToItem 是挂起函数，被下一次重组或滚动打断时它后面的语句
        // 就不执行了——闸留在那儿，之后每次滑到顶部都被"还在回锚"挡住，翻页翻到第二页就断
        // （2026-11-16 装机实测：翻进 100 条后停在第九月 020 问，最后 40 条永远翻不到）。
        // 按位失败最多让人停在这一页的开头，闸门焊死是翻不动。
        olderAnchorId = null
        val idx = uniqueMessages.indexOfFirst { it.id == anchor }
        if (idx > 0) listState.scrollToItem(idx)
    }

    Box(modifier = Modifier.fillMaxSize()) {
        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxSize()
                // 下缘拓到屏幕底：输入框留白放 contentPadding（只缩内容、不缩控件 bounds），
                // 否则消息控件下缘停在输入框中上部分（控件视角 visible bottom 被顶到 1368）。
                .padding(horizontal = 4.dp, vertical = 8.dp),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(
                top = 8.dp,
                // 动态留白 = 底部控件堆真实高度 + 呼吸边距（原固定 88dp 挡不住附件
                // chip 行/忙碌条叠高，最后一条会被压住——用户要求 2027-01）。
                bottom = bottomGuard + 8.dp,
            ),
            verticalArrangement = Arrangement.Bottom
        ) {
            if (state.messages.isEmpty()) {
                // 显式 key：与消息 key 空间区分，避免固定 item 在 LazyLayout 回收时撞 key
                item(key = "empty-state") {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(32.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = stringResource(R.string.chat_empty_start),
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f)
                        )
                    }
                }
            }

            // 归档翻出来的那一段是**只读**的：撤回/编辑/重生成那些动作的 id 不在当前历史里，
            // 后端点了只会静默无反应。与其摆一排做不到的按钮，不如按"翻历史"的语义只画气泡本体
            // ——归档回到模型视野的唯一途径是日记与笔记，都不是直接回流，UI 也不该假装能改它。
            val archivedIds = state.olderMessages.map { it.id }.toSet()

            itemsIndexed(
                items = visibleMessages,
                key = { _, message -> message.id }
            ) { index, message ->
                // 按天轻时间分隔条：相邻消息跨自然日时插一条（纯 UI 派生，不入库）
                val previousTs = if (index > 0) visibleMessages[index - 1].timestamp else null
                dayDividerLabel(previousTs, message.timestamp)?.let { DividerLabel(it) }
                MessageRow(
                    message = message,
                    isLast = message.id == visibleMessages.last().id,
                    bubbleAlpha = bubbleAlpha,
                    avatar = avatar,
                    showReasoning = showReasoning, // 档1不露（由 ChatPage 按 DisplayTier 传入）
                    selecting = selecting,
                    checked = message.id in picked,
                    onToggleCheck = { onTogglePick(message.id) },
                    onEnterSelecting = onEnterSelecting,
                    // 长按菜单「朗读」：属于主界面语音，受剥括号开关控制（系统气泡/OCR 不受控）
                    onReadAloud = { msg -> onReadAloud(msg.content) },
                    onRegenerate = { onRegenerate(message.id) },
                    onRetry = { onRetryById(message.id) },
                    onRecall = { onRecall(listOf(message.id)) },
                    onEdit = { editing = it },
                    archived = message.id in archivedIds,
                    contentBottomLimitPx = contentBottomLimitPx,
                    // 列表项动效（md3_animations_kotlin_guide 5.4）：新消息淡入、
                    // 撤回/翻旧页时其余条目平滑位移，不硬跳。key 已在 itemsIndexed 给足。
                    modifier = Modifier.animateItem(
                        fadeInSpec = MD3Motion.smoothSpring(),
                        placementSpec = MD3Motion.smoothSpring(),
                    ),
                )
            }

            if (state.isLoading) {
                item(key = "thinking") {
                    PendingReply(streamingPreview, listState, bubbleAlpha, avatar)
                }
            }

            // 错误卡片跟在最后一条消息之后，随对话一起滚动。
            // 只从 state.error 渲染，不进 messages，因此不会被写入会话历史。
            state.error?.let { message ->
                item(key = "error-bubble") {
                    Box {
                        ErrorBubble(
                            message = message,
                            onDismiss = onDismissError,
                            // 只对这张错误卡对应的发送轮次给重试（source-audit-fixes / MP-S01）
                            onRetry = onRetry.takeIf { state.errorRetryTargetId != null },
                            alpha = bubbleAlpha
                        )
                    }
                }
            }
        }

        if (selecting) {
            androidx.compose.foundation.layout.Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .imePadding()
            ) {
                BatchRecallBar(
                    selectedCount = picked.size,
                    onRecall = {
                        onRecall(picked.toList())
                        onExitSelecting()
                    },
                    onCancel = onExitSelecting
                )
            }
        }

        editing?.let { target ->
            EditMessageDialog(
                original = target,
                onDismiss = { editing = null },
                onSubmit = { content ->
                    editing = null
                    onEditMessage(target.id, content)
                }
            )
        }
    }
}


/**
 * 分隔条：`──── 今天 ────` 样式的淡色短横线 + 居中文案（移植 llz 1.9.0）。
 * 横线用固定短宽度、不铺满整行，视觉更轻。
 */
@Composable
private fun PendingReply(
    previews: kotlinx.coroutines.flow.StateFlow<com.meapet.mobile.chat.ChatService.StreamingDraft?>,
    listState: LazyListState,
    bubbleAlpha: Float,
    avatar: com.meapet.mobile.avatar.AvatarSpec?,
) {
    val draft by previews.collectAsState()
    val current = draft
    // 当前 Compose 版本无 LazyListState.scrollBy/animateScrollBy 扩展；draft 增长时列表
    // 仍由 MessageList 既有的滚动逻辑处理，这里只负责把 draft 渲染成一条临时气泡。
    if (current == null) {
        Box(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            contentAlignment = Alignment.Center,
        ) {
            // MD3 三点波浪加载（md3_animations_kotlin_guide 3.2）：等待首字时给个会动的
            // 呼吸占位，比一行静止文字更像「正在想」。
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                GoogleDotsLoading(
                    dotColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f * bubbleAlpha)
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    text = stringResource(R.string.chat_thinking),
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f * bubbleAlpha),
                )
            }
        }
    } else {
        ChatBubble(
            message = ChatMessage(
                role = com.meapet.mobile.chat.ChatRole.assistant,
                content = current.text,
                id = "preview:${current.turnId}",
                isStreaming = true,
            ),
            alpha = bubbleAlpha,
            avatar = avatar,
            showReasoning = false,
        )
    }
}

@Composable
private fun DividerLabel(text: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) {
        val lineColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
        HorizontalDivider(modifier = Modifier.width(DAY_DIVIDER_LINE_WIDTH), color = lineColor)
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
            modifier = Modifier.padding(horizontal = 10.dp)
        )
        HorizontalDivider(modifier = Modifier.width(DAY_DIVIDER_LINE_WIDTH), color = lineColor)
    }
}

/** 分隔条两侧横线固定长度（短横线，不铺满整行）。 */
private val DAY_DIVIDER_LINE_WIDTH = 50.dp

/**
 * 按天分隔条文案：相邻两条消息跨自然日（设备本地时区）时返回文案，同一天返回 null。
 * 纯函数（zone 可注入）便于 JVM 单测，不依赖 Android。
 *
 * @param previousTs 上一条可见消息时间戳；null（列表首条）时总是给出当天文案
 */
internal fun dayDividerLabel(
    previousTs: Long?,
    currentTs: Long,
    zone: ZoneId = ZoneId.systemDefault(),
): String? {
    val current = Instant.ofEpochMilli(currentTs).atZone(zone).toLocalDate()
    if (previousTs != null) {
        val previous = Instant.ofEpochMilli(previousTs).atZone(zone).toLocalDate()
        if (previous == current) return null
    }
    val today = LocalDate.now(zone)
    return when {
        current == today -> "今天"
        current == today.minusDays(1) -> "昨天"
        current.year == today.year -> "${current.monthValue}月${current.dayOfMonth}日"
        else -> "${current.year}年${current.monthValue}月${current.dayOfMonth}日"
    }
}
