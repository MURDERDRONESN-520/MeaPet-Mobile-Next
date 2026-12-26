/*
 * Copyright (c) 2026 llz121517
 * Copyright (c) 2026 FlexiAtom
 * Copyright (c) 2026 furina315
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

package com.meapet.mobile.ui.screen.settings

import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.meapet.mobile.R
import com.meapet.mobile.ui.component.AppSnackbarHost
import com.meapet.mobile.ui.component.LegalDocumentContent
import com.meapet.mobile.ui.component.UndoSnackbarEffect
import com.meapet.mobile.ui.component.PrivacyPolicyContent
import com.meapet.mobile.ui.theme.findPreset
import com.meapet.mobile.ui.theme.isDarkTheme
import com.meapet.mobile.viewmodel.BackupViewModel
import com.meapet.mobile.viewmodel.SettingsUiState
import com.meapet.mobile.viewmodel.SettingsUndo
import com.meapet.mobile.viewmodel.SettingsViewModel

/**
 * 设置页的二级页面。
 *
 * [ROOT] 是入口列表，其余各项对应一个功能域子页。枚举顺序即列表顺序，也被
 * [AnimatedContent] 用来判断进入/返回方向，故 [POLICY] 须排在 [ABOUT] 之后。
 *
 * 标题携资源 id 而非明文：文案进 strings.xml（i18n L3），composable 里用
 * `stringResource(page.titleRes)` 取。
 */
internal enum class SettingsPage(@StringRes val titleRes: Int) {
    ROOT(R.string.settings_page_root),
    PROVIDER(R.string.settings_page_provider),
    // MCP（远程工具服务器）：配置 + 状态（2026-12-13）
    MCP(R.string.settings_page_mcp),
    // 小工具（dlc-as-plain-import 收口，人裁 2026-12-15）：五项小工具的功能开关 + 整屏翻译子项
    TOOLS(R.string.settings_page_tools),
    CHAT(R.string.settings_page_chat),
    // 开场白独立成页（daily-opening-story，人裁 2026-12-03）：开关 + RSS 订阅源增删
    DAILY_OPENING(R.string.settings_page_daily_opening),
    APPEARANCE(R.string.settings_page_appearance),
    AVATAR(R.string.settings_page_avatar),
    VOICE(R.string.settings_page_voice),
    // 音乐（music-player）：后台播放的两把开关（自动关音乐＝总闸，UI 落设置页，人裁 2026-12-23T00:30:16）
    MUSIC(R.string.settings_page_music),
    SCREEN_RECOGNITION(R.string.settings_page_screen_recognition),
    SCREEN_RECOGNITION_BLACKLIST(R.string.settings_page_blacklist),
    DATA(R.string.settings_page_data),
    LOCATION(R.string.settings_page_location),
    ABOUT(R.string.settings_page_about),
    POLICY(R.string.settings_page_policy),
    LICENSE_DOC(R.string.settings_page_license_doc),
    NOTICE_DOC(R.string.settings_page_notice_doc),
    DEVELOPER(R.string.settings_page_developer),
}

/**
 * 各子页的返回父页：黑名单回「识屏」，隐私政策与两份许可文本都回「关于」，其余子页回入口列表。
 * 系统返回键与顶栏返回箭头都走这里，避免两处各写一套 when。
 */
private val SettingsPage.parent: SettingsPage
    get() = when (this) {
        SettingsPage.SCREEN_RECOGNITION_BLACKLIST -> SettingsPage.SCREEN_RECOGNITION
        SettingsPage.AVATAR -> SettingsPage.APPEARANCE
        SettingsPage.POLICY, SettingsPage.LICENSE_DOC, SettingsPage.NOTICE_DOC -> SettingsPage.ABOUT
        else -> SettingsPage.ROOT
    }

/**
 * 设置页面：入口列表 + 若干二级子页。
 *
 * 根页只列功能域入口，设置项都在子页里，避免所有分组堆在同一个滚动列表。
 * 隐私政策全文是「关于」再往里一层的子页，整棵导航子树由本函数持有，
 * 因此从政策页返回能回到「关于」而不是弹回根页。
 *
 * 各子页的 Section 在同包的 `*Settings.kt`，公共件在 `SettingsCommon.kt`。
 *
 * 「数据与备份」自带两个 ViewModel：[BackupViewModel] 管导入导出，
 * [com.meapet.mobile.viewmodel.AtRestSecurityViewModel] 管常驻加密那一节。它们只读 container
 * 上的存储对象，不掺进 SettingsViewModel 的状态流——两边同时改一条设置项会互相覆盖读到的值。
 *
 * @param onBack 从根页返回（退出设置）
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SettingsScreen(
    /** 指定要直接打开的二级页（null = 正常从根页进）。 */
    requestedPage: SettingsPage? = null,
    onBack: () -> Unit,
    settingsViewModel: SettingsViewModel = viewModel(),
    backupViewModel: BackupViewModel = viewModel(),
    securityViewModel: com.meapet.mobile.viewmodel.AtRestSecurityViewModel = viewModel(),
    mcpViewModel: com.meapet.mobile.viewmodel.McpViewModel = viewModel()
) {
    val state by settingsViewModel.state.collectAsState()

    // 深色与否跟随应用内主题设置（与页面整体配色取值一致），仅"跟随系统"时看系统
    val darkTheme = isDarkTheme(state.themeMode)

    // 指定落地页时**直接从那页起手**：否则要先闪一下根页再滑进目标页，看着像卡了一下
    // rememberSaveable：语言切换（<33 的 recreate）等配置重建后留在原子页
    var page by rememberSaveable { mutableStateOf(requestedPage ?: SettingsPage.ROOT) }

    // 中途改要落地页（如已经在设置里）
    LaunchedEffect(requestedPage) {
        if (requestedPage != null) page = requestedPage
    }

    // 设置页的 Snackbar 宿主：供「可撤销操作」的撤销条使用。
    // 提到 Scaffold 层，子页切换（AnimatedContent 重建）时撤销条不会丢。
    val snackbarHostState = remember { SnackbarHostState() }

    // 本地编辑状态（进入设置时取一次已存值，失焦/离开设置时才写回）。
    // 提到根页持有，这样在子页之间来回切不会丢掉正在编辑的内容。
    val local = rememberSettingsLocalState(state, settingsViewModel)

    // ── 可撤销操作的撤销条 ──
    // 快照与到期定时器都在 SettingsViewModel 里：转屏、切子页都不影响窗口，
    // 本页只负责把 pendingUndo 画成带倒计时的 Snackbar。
    UndoSnackbarEffect(
        pending = state.pendingUndo,
        hostState = snackbarHostState,
        onUndo = { undo ->
            settingsViewModel.undoPending()
            // 文本框是本地编辑态、不跟随 DataStore 流，撤销后要手动同步回原值
            if (undo is SettingsUndo.ResetPrompt) local.updateSystemPrompt(undo.previousPrompt)
        }
    )

    // 离开整个设置页时兜底保存（焦点还留在输入框内的场景）
    DisposableEffect(Unit) {
        onDispose { local.persist(settingsViewModel) }
    }

    // 外部变更（备份导入等）把设置整批替换时，同步进未编辑字段；
    // 用户正在编辑的字段（dirty）保持不动，避免失焦写回把导入结果冲掉（llz 2faf81d）。
    LaunchedEffect(
        state.apiKey, state.apiUrl, state.model, state.systemPrompt,
        state.contextWindowTokens, state.screenVisionModel,
        state.webSearchCustomEndpoint
    ) {
        local.syncFrom(
            state = state,
            anySearchKey = settingsViewModel.currentWebSearchAnySearchKey(),
            customKey = settingsViewModel.currentWebSearchCustomKey(),
        )
    }

    // 离开关于页时清掉手动检测更新的结果文案，避免下次进入还残留着上次的回执
    LaunchedEffect(page) {
        if (page != SettingsPage.ABOUT) settingsViewModel.dismissUpdateMessage()
        // 同理：离开开场白页清掉订阅源校验报错
        if (page != SettingsPage.DAILY_OPENING) settingsViewModel.dismissDailyOpeningRssMessage()
    }

    // 子页优先拦截返回：政策页回"关于"、黑名单页回"识屏"，其余子页回入口列表。
    // 根页时本 handler 关闭，交给 ChatScreen 那层的 BackHandler 退出设置
    // （内层优先，见 Compose BackHandler 语义）。
    BackHandler(enabled = page != SettingsPage.ROOT) {
        page = page.parent
    }

    // 滚动联动：内容滚动时顶栏容器色从 surface 平滑过渡到 surfaceContainer（M3 指南 3.1）。
    val scrollBehavior = TopAppBarDefaults.pinnedScrollBehavior()

    // 外层全屏 Box：供全屏层（FAB 等）使用
    Box(Modifier.fillMaxSize()) {
    Scaffold(
        // 让整页躲开软键盘：内容区与 snackbar 槽位都会随之收窄，
        // 撤销条因此落在键盘上方（见 AppSnackbarHost 的说明）
        modifier = Modifier
            .imePadding()
            .nestedScroll(scrollBehavior.nestedScrollConnection),
        snackbarHost = { AppSnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = stringResource(page.titleRes),
                        style = MaterialTheme.typography.titleLarge
                    )
                },
                navigationIcon = {
                    IconButton(
                        modifier = Modifier,
                        onClick = {
                            if (page == SettingsPage.ROOT) {
                                onBack()
                            } else {
                                page = page.parent
                            }
                        }
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.settings_cd_back)
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface,
                    scrolledContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                    titleContentColor = MaterialTheme.colorScheme.onSurface
                ),
                scrollBehavior = scrollBehavior
            )
        }
    ) { padding ->
        // 外层 Box **不吃** Scaffold 的 padding——那是内容 Column 的事；
        // 外层只负责给 FAB 一个全屏坐标系。padding 套两遍会把整页内容再顶下去一截
        // （人 2026-11-15 报「所有选项被整体下移」，根因就是它）
        Box(Modifier.fillMaxSize()) {
        AnimatedContent(
            targetState = page,
            transitionSpec = {
                // Shared Axis X（M3 指南 6.3）：进入深层从右滑入，返回从左滑入；
                // 320ms FastOutSlowIn + 1/4 位移 + 淡入淡出，方向感明确又不生硬。
                val forward = targetState.ordinal > initialState.ordinal
                val enterSpec = tween<androidx.compose.ui.unit.IntOffset>(
                    durationMillis = 320,
                    easing = FastOutSlowInEasing
                )
                val exitSpec = tween<androidx.compose.ui.unit.IntOffset>(
                    durationMillis = 320,
                    easing = FastOutSlowInEasing
                )
                if (forward) {
                    (slideInHorizontally(animationSpec = enterSpec) { w -> w / 4 } +
                        fadeIn(animationSpec = tween(250)))
                        .togetherWith(
                            slideOutHorizontally(animationSpec = exitSpec) { w -> -w / 4 } +
                                fadeOut(animationSpec = tween(200))
                        )
                } else {
                    (slideInHorizontally(animationSpec = enterSpec) { w -> -w / 4 } +
                        fadeIn(animationSpec = tween(250)))
                        .togetherWith(
                            slideOutHorizontally(animationSpec = exitSpec) { w -> w / 4 } +
                                fadeOut(animationSpec = tween(200))
                        )
                }
            },
            label = "settingsPageTransition"
        ) { current ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp)
            ) {
                when (current) {
                    SettingsPage.ROOT -> RootPage(state = state, onNavigate = { page = it })

                    SettingsPage.PROVIDER -> {
                        // multi-provider：供应商页取代原单份 ApiConfig/ModelParams（两套 UI 共享 ProviderStore 内核）
                        SettingsCard { ProviderPage(settingsViewModel, local, darkTheme) }
                        SettingsCard {
                            com.meapet.mobile.ui.screen.settings.WebSearchSection(
                                state, settingsViewModel, local, darkTheme
                            )
                        }
                    }

                    SettingsPage.MCP -> {
                        val mcpState by mcpViewModel.state.collectAsState()
                        SettingsCard { McpSection(mcpState, mcpViewModel) }
                    }

                    SettingsPage.TOOLS -> ToolboxPage(state, settingsViewModel, darkTheme)

                    SettingsPage.CHAT -> {
                        Box(Modifier.fillMaxWidth()) {
                            SettingsCard { SystemPromptSection(settingsViewModel, local) }
                        }
                        // 语音识别落对话页（人裁 2026-12-15「ASR 应该归到对话」）：它做的是对话的输入
                        // ——按住说话把话送进对话，模型导入面与开关就该和对话设置在同一页
                        SettingsCard { AsrSection(state, settingsViewModel, darkTheme) }
                        // 日记生成开关（unified-ack-gates：AckGate.DIARY 的 enabled 真值）
                        SettingsCard { DiaryGenerationSection(state, settingsViewModel, darkTheme) }
                        // #7 棋风与提示词同页可改（都属 Mea 性格）
                        SettingsCard { GomokuStyleSection(state, settingsViewModel) }
                        // 语义嵌入落对话页（dlc-as-plain-import 步 5，新做）：它服务的检索发生在对话，
                        // 模型导入面与开关就该在这一页；关或模型不在 ⇒ 端侧 dense 腿与回填都不跑
                        SettingsCard { EmbeddingSection(state, settingsViewModel, darkTheme) }
                        // 「图像通道」整坨落对话页（image-channel-card-move-to-chat，人裁 2026-12-20）：
                        // 载体裁定后这一坨三条通道全部喂对话——云端两枝判的是聊天模型的识图能力，
                        // 本地枝同时管聊天附件看图（判归属用同 ASR/嵌入的口径：模型导入面与开关和它服务的设置同页）。
                        // OCR 格随本地识图绑定同搬（人裁 2026-12-20②「OCR 和 VLM 一起」），不留在识屏页。
                        SettingsCard { ScreenImageChannelCard(state, settingsViewModel, local, darkTheme) }
                        // pet-keepalive K2（第十九层 20:17:35）：常驻「电池优化」可后补入口——
                        // 豁免非前提，拒绝即止不再劝；无豁免走低频降级且观测显式
                        SettingsCard { BatteryOptimizationSection() }
                    }

                    // 五卡卡序（人 2026-11-15 裁）：壁纸与背景 → 形象 → 悬浮窗窗口 →
                    // 桌宠外观 → 主题。标题一律卡内左上角黑灰字（SettingsCard 出）。
                    // 开场白页两卡（daily-opening-story）：开关卡 + RSS 订阅源卡。
                    // 介绍归统一知情页那条告知，开关行只给状态提示（人 2026-11-15 裁）
                    SettingsPage.DAILY_OPENING -> {
                        SettingsCard { DailyOpeningSection(state, settingsViewModel, darkTheme) }
                        SettingsCard { RssFeedsSection(state, settingsViewModel) }
                    }

                    SettingsPage.APPEARANCE -> {
                        Box(Modifier.fillMaxWidth()) {
                            SettingsCard(title = stringResource(R.string.settings_section_wallpaper)) {
                                BackgroundWallpaperSection(state, settingsViewModel, darkTheme)
                            }
                        }
                        Box(Modifier.fillMaxWidth()) {
                            SettingsCard(title = stringResource(R.string.settings_section_form)) {
                                PetFormSection(state, settingsViewModel)
                            }
                        }
                        SettingsCard(title = stringResource(R.string.settings_section_overlay)) {
                            OverlayWindowSection(state, settingsViewModel, darkTheme)
                        }
                        // 头像仍单开一页（两档 + 选图 + 裁剪，塞这一卡会撑太长），入口并进桌宠外观卡
                        SettingsCard(title = stringResource(R.string.settings_section_pet_appearance)) {
                            PetNameSection(state, settingsViewModel)
                            Spacer(Modifier.height(8.dp))
                            NavRow(stringResource(R.string.settings_nav_avatar), onClick = { page = SettingsPage.AVATAR })
                        }
                        SettingsCard(title = stringResource(R.string.settings_section_theme)) {
                            ThemeSection(state, settingsViewModel, darkTheme)
                        }
                    }

                    SettingsPage.AVATAR -> {
                        SettingsCard { AvatarSection(state, settingsViewModel, darkTheme) }
                    }

                    SettingsPage.VOICE -> {
                        SettingsCard { TtsSection(state, settingsViewModel, darkTheme) }
                        // 语音识别不再落本页：人裁 2026-12-15「ASR 应该归到对话」——它服务的是对话输入
                        // （按住说话把话送进对话），模型导入面与开关随之搬到对话页（见 SettingsPage.CHAT）
                        // 整屏翻译不再落本页：人裁 2026-12-15 它是「小工具」这一家的子项，
                        // 模型卡 + 开关 + 目标语言整区随小工具页走（见 SettingsPage.TOOLS）
                        // 取诗两张卡放一起：这两格是一件事的两条线。
                        // 必须套 Column——Box 会把两个子节点叠在同一处画，
                        // 于是「任意关键词」压在「古诗词」上、两行标签互相穿字（2026-11-05 真机截屏所见）。
                        Box(Modifier.fillMaxWidth()) {
                            Column {
                                SettingsCard { ClickPoetrySection(state, settingsViewModel, darkTheme) }
                                SettingsCard { ClickPoetrySearchSection(state, settingsViewModel, darkTheme) }
                            }
                        }
                    }

                    SettingsPage.DATA -> {
                        Box(Modifier.fillMaxWidth()) {
                            SettingsCard { AtRestSecuritySection(securityViewModel, darkTheme) }
                        }
                        Box(Modifier.fillMaxWidth()) {
                            SettingsCard { DataSection(backupViewModel) }
                        }
                        // 数据管理独立成卡（人 2026-12-05 裁）：清除与导出导入方向相反，
                        // 同卡混排会被读成「导出的一部分」
                        SettingsCard { DataManagementSection(backupViewModel) }
                    }

                    SettingsPage.LOCATION -> {
                        SettingsCard { LocationSection(state, settingsViewModel) }
                    }

                    SettingsPage.MUSIC -> {
                        SettingsCard { MusicSection(state, settingsViewModel, darkTheme) }
                    }

                    SettingsPage.SCREEN_RECOGNITION -> {
                        // 三张卡（原四块四卡，人 2026-11-06 裁「别把后面几块看起来做成总开关的子项」；
                        // 「图像通道」卡随载体裁定整体搬去对话页，见 SettingsPage.CHAT——卡少一不违该裁定的对象）：
                        SettingsCard {
                            ScreenRecognitionMasterCard(state, settingsViewModel, darkTheme)
                        }
                        SettingsCard {
                            ScreenAutoTriggerCard(state, settingsViewModel, darkTheme)
                        }
                        SettingsCard {
                            ScreenBlacklistCard(state) { page = SettingsPage.SCREEN_RECOGNITION_BLACKLIST }
                        }
                    }

                    // 黑名单页自带应用清单滚动，不再套卡片
                    SettingsPage.SCREEN_RECOGNITION_BLACKLIST -> {
                        ScreenBlacklistPage(state = state, viewModel = settingsViewModel)
                    }

                    // DLC 页已随 dlc-as-plain-import 步 7 删除：五家模型的导入面各自落在
                    // 它服务的那一页（识屏 / 语音 / 对话），小工具五项内置恒在

                    SettingsPage.ABOUT -> {
                        SettingsCard { AppInfoSection(settingsViewModel) }
                        SettingsCard { UpdateSection(state, settingsViewModel, darkTheme) }
                        SettingsCard {
                            PrivacySection(
                                onOpenPrivacyPolicy = { page = SettingsPage.POLICY }
                            )
                        }
                        SettingsCard {
                            LegalDocsSection(
                                onOpenLicense = { page = SettingsPage.LICENSE_DOC },
                                onOpenNotice = { page = SettingsPage.NOTICE_DOC }
                            )
                        }
                        SettingsCard { AttributionSection() }
                    }

                    // 政策全文不套卡片：长文本直接铺开更好读
                    SettingsPage.POLICY -> PrivacyPolicyContent()

                    // 许可文本同理：全文铺开，可长按选中复制
                    SettingsPage.LICENSE_DOC -> LegalDocumentContent(
                        // 双许可：根 LICENSE 是 Apache-2.0（仅 FlexiAtom 文件），
                        // LICENSES/MIT.txt 是含他人贡献文件的 MIT——两份都要让用户能读到。
                        assetPaths = listOf("legal/LICENSE", "legal/LICENSES/MIT.txt"),
                        intro = stringResource(R.string.settings_license_intro)
                    )

                    SettingsPage.NOTICE_DOC -> LegalDocumentContent(
                        assetPaths = listOf("legal/NOTICE.md"),
                        intro = stringResource(R.string.settings_notice_intro),
                        markdown = true
                    )

                    SettingsPage.DEVELOPER -> {
                        SettingsCard { DeveloperSection(state, settingsViewModel) }
                    }
                }

                // DLC 页已随 dlc-as-plain-import 步 7 删除，不再有悬浮导入按钮；底部留白回到常规值。
                Spacer(Modifier.height(24.dp))
            }
        }

        }
    }

    }
}

/** 入口列表：六个功能域，每项显示当前状态摘要。 */
@Composable
private fun RootPage(
    state: SettingsUiState,
    onNavigate: (SettingsPage) -> Unit
) {
    val entries = buildList {
        add(
            SettingsEntry(
                page = SettingsPage.PROVIDER,
                iconRes = R.drawable.ic_settings_provider,
                summary = if (state.model.isBlank()) stringResource(R.string.settings_summary_model_unset)
                          else state.model
            )
        )
        add(
            SettingsEntry(
                page = SettingsPage.MCP,
                // 图标从「借扳手」改为 API 插头：小工具页立起来之后扳手有了正主，
                // MCP 是外部工具服务器、语义上就是接外部 API
                iconRes = R.drawable.ic_settings_api,
                summary = if (state.mcpServerCount == 0) stringResource(R.string.settings_summary_mcp_none)
                          else stringResource(R.string.settings_summary_mcp_count, state.mcpServerCount)
            )
        )
        add(
            SettingsEntry(
                page = SettingsPage.TOOLS,
                iconRes = R.drawable.ic_toolbox,
                summary = if (state.toolboxEnabled) stringResource(R.string.settings_summary_tools_on)
                          else stringResource(R.string.settings_summary_tools_off)
            )
        )
        add(
            SettingsEntry(
                page = SettingsPage.CHAT,
                iconRes = R.drawable.ic_settings_chat,
                summary = stringResource(R.string.settings_summary_chat_simple)
            )
        )
        add(
            SettingsEntry(
                page = SettingsPage.DAILY_OPENING,
                // 图标借「记忆」那枚（与日记同属 Mea 的每日叙事）；仓里无开场白形状资源，
                // 真做图标属外观债，不塞进这一刀
                iconRes = R.drawable.ic_settings_memory,
                summary = if (state.dailyOpeningEnabled) stringResource(R.string.settings_summary_daily_opening_on)
                          else stringResource(R.string.settings_summary_daily_opening_off)
            )
        )
        add(
            SettingsEntry(
                page = SettingsPage.APPEARANCE,
                iconRes = R.drawable.ic_settings_appearance,
                summary = appearanceSummary(state)
            )
        )
        add(
            SettingsEntry(
                page = SettingsPage.VOICE,
                iconRes = R.drawable.ic_settings_voice,
                summary = if (state.ttsMainEnabled || state.ttsOverlayEnabled) stringResource(R.string.settings_summary_voice_on)
                          else stringResource(R.string.settings_summary_voice_off)
            )
        )
        add(
            SettingsEntry(
                page = SettingsPage.MUSIC,
                iconRes = R.drawable.ic_menu_music,
                summary = stringResource(musicSummaryRes(state.musicAutoStopOnExit))
            )
        )
        add(
            SettingsEntry(
                page = SettingsPage.SCREEN_RECOGNITION,
                iconRes = R.drawable.ic_settings_screen,
                summary = if (state.screenRecEnabled) stringResource(R.string.settings_summary_screen_on)
                          else stringResource(R.string.settings_summary_screen_off)
            )
        )
        add(
            SettingsEntry(
                page = SettingsPage.DATA,
                iconRes = R.drawable.ic_settings_data,
                summary = stringResource(R.string.settings_summary_data)
            )
        )
        add(
            SettingsEntry(
                page = SettingsPage.LOCATION,
                iconRes = R.drawable.ic_settings_location,
                summary = if (state.regionCode.isBlank()) stringResource(R.string.settings_summary_location_unset)
                          else stringResource(R.string.settings_summary_location)
            )
        )
        add(
            SettingsEntry(
                page = SettingsPage.ABOUT,
                iconRes = R.drawable.ic_settings_about,
                summary = if (state.appVersion.isBlank()) stringResource(R.string.settings_summary_about_no_version)
                          else stringResource(R.string.settings_summary_about_version, state.appVersion)
            )
        )
        // 开发者选项：关于页连点 5 下版本号解锁后才出现在入口列表
        if (state.developerModeEnabled) {
            add(
                SettingsEntry(
                    page = SettingsPage.DEVELOPER,
                    iconRes = R.drawable.ic_settings_about,
                    summary = stringResource(R.string.settings_summary_developer, state.clickPoetryProbability)
                )
            )
        }
    }

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 12.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        contentColor = MaterialTheme.colorScheme.onSurface,
        shape = MaterialTheme.shapes.large,
        tonalElevation = 0.dp,
        border = BorderStroke(
            width = 1.dp,
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = ALPHA_DIVIDER)
        )
    ) {
        Column(Modifier.fillMaxWidth()) {
            entries.forEachIndexed { index, entry ->
                SettingsEntryRow(entry = entry, onClick = { onNavigate(entry.page) })
                if (index != entries.lastIndex) {
                    HorizontalDivider(
                        modifier = Modifier.padding(start = 72.dp),
                        color = MaterialTheme.colorScheme.outlineVariant
                            .copy(alpha = ALPHA_DIVIDER)
                    )
                }
            }
        }
    }
}

/** 入口列表的一行数据。 */
private data class SettingsEntry(    val page: SettingsPage,
    val iconRes: Int,
    val summary: String,
)

/** 入口行：MD3 ListItem（色调容器图标 + 标题 + 摘要 + 右侧箭头）。 */
@Composable
private fun SettingsEntryRow(
    entry: SettingsEntry,
    onClick: () -> Unit
) {
    // 微交互（M3 指南 7.1）：按压时轻微收缩 + 弹簧回弹，保留系统涟漪。
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.98f else 1f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMedium
        ),
        label = "settingsRowScale"
    )
    val indication = LocalIndication.current
    ListItem(
        modifier = Modifier
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clickable(
                interactionSource = interactionSource,
                indication = indication,
                onClick = onClick
            ),
        // 容器透明，露出外层卡片的表面容器色（否则 ListItem 会盖上不透明 surface）
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        leadingContent = {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primaryContainer),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    painter = painterResource(entry.iconRes),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.size(22.dp)
                )
            }
        },
        headlineContent = {
            Text(
                text = stringResource(entry.page.titleRes),
                style = MaterialTheme.typography.titleMedium
            )
        },
        supportingContent = {
            Text(
                text = entry.summary,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
                    .copy(alpha = ALPHA_FAINT_TEXT)
            )
        },
        trailingContent = {
            Icon(
                painter = painterResource(R.drawable.ic_chevron_right),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant
                    .copy(alpha = ALPHA_MUTED_TEXT),
                modifier = Modifier.size(20.dp)
            )
        }
    )
}

/** 外观入口摘要：主题模式 + 配色来源。 */
@Composable
private fun appearanceSummary(state: SettingsUiState): String {
    val mode = when (state.themeMode) {
        "light" -> stringResource(R.string.settings_theme_mode_light)
        "dark" -> stringResource(R.string.settings_theme_mode_dark)
        else -> stringResource(R.string.app_language_follow_system)
    }
    val color = if (state.enableDynamicColor) stringResource(R.string.settings_dynamic_color_label)
                else stringResource(findPreset(state.colorPreset).nameRes)
    return stringResource(R.string.settings_appearance_summary, mode, color)
}
