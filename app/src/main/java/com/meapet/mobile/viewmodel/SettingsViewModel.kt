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

package com.meapet.mobile.viewmodel

import android.app.Application
import android.app.Activity
import android.os.Build
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.meapet.mobile.R
import com.meapet.mobile.live2d.PetImportInspector
import com.meapet.mobile.live2d.PetImportKind
import com.meapet.mobile.client.OpenAiCompatibleClient
import com.meapet.mobile.client.exception.ApiException
import com.meapet.mobile.client.model.ApiResponse
import com.meapet.mobile.core.AppInfo
import com.meapet.mobile.core.UndoableAction
import com.meapet.mobile.core.undoWindowMs
import com.meapet.mobile.app.MeaPetApplication
import com.meapet.mobile.settings.SettingsKeys
import com.meapet.mobile.settings.SettingsManager
import com.meapet.mobile.ui.i18n.AppLocales
import com.meapet.mobile.tts.model.TtsModelManager
import com.meapet.mobile.tts.model.TtsModelState
import com.meapet.mobile.backup.SettingsWhitelist
import com.meapet.mobile.screen.ScreenRecognitionAccess
import com.meapet.mobile.screen.cloudFlagsAfterLocalOn
import com.meapet.mobile.screen.localVisionAfterCloudOn
import com.meapet.mobile.screen.VisionProbe
import com.meapet.mobile.screen.VisionProbeOutcome
import com.meapet.mobile.vision.ocr.PpOcrModelManager
import com.meapet.mobile.vision.ocr.PpOcrModelState
import com.meapet.mobile.vision.engine.SmolVlmModelManager
import com.meapet.mobile.vision.engine.SmolVlmModelState
import com.meapet.mobile.update.UpdateCheckResult
import com.meapet.mobile.update.UpdateChecker
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Job
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 设置界面 ViewModel。
 *
 * @property apiKey API Key
 * @property apiUrl 完整 API 根地址（含版本路径，如 `/v1`、`/v4`）
 * @property model 模型名
 * @property availableModels 从 API 拉取的模型 id 列表
 * @property isLoadingModels 是否正在拉取模型列表
 * @property modelsError 拉取失败时的错误信息
 */
data class SettingsUiState(
    val apiKey: String = "",
    val apiKeyMasked: String = "",
    val apiUrl: String = SettingsKeys.Defaults.API_URL,
    val model: String = SettingsKeys.Defaults.MODEL,
    val temperature: Double = SettingsKeys.Defaults.TEMPERATURE,
    val maxTokens: Int = SettingsKeys.Defaults.MAX_TOKENS,
    /** 模型上下文窗口（token）。上下文预算由它算，见 `ContextBudget`。 */
    val contextWindowTokens: Int = SettingsKeys.Defaults.CONTEXT_WINDOW_TOKENS,
    /** 上一格填错时的拒绝理由（已解析成文案）。null = 没有错误。 */
    val contextWindowError: String? = null,
    val systemPrompt: String = com.meapet.mobile.i18n.PersonaTexts.DEFAULTS.getValue(
        com.meapet.mobile.i18n.AiLanguage.ZH
    ),
    val enableMemory: Boolean = SettingsKeys.Defaults.ENABLE_MEMORY,
    /** 记事本模式（AUTO/READONLY/OFF），三档各自独立行为。 */
    val memoryMode: com.meapet.mobile.config.MemoryMode = com.meapet.mobile.config.MemoryMode.DEFAULT,
    /** 小游戏 AI 难度档位（0快/1中/2慢）。 */
    val gameAiPace: Int = SettingsKeys.Defaults.GAME_AI_PACE,
    /** 五子棋棋风（与提示词同页可改）。 */
    val gomokuStyle: com.meapet.mobile.game.GomokuStyle = com.meapet.mobile.game.GomokuStyle.DEFENSIVE,
    /** 围棋路数档位（9/13/19），对局页顶栏可切换。 */
    val goBoardSize: Int = SettingsKeys.Defaults.GO_BOARD_SIZE,
    /** 联网搜索档位（四档滑条：off/deepseek/anysearch/custom，默认 off）。 */
    val webSearchProvider: com.meapet.mobile.config.WebSearchProviderId =
        com.meapet.mobile.config.WebSearchProviderId.OFF,
    /** 自定义档（纯搜索服务）配置。 */
    val webSearchCustomProtocol: com.meapet.mobile.config.WebSearchProtocol =
        com.meapet.mobile.config.WebSearchProtocol.OPENAI,
    val webSearchCustomEndpoint: String = "",
    val enableAutoSummary: Boolean = SettingsKeys.Defaults.ENABLE_AUTO_SUMMARY,
    val summaryInterval: Int = SettingsKeys.Defaults.SUMMARY_INTERVAL,
    val themeMode: String = SettingsKeys.Defaults.THEME_MODE,
    /** 应用语言（"system" | "zh-CN" | "en-US" | "ja-JP"）。33+ 真值在系统 per-app locale。 */
    val appLanguage: String = SettingsKeys.Defaults.APP_LANGUAGE,
    val enableDynamicColor: Boolean = SettingsKeys.Defaults.ENABLE_DYNAMIC_COLOR,
    val colorPreset: String = SettingsKeys.Defaults.COLOR_PRESET,
    val appVersion: String = "",
    val availableModels: List<String> = emptyList(),
    val isLoadingModels: Boolean = false,
    val modelsError: String? = null,
    // ── TTS 语音 ──
    val ttsMainEnabled: Boolean = SettingsKeys.Defaults.TTS_MAIN_ENABLED,
    val ttsOverlayEnabled: Boolean = SettingsKeys.Defaults.TTS_OVERLAY_ENABLED,
    val ttsLengthScale: Double = SettingsKeys.Defaults.TTS_LENGTH_SCALE,
    /** 打开日记详情自动朗读（默认关）。 */
    val ttsDiaryAutoRead: Boolean = SettingsKeys.Defaults.TTS_DIARY_AUTO_READ,
    /** 朗读时跳过中英文小括号内容（默认关）。 */
    val ttsSkipParentheses: Boolean = SettingsKeys.Defaults.TTS_SKIP_PARENTHESES,
    /** 语音识别结果仅填写不自动发送（默认开）。 */
    val asrOnlyFill: Boolean = SettingsKeys.Defaults.ASR_ONLY_FILL,
    /** 模型下载状态（来自 TtsModelManager.state）。 */
    val ttsModelState: TtsModelState = TtsModelState.NotDownloaded,
    /** 模型下载地址是否已配置（BuildConfig 注入）；未配置时下载入口提示。 */
    val ttsModelUrlConfigured: Boolean = false,
    // ── 界面外观 ──
    val chatBubbleAlpha: Double = SettingsKeys.Defaults.CHAT_BUBBLE_ALPHA,
    /** 斜杠命令预览弹层的底色不透明度。 */
    val slashPreviewAlpha: Double = SettingsKeys.Defaults.SLASH_PREVIEW_ALPHA,
    /**
     * 悬浮窗矩形：比例两边（只取商）、高 dp、立绘高 dp、启用自动。
     * 0 的 ratio/高 = 还没定过，等悬浮窗侧的内容框量测回填。
     */
    val overlayRatioW: Float = SettingsKeys.Defaults.OVERLAY_WIN_RATIO_W,
    val overlayRatioH: Float = SettingsKeys.Defaults.OVERLAY_WIN_RATIO_H,
    val overlayWinHDp: Float = SettingsKeys.Defaults.OVERLAY_WIN_H_DP,
    val overlayArtHDp: Float = SettingsKeys.Defaults.OVERLAY_ART_H_DP,
    val overlayWinAuto: Boolean = SettingsKeys.Defaults.OVERLAY_WIN_AUTO,
    /** 悬浮窗「跟随手指」开关（需 Shizuku 授权；默认开）。 */
    val overlayTouchFollow: Boolean = SettingsKeys.Defaults.OVERLAY_TOUCH_FOLLOW,
    val overlayTouchLocked: Boolean = SettingsKeys.Defaults.OVERLAY_TOUCH_LOCKED,
    /** 在场复活档（self-initiative I7 三档，人裁 2026-12-28；默认 OVERLAY）。 */
    val overlayReviveMode: com.meapet.mobile.keepalive.ReviveMode = com.meapet.mobile.keepalive.ReviveMode.DEFAULT,
    /** 已配置的 MCP 服务器数（根页入口摘要用；详细状态在 MCP 页自己的 ViewModel）。 */
    val mcpServerCount: Int = 0,
    // ── 更新 ──
    val enableAutoUpdateCheck: Boolean = SettingsKeys.Defaults.ENABLE_AUTO_UPDATE_CHECK,
    /** 日记生成是否启用（unified-ack-gates：AckGate.DIARY 的 enabled 真值，设置页开关拨这格）。 */
    val diaryGenerationEnabled: Boolean = SettingsKeys.Defaults.ENABLE_DIARY_GENERATION,
    /** 每日开场白是否启用（daily-opening-story：AckGate.DAILY_OPENING 的 enabled 真值）。 */
    val dailyOpeningEnabled: Boolean = SettingsKeys.Defaults.ENABLE_DAILY_OPENING,
    /** 开场白 RSS 订阅源原文（换行分隔单 String；生效列表见 SettingsManager.getDailyOpeningRssUrls）。 */
    val dailyOpeningRssUrlsRaw: String = SettingsKeys.Defaults.DAILY_OPENING_RSS_URLS,
    /** 添加订阅源被拒的原因文案资源 id（0 = 没有）；一次性，离开开场白页清掉。 */
    val dailyOpeningRssErrorRes: Int = 0,
    // ── 主动说点什么（self-initiative M2，talkNow）──
    /** talkNow 开关（AckGate.TALK_NOW 的 enabled 真值，出厂默认开）。 */
    val talkNowEnabled: Boolean = SettingsKeys.Defaults.TALK_NOW_ENABLED,
    /** talkNow 节拍 x（秒），默认 1800、可调。 */
    val talkNowIntervalSec: Int = SettingsKeys.Defaults.TALK_NOW_INTERVAL_SEC,
    /** talkNow 节拍 P（秒），默认 300、可调。 */
    val talkNowJitterSec: Int = SettingsKeys.Defaults.TALK_NOW_JITTER_SEC,
    /** talkNow AppLaunch 叠用开关（默认开）。 */
    val talkNowOnLaunch: Boolean = SettingsKeys.Defaults.TALK_NOW_ON_LAUNCH,
    /** talkNow 日上限（默认 3、可调）。 */
    val talkNowDailyCap: Int = SettingsKeys.Defaults.TALK_NOW_DAILY_CAP,
    val isCheckingUpdate: Boolean = false,
    val updateMessage: String? = null,
    val updateReleaseUrl: String? = null,
    // ── 点击取诗 ──
    val clickPoetryEnabled: Boolean = SettingsKeys.Defaults.ENABLE_CLICK_POETRY,
    // ── 点击取诗 · 检索线（Tavily 网页检索）──
    val clickPoetrySearchEnabled: Boolean = SettingsKeys.Defaults.ENABLE_CLICK_POETRY_SEARCH,
    /** 关键词表原文（逗号/顿号/换行分隔，设置页直接编辑这一格）。 */
    val clickPoetrySearchKeywordsRaw: String = SettingsKeys.Defaults.CLICK_POETRY_SEARCH_KEYWORDS,
    /** 检索线独立概率（0–100），仅检索线生效时参与掷签。 */
    val clickPoetrySearchProbability: Int = SettingsKeys.Defaults.CLICK_POETRY_SEARCH_PROBABILITY,
    // ── 开发者选项 ──
    /** 开发者选项是否已解锁（关于页连点 5 下版本号）。 */
    val developerModeEnabled: Boolean = SettingsKeys.Defaults.DEVELOPER_MODE_ENABLED,
    /** 开发者选项：把命中框与分区 T 画在主界面上（所见即命中）。 */
    val showTapZones: Boolean = SettingsKeys.Defaults.SHOW_TAP_ZONES,
    /** 单击取诗概率（0–100），仅在点击取诗开启时生效。 */
    val clickPoetryProbability: Int = SettingsKeys.Defaults.CLICK_POETRY_PROBABILITY,
    // ── 背景壁纸 ──
    /** 主界面背景壁纸文件绝对路径（空串 = 默认纯色）。 */
    val wallpaperPath: String = SettingsKeys.Defaults.WALLPAPER_PATH,
    /** 主界面背景壁纸模糊强度（0~1，0 = 不模糊）。 */
    val wallpaperBlur: Double = SettingsKeys.Defaults.WALLPAPER_BLUR,
    // ── 形象（立绘线）──
    /** 当前形象：空 = 内置；`live2d:<id>` = 导入的模型目录。 */
    val petForm: String = SettingsKeys.Defaults.PET_FORM,
    /** 桌宠名（UI 文案专名，关于页/隐私政策占位取值）。 */
    val petName: String = SettingsKeys.Defaults.PET_NAME,
    /** 导入时纹理单边上限；0 = 原画质（不降），默认 2048 是保守档。 */
    val petTextureMaxEdge: Int = SettingsKeys.Defaults.PET_TEXTURE_MAX_EDGE,
    /** 已导入的形象清单。 */
    val petForms: List<com.meapet.mobile.live2d.PetFormStore.Installed> = emptyList(),
    val petImportBusy: Boolean = false,
    /** 去水印派生进行中（与导入分开：两者都要写 `pet/`，但进度文案不同）。 */
    val petWashBusy: Boolean = false,
    /** 导入结果/失败原因（一次性文案，切页后清空）。 */
    val petImportMessage: String? = null,
    /** 渲染侧加载不动当前形象时的说法；null = 一切正常。持续存在直到下次加载成功。 */
    val petFormLoadFailure: String? = null,
    /** 全局摆位偏移（屏幕宽/高的比例，正=右/下）。 */
    val petOffsetX: Float = 0f,
    val petOffsetY: Float = 0f,
    /** **当前形象自己**的缩放。分区 T 的交点恒为矩形中点，没有独立存储（用户 2026-11-03 裁 A）。 */
    val petScale: Float = 1f,
    /**
     * 当前形象的基准校准偏移（屏幕宽/高的比例，pet-hitbox-debt，每形象一份）。
     * 调的是基准矩形（命中/分区/可达带），不是画面——与上面两个全局摆位值是两回事。
     */
    val petCalibX: Float = 0f,
    val petCalibY: Float = 0f,
    /** 主界面内嵌小组件摆位表（消毒后；空 = 没摆任何组件）。 */
    val widgets: List<com.meapet.mobile.widget.WidgetPlacement> = emptyList(),
    /** 首日时间戳（epoch 毫秒；0 = 还没落）。相处组件的唯一数据源。 */
    val firstChatDate: Long = 0L,
    /** 地区编码（空 = 未设置）。地点与天气组件共用。 */
    val regionCode: String = SettingsKeys.Defaults.REGION,
    /** 更新检查的 releases API 地址；空 = 不检查（用户 2026-11-04 裁自填）。 */
    val updateCheckUrl: String = SettingsKeys.Defaults.UPDATE_CHECK_URL,
    /** 是否处于主界面调位态。true 时输入框与三点菜单让位、旁路触摸闸掉。 */
    val petAdjusting: Boolean = false,
    /**
     * 调位态里的「已激活」（用户 2026-11-07 两段式）：进界面只是预备态，
     * 长按 Live2D 成功后才 true——此时才可拖可捏、T 字浮出作信号；
     * 第一个 ❎ 提交并回到预备态，第二个 ❎ 才退出。
     */
    val petAdjustArmed: Boolean = false,
    /**
     * 调位界面里**持有中的组件 id**（人 2026-11-08 口径：持有=长按选中）。
     * 与 petAdjustArmed 互斥——同一时刻只有一个持有目标（Live2D 或某组件），null=谁都没抓。
     */
    val heldWidgetKey: String? = null,
    // ── 识屏 ──
    /** 识屏总开关（默认关——装机不读）。 */
    val screenRecEnabled: Boolean = SettingsKeys.Defaults.SCREEN_RECOGNITION_ENABLED,
    /** 识屏周期自动档触发间隔（秒，x 档），默认 150、可调。 */
    val screenRecIntervalSec: Int = SettingsKeys.Defaults.SCREEN_RECOGNITION_INTERVAL_SEC,
    /** 识屏周期自动档随机偏移上限（秒，P 档），默认 5、可调。 */
    val screenRecJitterSec: Int = SettingsKeys.Defaults.SCREEN_RECOGNITION_JITTER_SEC,
    /** 识屏黑名单包名集合（用户手动排除的应用；绝对不看）。 */
    val screenRecBlacklist: Set<String> = emptySet(),
    /** 黑名单的「包名→显示名」缓存（仅展示用；枚举失败时「已排除」一节靠它显示名字）。 */
    val screenRecBlacklistLabels: Map<String, String> = emptyMap(),
    /** 识屏无障碍服务在系统层是否已启用（决定前台检测是否真的在跑）。 */
    val screenRecServiceEnabled: Boolean = false,
    /** 助手头像整值（空=出厂 M / 一个字素 / `image:<路径>`），口径见 `SettingsKeys.AVATAR`。 */
    val avatar: String = SettingsKeys.Defaults.AVATAR,
    /** 是否显示助手头像。只切显示，[avatar] 的配置关掉也原样保留。 */
    val showAvatar: Boolean = SettingsKeys.Defaults.SHOW_AVATAR,
    /**
     * 正在裁剪的原图（一次性态，不进设置）。图片档导入流程：选图 → 这里挂原图 →
     * 裁剪界面出正方形取块 → 落地成成品后清空。放 UI 态而不是磁盘路径，
     * 是因为裁剪要能立刻画在屏幕上，二次解码只会多一遍 IO。
     */
    val avatarCropSource: android.graphics.Bitmap? = null,
    /**
     * 识屏无障碍服务在本进程**是否真连上了**。与上一格不等价：系统那一格开着而
     * `system_server` 绑不上我们时（每进程 service connection 上限占满），这里就是 false，
     * 而这时说「去系统无障碍里启用」是指责没做错的人。
     */
    val screenRecServiceBound: Boolean = false,
    /** 头像流程的一次性提示（读图失败、保存失败）。用完即清。 */
    val avatarMessage: String? = null,
    /** 图像通道 PP-OCRv4 模型导入状态（来自 PpOcrModelManager.state）。 */
    val ppOcrModelState: PpOcrModelState = PpOcrModelState.NotImported,
    /** 图像通道（OCR）子开关——截屏像素 + 端侧识字；默认关（总开关开也只走文本通道）。 */
    val screenOcrEnabled: Boolean = SettingsKeys.Defaults.SCREEN_OCR_ENABLED,
    /** 启用识图——整屏画面发给模型（像素离开设备）；默认关。 */
    val screenVisionEnabled: Boolean = SettingsKeys.Defaults.SCREEN_VISION_ENABLED,
    /** 聊天模型自身支持识图（探测题结果；为真时「云端识图模型」档置灰）。 */
    val screenVisionChatModel: Boolean = SettingsKeys.Defaults.SCREEN_VISION_CHAT_MODEL,
    /** 云端识图模型名（同构两模型支用；空＝未配置）。 */
    val screenVisionModel: String = SettingsKeys.Defaults.SCREEN_VISION_MODEL,
    /** 云端识图累计失败次数（≥3 熔断转本地）。 */
    val screenVisionFailCount: Int = SettingsKeys.Defaults.SCREEN_VISION_FAIL_COUNT,
    /** 识图能力探测进行中。 */
    val visionProbeRunning: Boolean = false,
    /** 探测结果提示（一次一句话，下次探测前清空）。 */
    val visionProbeMessage: String? = null,
    /** 勾选「用单独的识图模型」（两模型支的唯一开关）。 */
    val screenVisionTwoModel: Boolean = SettingsKeys.Defaults.SCREEN_VISION_TWO_MODEL,
    /** 周期自动触发开关（默认关）。 */
    val screenAutoTriggerEnabled: Boolean = SettingsKeys.Defaults.SCREEN_AUTO_TRIGGER_ENABLED,
    /** 本地识图子开关（端侧 SmolVLM2；默认关）。 */
    val screenLocalVisionEnabled: Boolean = SettingsKeys.Defaults.SCREEN_LOCAL_VISION_ENABLED,
    /** 本地识图模型导入状态。 */
    val smolVlmModelState: SmolVlmModelState = SmolVlmModelState.NotImported,
    /** 语义嵌入模型导入状态（DLC 包；检索 dense 腿的底座）。 */
    val embeddingModelState: com.meapet.mobile.knowledge.embedding.EmbeddingModelState =
        com.meapet.mobile.knowledge.embedding.EmbeddingModelState.NotImported,
    /** 语义嵌入功能开关：检索语义路走不走端侧 dense 腿（显式值优先，无记录默认开）。 */
    val embeddingEnabled: Boolean = SettingsKeys.Defaults.EMBEDDING_ENABLED,
    /** 端侧语音识别导入状态。 */
    val asrModelState: com.meapet.mobile.asr.AsrModelState =
        com.meapet.mobile.asr.AsrModelState.NotImported,
    /** 端侧语音识别功能开关（默认开）。只管用不用，界面显隐由模型状态决定。 */
    val asrMainEnabled: Boolean = SettingsKeys.Defaults.ASR_MAIN_ENABLED,
    /** 端侧翻译导入状态。 */
    val translationModelState: com.meapet.mobile.tts.translation.TranslationModelState =
        com.meapet.mobile.tts.translation.TranslationModelState.NotImported,
    /** 整屏翻译功能开关（默认开）。 */
    val translationEnabled: Boolean = SettingsKeys.Defaults.TRANSLATION_ENABLED,
    /** 小工具功能开关（默认开；人裁 2026-12-15，悬浮菜单「小工具」组显隐绑它）。 */
    val toolboxEnabled: Boolean = SettingsKeys.Defaults.TOOLBOX_ENABLED,
    /** 五项小工具各自独立开关（翻译那项的真值在 translationEnabled，这里也镜像一份便于统一渲染）。 */
    val toolboxItemEnabled: Map<String, Boolean> = emptyMap(),
    /** 整屏翻译目标语言（默认 English）。 */
    val translationTargetLang: String = "en",
    /**
     * 自动关音乐（后台播放总闸，music-player；人裁 2026-12-22 18:09:19）。
     * UI 落点＝设置页（人裁 2026-12-23T00:30:16），不进音乐页。
     */
    val musicAutoStopOnExit: Boolean = SettingsKeys.Defaults.MUSIC_AUTO_STOP_ON_EXIT,
    /** 锁屏继续播（12-04 独立布尔）。设置页与音乐页下区同源读这一份。 */
    val musicKeepPlayingWhenLocked: Boolean = SettingsKeys.Defaults.MUSIC_KEEP_PLAYING_WHEN_LOCKED,
    /** 刚执行、仍在撤销窗口内的破坏性操作（null = 无可撤销项）。 */
    val pendingUndo: SettingsUndo? = null,
) {
    /**
     * 前台检测服务的三态（未启用 / 已启用但没绑上 / 已连上）——两个事实合出来的现值，
     * 所有识屏文案都按它说实话，不再只看系统那一格。
     */
    val screenServiceState: ScreenRecognitionAccess.ServiceState
        get() = ScreenRecognitionAccess.stateOf(screenRecServiceEnabled, screenRecServiceBound)
}

/**
 * 设置页可撤销的破坏性操作。
 *
 * 快照是撤销窗口内唯一的回滚依据；窗口到期后由 ViewModel 丢弃。
 * 壁纸这类「移出配置但文件暂时保留」的操作，到期时才真正清理文件
 * （见 [SettingsViewModel.finalizePending]）。
 */
sealed interface SettingsUndo : UndoableAction {
    override val undoLabel: String get() = "撤销"

    /** 恢复默认 System Prompt：快照为原提示词。 */
    data class ResetPrompt(
        override val id: Long,
        override val deadlineMs: Long,
        val previousPrompt: String
    ) : SettingsUndo {
        override val message: String get() = "System Prompt 已恢复默认"
    }

    /** 移除背景壁纸：快照为原路径（文件在窗口内保留，到期才删）。 */
    data class ClearWallpaper(
        override val id: Long,
        override val deadlineMs: Long,
        val previousPath: String
    ) : SettingsUndo {
        override val message: String get() = "背景壁纸已移除"
    }
}

open class SettingsViewModel(application: Application) : AndroidViewModel(application) {

    private val container = MeaPetApplication.from(application)

    /** 供应商页 UI 访问多 provider 存储（multi-provider）；UI 经 VM 而非直接摸 container。 */
    val containerProviderStore: com.meapet.mobile.settings.ProviderStore get() = container.providerStore

    /** 供应商页 UI 访问内置模型 catalog（models.dev 裁剪）；采纳模型时按 id 预填。 */
    val containerModelCatalog: com.meapet.mobile.settings.ModelCatalog get() = container.modelCatalog

    /** 供应商页保存 provider/key/模型后重建 API 客户端，让新配置下一次请求生效。 */
    fun reloadApiClient() = container.reloadClient()

    /**
     * 供应商页保存 key 后的镜像同步（2027-01-02 修复「填了 key 仍 401 / keyLen=0」）。
     *
     * 聊天请求只读老三键镜像（AppContainer.createClient → settingsManager.getApiKey），
     * 而 ProviderStore.setKey 只写供应商自己的存储——两边不同步时镜像里还是旧值或空值，
     * 请求带着空 key 出门必 401。这里把新 key 写回「当前选择」镜像并重建客户端，
     * 与设置页 saveApiKey 同一口径（值有变化才写，空 key 不动镜像）。
     */
    fun syncProviderKeyToSelection(key: String) {
        viewModelScope.launch {
            if (key.isNotBlank() && key != settingsManager.getApiKey()) {
                settingsManager.writeCurrentSelection(
                    settingsManager.currentSelection().copy(apiKey = key)
                )
            }
            container.reloadClient()
        }
    }

    /**
     * 这个入口这次该弹内置文件选择器还是走 SAF（built-in-file-picker）。
     *
     * 点击处现读现判，不在页面打开时快照：那条权限用户在系统设置里随时可开关，
     * 快照会让「刚从设置回来」的那一次点击用旧读数。UI 经 VM 摸设置，不直接碰 SettingsManager。
     */
    fun useBuiltinFilePicker(): Boolean =
        com.meapet.mobile.storage.FilePickerGate.useBuiltin(settingsManager.isBuiltinFilePickerEnabled())

    /** 用户可见回执统一走 Application 的资源（per-app locale 在 AppLocales 里已接好）。 */
    private fun text(res: Int, vararg args: Any?): String =
        if (args.isEmpty()) getApplication<Application>().getString(res)
        else getApplication<Application>().getString(res, *args)
    private val settingsManager: SettingsManager = container.settingsManager
    private val ttsModelManager: TtsModelManager = container.ttsModelManager
    private val ppOcrModelManager: PpOcrModelManager = container.ppOcrModelManager
    private val smolVlmModelManager: SmolVlmModelManager = container.smolVlmModelManager
    private val embeddingModelManager: com.meapet.mobile.knowledge.embedding.EmbeddingModelManager =
        container.embeddingModelManager
    private val asrModelManager: com.meapet.mobile.asr.AsrModelManager = container.asrModelManager
    private val translationModelManager: com.meapet.mobile.tts.translation.TranslationModelManager = container.translationModelManager
    private val updateChecker: UpdateChecker = container.updateChecker
    /** 后台播放两把开关的真值存储（与播放内核共用同一份，不另起一条读路径）。 */
    private val musicStore: com.meapet.mobile.music.MusicStore = container.musicStore
    private val petFormStore = com.meapet.mobile.live2d.PetFormStore(application)

    /** 前台包名 + 闸判定的实时快照，供识屏页展示"链路是否通"。 */
    val screenRecForeground: StateFlow<com.meapet.mobile.screen.ForegroundState> =
        container.screenRecognitionGate.state

    private val _launchableApps = MutableStateFlow<List<com.meapet.mobile.screen.InstalledApp>>(emptyList())
    /** 黑名单页的可启动应用清单（按需加载，见 [loadLaunchableApps]）。 */
    val launchableApps: StateFlow<List<com.meapet.mobile.screen.InstalledApp>> = _launchableApps.asStateFlow()

    private val _launchableAppsLoaded = MutableStateFlow(false)
    /**
     * 枚举是否已跑完一次（成功或失败都算跑完）。用来把「加载中」与「拿不到列表」分开——
     * 空表在部分 ROM（如 MIUI 未授予「查看应用列表」）下是权限受限，而非还在加载。
     */
    val launchableAppsLoaded: StateFlow<Boolean> = _launchableAppsLoaded.asStateFlow()

    /** 手动检测更新的在途任务，重复点击时取消上一次。 */
    private var checkUpdateJob: Job? = null

    /** 撤销窗口的到期定时器（窗口内撤销会取消它）。 */
    private var undoTimer: Job? = null

    /** 快照唯一标识递增源：同一操作连续触发时让 UI 的撤销条重新弹出。 */
    private var undoSeq = 0L

    /** 本机撤销窗口时长（无障碍开启时由系统建议值延长）。 */
    private val undoWindow: Long by lazy { undoWindowMs(getApplication()) }

    /** 延迟清理（删除壁纸文件）用的调度器；单测覆写为测试调度器以验证到期时序。 */
    protected open val ioDispatcher: CoroutineDispatcher = Dispatchers.IO

    private val _state = MutableStateFlow(initialState())
    val state: StateFlow<SettingsUiState> = _state.asStateFlow()

    /** 从内存快照同步读取初始值，保证首帧就是已存设置（供 UI 本地编辑状态取初值）。 */
    private fun initialState(): SettingsUiState {
        val key = settingsManager.getApiKey()
        return SettingsUiState(
            apiKey = key,
            apiKeyMasked = maskApiKey(key),
            apiUrl = settingsManager.getApiUrl(),
            model = settingsManager.getModel(),
            temperature = settingsManager.getTemperature(),
            maxTokens = settingsManager.getMaxTokens(),
            contextWindowTokens = settingsManager.getContextWindowTokens(),
            systemPrompt = settingsManager.getSystemPrompt(container.aiLanguage),
            enableMemory = settingsManager.isMemoryEnabled(),
            memoryMode = settingsManager.getMemoryMode()
                ?: com.meapet.mobile.config.MemoryMode.DEFAULT,
            gameAiPace = settingsManager.getGameAiPace(),
            gomokuStyle = settingsManager.getGomokuStyle()
                ?: com.meapet.mobile.game.GomokuStyle.DEFENSIVE,
            goBoardSize = settingsManager.getGoBoardSize(),
            webSearchProvider = settingsManager.getWebSearchProvider()
                ?: com.meapet.mobile.config.WebSearchProviderId.OFF,
            webSearchCustomProtocol = settingsManager.getWebSearchCustomProtocol(),
            webSearchCustomEndpoint = settingsManager.getWebSearchCustomEndpoint(),
            enableAutoSummary = settingsManager.isAutoSummaryEnabled(),
            summaryInterval = settingsManager.getSummaryInterval(),
            ttsMainEnabled = settingsManager.isTtsMainEnabled(),
            ttsOverlayEnabled = settingsManager.isTtsOverlayEnabled(),
            ttsLengthScale = settingsManager.getTtsLengthScale(),
            ttsDiaryAutoRead = settingsManager.isTtsDiaryAutoRead(),
            ttsSkipParentheses = settingsManager.isTtsSkipParentheses(),
            asrOnlyFill = settingsManager.isAsrOnlyFill(),
            ttsModelState = ttsModelManager.state.value,
            ttsModelUrlConfigured = container.config.ttsModelBaseUrl.isNotBlank(),
            chatBubbleAlpha = settingsManager.getChatBubbleAlpha(),
            slashPreviewAlpha = settingsManager.getSlashPreviewAlpha(),
            overlayRatioW = settingsManager.getOverlayWinSpec().ratioW,
            overlayRatioH = settingsManager.getOverlayWinSpec().ratioH,
            overlayWinHDp = settingsManager.getOverlayWinSpec().winHDp,
            overlayArtHDp = settingsManager.getOverlayWinSpec().artHDp,
            overlayWinAuto = settingsManager.getOverlayWinSpec().auto,
            overlayTouchFollow = settingsManager.isOverlayTouchFollow(),
            overlayTouchLocked = settingsManager.isOverlayTouchLocked(),
            overlayReviveMode = settingsManager.getOverlayReviveMode(),
            mcpServerCount = settingsManager.getMcpServers().size,
            // 语言现值必须问 AppLocales：33+ 真值在系统 per-app locale（DataStore 恒 system），
            // 只读 DataStore 会把「系统里已设 en」错显成「跟随系统」
            appLanguage = AppLocales.effectiveLanguage(getApplication()),
            enableAutoUpdateCheck = settingsManager.isAutoUpdateCheckEnabled(),
            clickPoetryEnabled = settingsManager.isClickPoetryEnabled(),
            clickPoetrySearchEnabled = settingsManager.isClickPoetrySearchEnabled(),
            diaryGenerationEnabled = settingsManager.isDiaryGenerationEnabled(),
            dailyOpeningEnabled = settingsManager.isDailyOpeningEnabled(),
            dailyOpeningRssUrlsRaw = settingsManager.getDailyOpeningRssUrlsRaw(),
            talkNowEnabled = settingsManager.isTalkNowEnabled(),
            talkNowIntervalSec = settingsManager.getTalkNowIntervalSec(),
            talkNowJitterSec = settingsManager.getTalkNowJitterSec(),
            talkNowOnLaunch = settingsManager.isTalkNowOnLaunch(),
            talkNowDailyCap = settingsManager.getTalkNowDailyCap(),
            clickPoetrySearchKeywordsRaw = settingsManager.getClickPoetrySearchKeywordsRaw(),
            clickPoetrySearchProbability = settingsManager.getClickPoetrySearchProbability(),
            developerModeEnabled = settingsManager.isDeveloperModeEnabled(),
            showTapZones = settingsManager.isShowTapZonesEnabled(),
            clickPoetryProbability = settingsManager.getClickPoetryProbability(),
            wallpaperPath = settingsManager.getWallpaperPath(),
            wallpaperBlur = settingsManager.getWallpaperBlur(),
            petForm = settingsManager.getPetForm(),
            petName = settingsManager.getPetName(),
            petTextureMaxEdge = settingsManager.getPetTextureMaxEdge(),
            petForms = petFormStore.installed(),
            petOffsetX = settingsManager.getPetOffsetX(),
            petOffsetY = settingsManager.getPetOffsetY(),
            petScale = settingsManager.getPetScale(),
            petCalibX = settingsManager.getPetCalibX(settingsManager.getPetForm()),
            petCalibY = settingsManager.getPetCalibY(settingsManager.getPetForm()),
            updateCheckUrl = settingsManager.getUpdateCheckUrl(),
            regionCode = settingsManager.getRegion(),
            screenRecEnabled = settingsManager.isScreenRecognitionEnabled(),
            screenRecIntervalSec = settingsManager.getScreenRecognitionIntervalSec(),
            screenRecJitterSec = settingsManager.getScreenRecognitionJitterSec(),
            screenRecBlacklist = settingsManager.getScreenRecognitionBlacklist(),
            screenRecBlacklistLabels = settingsManager.getScreenRecognitionBlacklistLabels(),
            avatar = settingsManager.getAvatar(),
            showAvatar = settingsManager.isShowAvatar(),
            screenRecServiceEnabled = isScreenRecognitionServiceEnabled(),
            screenRecServiceBound = isScreenRecognitionServiceBound(),
            ppOcrModelState = ppOcrModelManager.state.value,
            screenOcrEnabled = settingsManager.isScreenOcrEnabled(),
            screenVisionEnabled = settingsManager.isScreenVisionEnabled(),
            screenVisionChatModel = settingsManager.isScreenVisionChatModel(),
            screenVisionModel = settingsManager.getScreenVisionModel(),
            screenVisionFailCount = settingsManager.getScreenVisionFailCount(),
            screenVisionTwoModel = settingsManager.isScreenVisionTwoModel(),
            screenAutoTriggerEnabled = settingsManager.isScreenAutoTriggerEnabled(),
            screenLocalVisionEnabled = settingsManager.isScreenLocalVisionEnabled(),
            smolVlmModelState = smolVlmModelManager.state.value,
            embeddingModelState = embeddingModelManager.state.value,
            embeddingEnabled = settingsManager.isEmbeddingEnabled(),
            asrModelState = asrModelManager.state.value,
            asrMainEnabled = settingsManager.isAsrMainEnabled(),
            translationModelState = translationModelManager.state.value,
            translationEnabled = settingsManager.isTranslationEnabled(),
            toolboxEnabled = settingsManager.isToolboxEnabled(),
            toolboxItemEnabled = com.meapet.mobile.screen.dlc.ToolboxCapabilities.KNOWN.associateWith {
                settingsManager.isToolboxItemEnabled(it)
            },
            translationTargetLang = settingsManager.getTranslationTargetLang(),
        )
    }

    init {
        // 订阅所有设置流（统一经 subscribe 辅助，避免逐块手写 collect 样板）
        subscribe(settingsManager.apiKeyFlow) { s, key ->
            s.copy(apiKey = key, apiKeyMasked = maskApiKey(key))
        }
        subscribe(settingsManager.apiUrlFlow) { s, url -> s.copy(apiUrl = url) }
        subscribe(settingsManager.modelFlow) { s, m -> s.copy(model = m) }
        subscribe(settingsManager.temperatureFlow) { s, t -> s.copy(temperature = t) }
        subscribe(settingsManager.maxTokensFlow) { s, t -> s.copy(maxTokens = t) }
        subscribe(settingsManager.contextWindowTokensFlow) { s, t -> s.copy(contextWindowTokens = t) }
        subscribe(settingsManager.systemPromptFlow) { s, p -> s.copy(systemPrompt = p) }
        subscribe(settingsManager.enableMemoryFlow) { s, e -> s.copy(enableMemory = e) }
        subscribe(settingsManager.memoryModeFlow) { s, e -> s.copy(memoryMode = e) }
        // 小游戏难度档位从 settingsManager 读（无独立 Flow，设置时直接更新 state）
        subscribe(settingsManager.webSearchProviderFlow) { s, e -> s.copy(webSearchProvider = e) }
        subscribe(settingsManager.webSearchCustomProtocolFlow) { s, e ->
            s.copy(webSearchCustomProtocol = e)
        }
        subscribe(settingsManager.webSearchCustomEndpointFlow) { s, e ->
            s.copy(webSearchCustomEndpoint = e)
        }
        subscribe(settingsManager.enableAutoSummaryFlow) { s, e -> s.copy(enableAutoSummary = e) }
        subscribe(settingsManager.summaryIntervalFlow) { s, i -> s.copy(summaryInterval = i) }
        subscribe(settingsManager.themeModeFlow) { s, m -> s.copy(themeMode = m) }
        // 语言流只在 <33 订阅：33+ 上 DataStore 恒 system 且不写，订阅会用默认值盖掉
        // 系统侧真值；33+ 的现值经 initialState / refreshAppLanguage 问 AppLocales。
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            subscribe(settingsManager.appLanguageFlow) { s, tag -> s.copy(appLanguage = tag) }
        }
        subscribe(settingsManager.enableDynamicColorFlow) { s, e -> s.copy(enableDynamicColor = e) }
        subscribe(settingsManager.colorPresetFlow) { s, p -> s.copy(colorPreset = p) }

        // TTS 语音
        subscribe(settingsManager.ttsMainEnabledFlow) { s, e -> s.copy(ttsMainEnabled = e) }
        subscribe(settingsManager.ttsOverlayEnabledFlow) { s, e -> s.copy(ttsOverlayEnabled = e) }
        subscribe(settingsManager.ttsLengthScaleFlow) { s, v -> s.copy(ttsLengthScale = v) }
        subscribe(settingsManager.ttsDiaryAutoReadFlow) { s, v -> s.copy(ttsDiaryAutoRead = v) }
        subscribe(settingsManager.ttsSkipParenthesesFlow) { s, v -> s.copy(ttsSkipParentheses = v) }
        subscribe(settingsManager.asrOnlyFillFlow) { s, v -> s.copy(asrOnlyFill = v) }
        subscribe(ttsModelManager.state) { s, st -> s.copy(ttsModelState = st) }

        // 界面外观
        subscribe(settingsManager.avatarFlow) { s, v -> s.copy(avatar = v) }
        subscribe(settingsManager.showAvatarFlow) { s, v -> s.copy(showAvatar = v) }
        subscribe(settingsManager.chatBubbleAlphaFlow) { s, v -> s.copy(chatBubbleAlpha = v) }
        subscribe(settingsManager.slashPreviewAlphaFlow) { s, v -> s.copy(slashPreviewAlpha = v) }
        subscribe(settingsManager.overlayWinSpecFlow) { s, v ->
            s.copy(
                overlayRatioW = v.ratioW,
                overlayRatioH = v.ratioH,
                overlayWinHDp = v.winHDp,
                overlayArtHDp = v.artHDp,
                overlayWinAuto = v.auto
            )
        }
        subscribe(settingsManager.overlayTouchFollowFlow) { s, e -> s.copy(overlayTouchFollow = e) }
        subscribe(settingsManager.overlayTouchLockedFlow) { s, e -> s.copy(overlayTouchLocked = e) }
        subscribe(settingsManager.overlayReviveModeFlow) { s, m -> s.copy(overlayReviveMode = m) }
        subscribe(settingsManager.mcpServersFlow) { s, servers ->
            s.copy(mcpServerCount = servers.size)
        }

        // 更新
        subscribe(settingsManager.enableAutoUpdateCheckFlow) { s, e -> s.copy(enableAutoUpdateCheck = e) }
        subscribe(settingsManager.enableDiaryGenerationFlow) { s, e -> s.copy(diaryGenerationEnabled = e) }
        subscribe(settingsManager.enableDailyOpeningFlow) { s, e -> s.copy(dailyOpeningEnabled = e) }
        subscribe(settingsManager.dailyOpeningRssUrlsFlow) { s, raw -> s.copy(dailyOpeningRssUrlsRaw = raw) }

        // 主动说点什么（self-initiative M2）
        subscribe(settingsManager.talkNowEnabledFlow) { s, e -> s.copy(talkNowEnabled = e) }
        subscribe(settingsManager.talkNowIntervalSecFlow) { s, v -> s.copy(talkNowIntervalSec = v) }
        subscribe(settingsManager.talkNowJitterSecFlow) { s, v -> s.copy(talkNowJitterSec = v) }
        subscribe(settingsManager.talkNowOnLaunchFlow) { s, e -> s.copy(talkNowOnLaunch = e) }
        subscribe(settingsManager.talkNowDailyCapFlow) { s, v -> s.copy(talkNowDailyCap = v) }

        // 点击取诗
        subscribe(settingsManager.enableClickPoetryFlow) { s, e -> s.copy(clickPoetryEnabled = e) }
        subscribe(settingsManager.enableClickPoetrySearchFlow) { s, e -> s.copy(clickPoetrySearchEnabled = e) }
        subscribe(settingsManager.clickPoetrySearchKeywordsFlow) { s, k -> s.copy(clickPoetrySearchKeywordsRaw = k) }
        subscribe(settingsManager.clickPoetrySearchProbabilityFlow) { s, p -> s.copy(clickPoetrySearchProbability = p) }
        subscribe(settingsManager.developerModeEnabledFlow) { s, e -> s.copy(developerModeEnabled = e) }
        // 覆盖层开关要同时进运行时：主界面那层读的是 PetPlacement，不是 DataStore
        viewModelScope.launch {
            settingsManager.showTapZonesFlow.collect { on ->
                com.meapet.mobile.live2d.PetPlacement.setShowTapZones(on)
                _state.update { it.copy(showTapZones = on) }
            }
        }
        subscribe(settingsManager.clickPoetryProbabilityFlow) { s, p -> s.copy(clickPoetryProbability = p) }

        // 背景壁纸
        subscribe(settingsManager.wallpaperPathFlow) { s, p -> s.copy(wallpaperPath = p) }
        subscribe(settingsManager.wallpaperBlurFlow) { s, v -> s.copy(wallpaperBlur = v) }
        subscribe(settingsManager.petFormFlow) { s, f -> s.copy(petForm = f) }
        subscribe(settingsManager.petNameFlow) { s, n -> s.copy(petName = n) }
        subscribe(settingsManager.petTextureMaxEdgeFlow) { s, e -> s.copy(petTextureMaxEdge = e) }
        subscribe(settingsManager.widgetsFlow) { s, w -> s.copy(widgets = w) }
        subscribe(settingsManager.firstChatDateFlow) { s, t -> s.copy(firstChatDate = t) }
        subscribe(settingsManager.regionFlow) { s, r -> s.copy(regionCode = r) }
        // 摆位三值在调位态是「草稿」（未落盘的 state），磁盘值此刻不该覆盖草稿——
        // 这几条 flow 监听整个 DataStore，写 calib/任何 key 都会重发射磁盘旧值：
        // 缩放到 b（草稿）→ 保存基准写 DataStore → petScaleFlow 发射磁盘 a → state 被覆回 a
        // → 拖曳 publishPlacement 用 a 渲染，症状就是「b 跳变回 a」（用户 2026-12-17 报）。
        // 调位态下忽略磁盘发射，草稿是权威；退出调位（草稿已 commit 落盘）后恢复订阅。
        subscribePlacement(settingsManager.petOffsetXFlow) { s, v -> s.copy(petOffsetX = v) }
        subscribePlacement(settingsManager.petOffsetYFlow) { s, v -> s.copy(petOffsetY = v) }
        subscribePlacement(settingsManager.petScaleFlow) { s, v -> s.copy(petScale = v) }
        subscribe(settingsManager.updateCheckUrlFlow) { s, v -> s.copy(updateCheckUrl = v) }
        // 形象列表是目录快照，备份恢复会绕过本 VM 直接换掉整个目录，靠递增号重扫
        subscribe(com.meapet.mobile.live2d.PetFormsRevision.value) { s, _ ->
            s.copy(petForms = petFormStore.installed())
        }
        // 渲染侧加载失败要说给用户听——静默退回内置只会被读成"形象坏了"
        subscribe(com.meapet.mobile.live2d.PetFormLoadFailure.reason) { s, r ->
            s.copy(petFormLoadFailure = r)
        }

        // 识屏
        subscribe(settingsManager.screenRecognitionEnabledFlow) { s, e -> s.copy(screenRecEnabled = e) }
        subscribe(settingsManager.screenRecognitionIntervalSecFlow) { s, v -> s.copy(screenRecIntervalSec = v) }
        subscribe(settingsManager.screenRecognitionJitterSecFlow) { s, v -> s.copy(screenRecJitterSec = v) }
        subscribe(settingsManager.screenRecognitionBlacklistFlow) { s, set -> s.copy(screenRecBlacklist = set) }
        subscribe(settingsManager.screenRecognitionBlacklistLabelsFlow) { s, m -> s.copy(screenRecBlacklistLabels = m) }
        subscribe(ppOcrModelManager.state) { s, st -> s.copy(ppOcrModelState = st) }
        subscribe(settingsManager.screenOcrEnabledFlow) { s, e -> s.copy(screenOcrEnabled = e) }
        subscribe(settingsManager.screenVisionEnabledFlow) { s, e -> s.copy(screenVisionEnabled = e) }
        subscribe(settingsManager.screenVisionChatModelFlow) { s, e -> s.copy(screenVisionChatModel = e) }
        subscribe(settingsManager.screenVisionModelFlow) { s, v -> s.copy(screenVisionModel = v) }
        subscribe(settingsManager.screenVisionFailCountFlow) { s, n -> s.copy(screenVisionFailCount = n) }
        subscribe(settingsManager.screenVisionTwoModelFlow) { s, e -> s.copy(screenVisionTwoModel = e) }
        subscribe(settingsManager.screenAutoTriggerEnabledFlow) { s, e -> s.copy(screenAutoTriggerEnabled = e) }
        subscribe(settingsManager.screenLocalVisionEnabledFlow) { s, e -> s.copy(screenLocalVisionEnabled = e) }
        subscribe(smolVlmModelManager.state) { s, st -> s.copy(smolVlmModelState = st) }
        subscribe(embeddingModelManager.state) { s, st -> s.copy(embeddingModelState = st) }
        subscribe(settingsManager.embeddingEnabledFlow) { s, e -> s.copy(embeddingEnabled = e) }
        subscribe(asrModelManager.state) { s, st -> s.copy(asrModelState = st) }
        subscribe(settingsManager.asrMainEnabledFlow) { s, e -> s.copy(asrMainEnabled = e) }
        subscribe(translationModelManager.state) { s, st -> s.copy(translationModelState = st) }
        subscribe(settingsManager.translationEnabledFlow) { s, e -> s.copy(translationEnabled = e) }
        subscribe(settingsManager.toolboxEnabledFlow) { s, e -> s.copy(toolboxEnabled = e) }
        // 五项小工具独立开关：四项各订自己的 flow，翻译那项镜像 translationEnabled。
        settingsManager.toolboxItemFlows.forEach { (id, flow) ->
            subscribe(flow) { s, e -> s.copy(toolboxItemEnabled = s.toolboxItemEnabled + (id to e)) }
        }
        subscribe(settingsManager.translationEnabledFlow) { s, e ->
            s.copy(toolboxItemEnabled = s.toolboxItemEnabled +
                (com.meapet.mobile.screen.dlc.ToolboxCapabilities.SCREEN_TRANSLATE to e))
        }
        subscribe(settingsManager.translationTargetLangFlow) { s, v -> s.copy(translationTargetLang = v) }

        // 音乐后台播放的两把开关：真值在 MusicStore（六个音乐设置键归它读写，见提案实现设计节），
        // 不经 settingsManager——那里没有这两格的 flow。
        subscribe(musicStore.autoStopOnExitFlow) { s, e -> s.copy(musicAutoStopOnExit = e) }
        subscribe(musicStore.keepPlayingWhenLockedFlow) { s, e -> s.copy(musicKeepPlayingWhenLocked = e) }


        // 从 PackageManager 读取版本号（统一实现见 core.AppInfo）
        _state.update { it.copy(appVersion = readAppVersion()) }

    }

    /**
     * 订阅单个 Flow 并把最新值合入 [SettingsUiState]。
     *
     * 统一收起原本 12 个手写 `viewModelScope.launch { flow.collect { _state.update { ... } } }`
     * 的重复样板。
     */
    private fun <T> subscribe(flow: Flow<T>, reducer: (SettingsUiState, T) -> SettingsUiState) {
        viewModelScope.launch {
            flow.collect { value -> _state.update { reducer(it, value) } }
        }
    }

    /**
     * 摆位三值（offsetX/offsetY/scale）专用订阅：调位态 [SettingsUiState.petAdjusting] 下忽略磁盘发射。
     *
     * 原因见 init 里那三条订阅的注释——pet-hitbox-debt 的基准校准写入会触发 DataStore 重发射，
     * 把未落盘的草稿缩放覆回磁盘旧值。草稿态只有 state 是权威；beginPetAdjust 时从磁盘读草稿起点
     * 是显式同步调用（不经过这里），end/commit 会把草稿落盘，故门控不会丢真值。
     */
    private fun <T> subscribePlacement(flow: Flow<T>, reducer: (SettingsUiState, T) -> SettingsUiState) {
        viewModelScope.launch {
            flow.collect { value ->
                _state.update { s -> if (s.petAdjusting) s else reducer(s, value) }
            }
        }
    }

    // ── 静态依赖（可被测试 override，避免单测依赖 DataStore / PackageManager） ──

    /** 当前版本号（测试 override 返回假值）。 */
    protected open fun readAppVersion(): String = AppInfo.readVersion(getApplication())

    /** 识屏无障碍服务在系统层是否已启用（读 ComponentName，须真实 Context，测试 override 返回假值）。 */
    protected open fun isScreenRecognitionServiceEnabled(): Boolean =
        ScreenRecognitionAccess.isServiceEnabled(getApplication())

    /** 识屏无障碍服务在本进程是否真连上（控制器的现场事实，测试 override 返回假值）。 */
    protected open fun isScreenRecognitionServiceBound(): Boolean =
        container.screenRecognitionController.isServiceAttached

    // ── 更新方法 ──────────────────────────────────────

    /** 保存 API Key（失焦/离开页面时调用）；值有变化才落盘并重建客户端。 */
    fun saveApiKey(key: String) {
        viewModelScope.launch {
            if (key == settingsManager.getApiKey()) return@launch
            settingsManager.writeCurrentSelection(settingsManager.currentSelection().copy(apiKey = key))
            container.reloadClient()
        }
    }

    /** 保存 API URL（失焦/离开页面时调用）；值有变化才落盘并重建客户端。 */
    fun saveApiUrl(url: String) {
        viewModelScope.launch {
            if (url == settingsManager.getApiUrl()) return@launch
            settingsManager.writeCurrentSelection(settingsManager.currentSelection().copy(apiUrl = url))
            container.reloadClient()
        }
    }

    /** 保存模型名（失焦/离开页面时调用）；值有变化才落盘。 */
    fun saveModel(model: String) {
        viewModelScope.launch {
            if (model == settingsManager.getModel()) return@launch
            settingsManager.writeCurrentSelection(settingsManager.currentSelection().copy(model = model))
        }
    }

    /** 保存 System Prompt（失焦/离开页面时调用）；值有变化才落盘。出厂变体与缺席等值，不落盘。 */
    fun saveSystemPrompt(prompt: String) {
        viewModelScope.launch {
            if (prompt == settingsManager.getSystemPrompt(container.aiLanguage)) return@launch
            // 用户已经写出新值：旧的「恢复默认」快照不再代表当前状态，撤销会把它覆盖掉
            discardPendingUndo()
            if (com.meapet.mobile.i18n.PersonaTexts.isFactoryVariant(prompt)) {
                settingsManager.removeSystemPrompt()
            } else {
                settingsManager.setSystemPrompt(prompt)
            }
        }
    }

    /**
     * 将 System Prompt 恢复为出厂（i18n L4-B：删键——缺席 = 出厂跟随语言），同时开撤销窗口
     * （撤销条见 [SettingsUndo.ResetPrompt]）：快照取执行前的原提示词，窗口内点撤销即写回。
     *
     * @param current 文本框当前显示的内容。快照取它而**不是** DataStore：
     *   用户常常是改完文本、还没失焦保存就点「恢复默认」，此时 DataStore 里仍是旧值，
     *   拿它当快照撤销回来会把用户眼前的内容丢掉。
     */
    fun resetSystemPrompt(current: String) {
        viewModelScope.launch {
            // 已经是当前语言的出厂文本：没有可撤销的差异（UI 上也把按钮置灰，这里兜底）
            if (current == currentFactoryPrompt()) return@launch
            settingsManager.removeSystemPrompt()
            beginUndo(
                SettingsUndo.ResetPrompt(
                    id = nextUndoId(),
                    deadlineMs = nextUndoDeadline(),
                    previousPrompt = current
                )
            )
        }
    }

    /** 当前语言的出厂人设文本（复位按钮把文本框立即换成这个，i18n L4-B）。 */
    fun currentFactoryPrompt(): String =
        com.meapet.mobile.i18n.PersonaTexts.DEFAULTS.getValue(container.aiLanguage)

    fun updateTemperature(temp: Double) {
        viewModelScope.launch { settingsManager.setTemperature(temp) }
    }

    /**
     * 保存模型上下文窗口。**校验在写入侧**：装不下就拒不落盘，
     * 并把理由摆回那一格——读的时候静默夹一个数，人看到的和生效的就不是一回事。
     */
    fun saveContextWindowTokens(raw: String) {
        val tokens = raw.trim().toIntOrNull()
        if (tokens == null || tokens <= 0) {
            _state.update { it.copy(contextWindowError = text(R.string.settings_context_window_invalid)) }
            return
        }
        viewModelScope.launch {
            val reason = settingsManager.setContextWindowTokens(tokens, settingsManager.getMaxTokens())
            _state.update {
                it.copy(
                    contextWindowError = when (reason) {
                        com.meapet.mobile.chat.ContextBudget.Reason.TooSmallForOutputReserve ->
                            text(R.string.settings_context_window_too_small_fmt, settingsManager.getMaxTokens())
                        com.meapet.mobile.chat.ContextBudget.Reason.WindowUnset ->
                            text(R.string.settings_context_window_invalid)
                        null -> null
                    }
                )
            }
        }
    }

    /**
     * 重新探测上下文容量（设置页「重新检测」按钮，llz 9b08e9d）。
     * 手填值优先：若用户已手填，探测结果不覆盖它，仅刷新缓存备用。
     */
    fun redetectContextWindow() {
        container.contextCapacity.refresh()
    }

    fun updateMaxTokens(tokens: Int) {
        viewModelScope.launch { settingsManager.setMaxTokens(tokens) }
    }

    /** 设置记事本模式（三档），同步老布尔开关供其它读取方一致。 */
    fun updateMemoryMode(mode: com.meapet.mobile.config.MemoryMode) {
        viewModelScope.launch { settingsManager.setMemoryMode(mode) }
    }

    /** 设置五子棋棋风（与提示词同属性格）。 */
    fun setGomokuStyle(style: com.meapet.mobile.game.GomokuStyle) {
        viewModelScope.launch {
            settingsManager.setGomokuStyle(style)
            _state.update { it.copy(gomokuStyle = style) }
        }
    }

    /**
     * 设置在场复活档（self-initiative I7 三档，人裁 2026-12-28）。
     * 落盘 + 内存同步：供应者侧（AppContainer 的 BOOT 仲裁）现读 getter，改档即生效。
     */
    fun setOverlayReviveMode(mode: com.meapet.mobile.keepalive.ReviveMode) {
        viewModelScope.launch {
            settingsManager.setOverlayReviveMode(mode)
            _state.update { it.copy(overlayReviveMode = mode) }
        }
    }

    /** 设置围棋路数档位（顶栏循环，落盘与内存同步）。 */
    fun setGoBoardSize(size: Int) {
        val normalized = com.meapet.mobile.game.GoEngine.normalizeBoardSize(size)
        viewModelScope.launch {
            settingsManager.setGoBoardSize(normalized)
            _state.update { it.copy(goBoardSize = normalized) }
        }
    }

    /** 设置小游戏 AI 难度档位。 */
    fun setGameAiPace(pace: Int) {
        viewModelScope.launch {
            settingsManager.setGameAiPace(pace)
            _state.update { it.copy(gameAiPace = pace) }
        }
    }

    fun updateEnableMemory(enabled: Boolean) {
        viewModelScope.launch { settingsManager.setEnableMemory(enabled) }
    }

    fun updateWebSearchProvider(id: com.meapet.mobile.config.WebSearchProviderId) {
        viewModelScope.launch { settingsManager.setWebSearchProvider(id) }
    }

    /** local state 初值用（同步 getter，不产生磁盘 IO）。 */
    fun currentWebSearchAnySearchKey(): String = settingsManager.getWebSearchAnySearchKey()

    fun saveWebSearchAnySearchKey(key: String) {
        viewModelScope.launch { settingsManager.setWebSearchAnySearchKey(key) }
    }

    fun updateWebSearchCustomProtocol(protocol: com.meapet.mobile.config.WebSearchProtocol) {
        viewModelScope.launch { settingsManager.setWebSearchCustomProtocol(protocol) }
    }

    fun currentWebSearchCustomKey(): String = settingsManager.getWebSearchCustomKey()

    fun saveWebSearchCustomEndpoint(endpoint: String) {
        viewModelScope.launch { settingsManager.setWebSearchCustomEndpoint(endpoint) }
    }

    fun saveWebSearchCustomKey(key: String) {
        viewModelScope.launch { settingsManager.setWebSearchCustomKey(key) }
    }

    fun updateEnableAutoSummary(enabled: Boolean) {
        viewModelScope.launch { settingsManager.setEnableAutoSummary(enabled) }
    }

    fun updateSummaryInterval(interval: Int) {
        viewModelScope.launch { settingsManager.setSummaryInterval(interval) }
    }

    fun updateThemeMode(mode: String) {
        viewModelScope.launch { settingsManager.setThemeMode(mode) }
    }

    /**
     * 切换应用语言（i18n L2 试点）。
     *
     * 33+：真值交给系统 per-app locale——[AppLocales.setLanguage] 走 LocaleManager，
     * 系统持久化并自动重建 Activity，DataStore 不参与；
     * <33：先落 DataStore，再 [Activity.recreate]——重建走 attachBaseContext，
     * 那里的兜底才能读到新值，顺序不能反。
     *
     * 两个分支都当场改状态：VM 跨 recreate 存活（initialState 不会重跑），
     * 等流回灌/重建再刷会闪一帧旧值。现值来源注意：33+ 显示侧走 [refreshAppLanguage]，
     * 不读 DataStore（恒 system，会显示错）。
     */
    fun updateAppLanguage(tag: String, activity: ComponentActivity) {
        val clean = AppLocales.normalizeTag(tag)
        _state.update { it.copy(appLanguage = clean) }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            AppLocales.setLanguage(activity, clean)
        } else {
            viewModelScope.launch {
                settingsManager.setAppLanguage(clean)
                activity.recreate()
            }
        }
    }

    /**
     * 重读语言现值（进设置页时调用）。33+ 的真值在系统侧——用户可能从
     * 「系统设置 → 应用语言」改过；VM 跨 recreate 存活，不重读会一直显示旧档。
     */
    fun refreshAppLanguage() {
        _state.update { it.copy(appLanguage = AppLocales.effectiveLanguage(getApplication())) }
    }

    fun updateEnableDynamicColor(enabled: Boolean) {
        viewModelScope.launch { settingsManager.setEnableDynamicColor(enabled) }
    }

    fun updateColorPreset(preset: String) {
        viewModelScope.launch { settingsManager.setColorPreset(preset) }
    }

    // ── TTS 语音 ──────────────────────────────────────

    /** 模型是否就绪（未就绪时开关应置灰）。 */
    fun isTtsModelReady(): Boolean = ttsModelManager.state.value == TtsModelState.Ready

    fun updateTtsMainEnabled(enabled: Boolean) {
        viewModelScope.launch { settingsManager.setTtsMainEnabled(enabled) }
    }

    fun updateTtsOverlayEnabled(enabled: Boolean) {
        viewModelScope.launch { settingsManager.setTtsOverlayEnabled(enabled) }
    }

    /** 切换默认语音（当前仅中文，保留接口以便后续扩展）。 */
    fun updateTtsLengthScale(scale: Double) {
        viewModelScope.launch { settingsManager.setTtsLengthScale(scale) }
    }

    /** 切换日记详情自动朗读。 */
    fun updateTtsDiaryAutoRead(enabled: Boolean) {
        viewModelScope.launch { settingsManager.setTtsDiaryAutoRead(enabled) }
    }

    /** 切换朗读时跳过中英文小括号内容。 */
    fun updateTtsSkipParentheses(enabled: Boolean) {
        viewModelScope.launch { settingsManager.setTtsSkipParentheses(enabled) }
    }

    /** 语音识别结果仅填写不自动发送。 */
    fun updateAsrOnlyFill(enabled: Boolean) {
        viewModelScope.launch { settingsManager.setAsrOnlyFill(enabled) }
    }

    /** 整屏翻译功能开关。 */
    fun updateTranslationEnabled(enabled: Boolean) {
        viewModelScope.launch { settingsManager.setTranslationEnabled(enabled) }
    }

    /** 小工具功能开关。 */
    fun updateToolboxEnabled(enabled: Boolean) {
        viewModelScope.launch { settingsManager.setToolboxEnabled(enabled) }
    }

    /** 某一项小工具的独立开关（翻译那项走 updateTranslationEnabled）。 */
    fun updateToolboxItemEnabled(id: String, enabled: Boolean) {
        if (id == com.meapet.mobile.screen.dlc.ToolboxCapabilities.SCREEN_TRANSLATE) {
            updateTranslationEnabled(enabled)
            return
        }
        viewModelScope.launch { settingsManager.setToolboxItemEnabled(id, enabled) }
    }

    /** 整屏翻译目标语言。 */
    fun updateTranslationTargetLang(lang: String) {
        viewModelScope.launch { settingsManager.setTranslationTargetLang(lang) }
    }

    /** 自动关音乐（后台播放总闸）。落 `MusicStore`，内核侧的内存快照随同一条 flow 跟上。 */
    fun updateMusicAutoStopOnExit(on: Boolean) {
        viewModelScope.launch { musicStore.setAutoStopOnExit(on) }
    }

    /** 锁屏继续播。与音乐页下区那把开关写的是同一个键。 */
    fun updateMusicKeepPlayingWhenLocked(on: Boolean) {
        viewModelScope.launch { musicStore.setKeepPlayingWhenLocked(on) }
    }

    /** 设置页试听：直接把给定文本交给 TTS（跳过来源开关，仅要求模型就绪）。 */
    fun previewTts(text: String) {
        container.ttsManager.speakPreview(text)
    }

    // ── 界面外观 ──────────────────────────────────────

    /** 更新主页聊天气泡透明度（0.2~1.0）。 */
    fun updateChatBubbleAlpha(alpha: Double) {
        viewModelScope.launch { settingsManager.setChatBubbleAlpha(alpha) }
    }

    /** 切换启动自动检查更新（默认开启）。 */
    fun updateEnableAutoUpdateCheck(enabled: Boolean) {
        viewModelScope.launch { settingsManager.setEnableAutoUpdateCheck(enabled) }
    }

    // ── 点击取诗 ────────────────────────────────────

    /** 开关点击取诗（每次拨动落盘）。 */
    fun updateClickPoetryEnabled(enabled: Boolean) {
        viewModelScope.launch { settingsManager.setClickPoetryEnabled(enabled) }
    }

    // ── 点击取诗 · 检索线 ────────────────────────────

    /** 开关检索线（每次拨动落盘）。 */
    fun updateClickPoetrySearchEnabled(enabled: Boolean) {
        viewModelScope.launch { settingsManager.setClickPoetrySearchEnabled(enabled) }
    }

    /** 开关日记生成（unified-ack-gates：AckGate.DIARY 的 enabled 真值；告知不在这弹）。 */
    fun updateDiaryGenerationEnabled(enabled: Boolean) {
        viewModelScope.launch { settingsManager.setDiaryGenerationEnabled(enabled) }
    }

    // ── 开场白（daily-opening-story）─────────────────

    /** 开关每日开场白（AckGate.DAILY_OPENING 的 enabled 真值；告知不在这弹，统一页）。 */
    fun updateDailyOpeningEnabled(enabled: Boolean) {
        viewModelScope.launch { settingsManager.setDailyOpeningEnabled(enabled) }
    }

    // ── 主动说点什么（self-initiative M2，talkNow）─────────
    /** 开关 talkNow（AckGate.TALK_NOW 的 enabled 真值；告知不在这弹，统一页）。 */
    fun updateTalkNowEnabled(enabled: Boolean) {
        viewModelScope.launch { settingsManager.setTalkNowEnabled(enabled) }
    }

    fun updateTalkNowIntervalSec(sec: Int) {
        viewModelScope.launch {
            settingsManager.setTalkNowIntervalSec(sec.coerceAtLeast(1))
            // A1 的 schedule 签名钉死 periodMs 常量——「改设置即生效」由接线侧重排
            // （AppContainer.rescheduleTalkNowBeat，pacer 契约不动）。
            container.rescheduleTalkNowBeat()
        }
    }

    fun updateTalkNowJitterSec(sec: Int) {
        viewModelScope.launch {
            settingsManager.setTalkNowJitterSec(sec.coerceAtLeast(0))
            container.rescheduleTalkNowBeat() // jitter 同属 schedule 参数，改了也重排
        }
    }

    fun updateTalkNowOnLaunch(enabled: Boolean) {
        viewModelScope.launch { settingsManager.setTalkNowOnLaunch(enabled) }
    }

    fun updateTalkNowDailyCap(cap: Int) {
        viewModelScope.launch { settingsManager.setTalkNowDailyCap(cap.coerceAtLeast(0)) }
    }

    /** 当前生效的订阅源列表（按换行切分 + 去空去重）。 */
    fun currentRssFeedUrls(): List<String> =
        com.meapet.mobile.settings.parseRssFeedUrls(_state.value.dailyOpeningRssUrlsRaw)

    /**
     * 添加一个订阅源：校验 http(s):// 前缀与重复，拒绝时写 [SettingsUiState.dailyOpeningRssErrorRes]
     * 并返回 false（UI 保留输入内容让用户改）。通过则整串覆写存储。
     */
    fun addRssFeedUrl(rawInput: String): Boolean {
        val candidate = rawInput.trim()
        if (!candidate.startsWith("http://", ignoreCase = true) &&
            !candidate.startsWith("https://", ignoreCase = true)
        ) {
            _state.update { it.copy(dailyOpeningRssErrorRes = R.string.settings_daily_opening_rss_invalid_url) }
            return false
        }
        val feeds = currentRssFeedUrls()
        if (candidate in feeds) {
            _state.update { it.copy(dailyOpeningRssErrorRes = R.string.settings_daily_opening_rss_duplicate) }
            return false
        }
        _state.update { it.copy(dailyOpeningRssErrorRes = 0) }
        viewModelScope.launch {
            settingsManager.setDailyOpeningRssUrls((feeds + candidate).joinToString("\n"))
        }
        return true
    }

    /** 删除一个订阅源（按整串重写，保留其余行的原有顺序）。 */
    fun removeRssFeedUrl(url: String) {
        val feeds = currentRssFeedUrls().filterNot { it == url }
        _state.update { it.copy(dailyOpeningRssErrorRes = 0) }
        viewModelScope.launch { settingsManager.setDailyOpeningRssUrls(feeds.joinToString("\n")) }
    }

    /** 离开开场白页时清掉校验回执，避免下次进来还残留着上次的报错。 */
    fun dismissDailyOpeningRssMessage() {
        if (_state.value.dailyOpeningRssErrorRes != 0) {
            _state.update { it.copy(dailyOpeningRssErrorRes = 0) }
        }
    }

    /** 写入检索关键词表原文（存原文，生效判定在门控侧）。 */
    fun updateClickPoetrySearchKeywords(raw: String) {
        viewModelScope.launch { settingsManager.setClickPoetrySearchKeywords(raw) }
    }

    /** 写入检索线概率（开发者选项；与随机线各自独立）。 */
    fun updateClickPoetrySearchProbability(percent: Int) {
        viewModelScope.launch { settingsManager.setClickPoetrySearchProbability(percent) }
    }

    // ── 开发者选项 ──────────────────────────────────

    /** 解锁开发者选项（关于页连点 5 下版本号触发；只写 true，幂等）。 */
    fun enableDeveloperMode() {
        viewModelScope.launch { settingsManager.setDeveloperModeEnabled() }
    }

    /** 写入单击取诗概率，越界值钳到 [0, 100]。 */
    fun updateClickPoetryProbability(percent: Int) {
        viewModelScope.launch { settingsManager.setClickPoetryProbability(percent) }
    }

    /** 开发者选项：开/关主界面上的命中框与分区 T 覆盖层。 */
    fun updateShowTapZones(enabled: Boolean) {
        viewModelScope.launch { settingsManager.setShowTapZones(enabled) }
    }

    /**
     * 开发者选项：清当日开场白守卫（把 `opening_last_date` 置空），供反证 3 路由格复跑。
     * 仅清这一键；不动 enable_daily_opening / daily_opening_acked / API 配置。
     */
    fun resetOpeningLastDate() {
        viewModelScope.launch { settingsManager.setOpeningLastDate("") }
    }

    /**
     * 关于页手动检测更新：始终反馈结果（有更新 / 已是最新 / 失败）。
     *
     * 与 ChatViewModel 的「启动静默检测」不同：后者只在有新版本时弹 Snackbar、
     * 失败不打扰；这里是用户主动点击，任何结果都要给回执。
     */
    fun checkForUpdate() {
        if (_state.value.isCheckingUpdate) return
        checkUpdateJob?.cancel()
        _state.update {
            it.copy(isCheckingUpdate = true, updateMessage = null, updateReleaseUrl = null)
        }
        val releasesUrl = settingsManager.getUpdateCheckUrl()
        if (releasesUrl.isBlank()) {
            // 没填地址就不是"检测失败"，是"没有可检测的地方"——回执要说清这一点，
            // 否则用户会以为是自己网络坏了。
            _state.update {
                it.copy(
                    isCheckingUpdate = false,
                    updateMessage = text(R.string.settings_update_url_missing),
                )
            }
            return
        }
        checkUpdateJob = viewModelScope.launch {
            val (message, url) = when (val result = updateChecker.check(releasesUrl)) {
                is UpdateCheckResult.UpdateAvailable ->
                    text(R.string.update_new_version_fmt, result.release.versionName) to result.release.htmlUrl
                is UpdateCheckResult.UpToDate ->
                    text(R.string.settings_update_up_to_date_fmt, result.currentVersion) to null
                is UpdateCheckResult.Failed ->
                    result.message to null
            }
            _state.update {
                it.copy(isCheckingUpdate = false, updateMessage = message, updateReleaseUrl = url)
            }
        }
    }

    /** 更新检查地址（完整 releases API URL）。空串 = 不检查。 */
    fun updateUpdateCheckUrl(url: String) {
        viewModelScope.launch { settingsManager.setUpdateCheckUrl(url) }
    }

    /** 地区编码（地点/天气组件的唯一真值；空 = 未设置）。 */
    fun updateRegion(code: String) {
        viewModelScope.launch { settingsManager.setRegion(code) }
    }

    /** 清掉手动检测结果文案（离开关于页时调用，避免下次进入残留）。 */
    fun dismissUpdateMessage() {
        _state.update { it.copy(updateMessage = null, updateReleaseUrl = null) }
    }

    // ── 助手头像 ──────────────────────────────────────

    /**
     * 文本档：写入用户自定义的那 1 个字素（空串 = 回落出厂 `M`）。
     *
     * 判据按**字素**而不是 UTF-16 长度——`👨‍🎓` 是 5 个 code unit 却是一个字符，
     * 按长度判会拒掉合法的"一个字符"。超出时取第一个字素，不整串吞下（用户多打的那部分
     * 本就不是想要更多字，多半只是没删干净）。
     */
    fun updateAvatarLetter(raw: String) {
        val kept = com.meapet.mobile.avatar.firstGrapheme(raw.trim())
        viewModelScope.launch { settingsManager.setAvatar(kept) }
    }

    /** 关闭头像开关：只切显示，不删任何头像数据——重开即回原配置。 */
    fun updateShowAvatar(enabled: Boolean) {
        viewModelScope.launch { settingsManager.setShowAvatar(enabled) }
    }

    /** 切到图片档前的取图：解码 + EXIF 转正，挂到 [SettingsUiState.avatarCropSource] 等裁剪。 */
    fun pickAvatarImage(uri: android.net.Uri) {
        viewModelScope.launch {
            val bitmap = runCatching { container.avatarStore.decodeForCrop(uri) }.getOrNull()
            _state.update {
                it.copy(
                    avatarCropSource = bitmap,
                    avatarMessage = if (bitmap == null) text(R.string.settings_avatar_unreadable) else null
                )
            }
        }
    }

    /** 裁剪确认：[square] 是源图坐标里的正方形取块，落地后把 `avatar` 指向成品。 */
    fun saveAvatarCrop(square: com.meapet.mobile.avatar.IntSquare) {
        val source = _state.value.avatarCropSource ?: return
        viewModelScope.launch {
            val path = runCatching { container.avatarStore.installCropped(source, square) }.getOrNull()
            if (path != null) {
                settingsManager.setAvatar(SettingsWhitelist.IMAGE_PREFIX + path)
            }
            _state.update {
                it.copy(
                    avatarCropSource = null,
                    avatarMessage = if (path == null) text(R.string.settings_avatar_save_failed) else null
                )
            }
        }
    }

    /** 取消裁剪：只清掉待裁的原图，设置一个字都不动。 */
    fun cancelAvatarCrop() {
        _state.update { it.copy(avatarCropSource = null) }
    }

    /** 切回文本档：设置值改回字母（出厂是空串＝`M`）。已导入的成品留在目录里不删——换回图片档还能用。 */
    fun useTextAvatar() {
        viewModelScope.launch { settingsManager.setAvatar("") }
    }

    /** 一次性提示用完即清（与聊天页 notice 同一口径）。 */
    fun dismissAvatarMessage() {
        _state.update { it.copy(avatarMessage = null) }
    }

    // ── 背景壁纸 ──────────────────────────────────────

    /**
     * 从相册 URI 导入壁纸：复制到 filesDir 并持久化路径。
     * 导入成功会经 wallpaperPathFlow 自动刷新 UI 与主界面渲染。
     */
    fun importWallpaper(uri: android.net.Uri) {
        viewModelScope.launch {
            val path = container.wallpaperStore.importFromContentUri(uri) ?: return@launch
            // 导入成功后旧壁纸文件已被新图清理逻辑删掉，「移除壁纸」的撤销窗口必须作废：
            // 否则窗口到期时会删掉整个目录，把刚导入的这张也删了
            discardPendingUndo()
            settingsManager.setWallpaperPath(path)
        }
    }

    /**
     * 移除背景壁纸，恢复默认纯色背景。
     *
     * 立即切纯色，但**只清路径、不删文件**——撤销窗口内文件必须还在，
     * 否则撤销时无图可恢复。到期（或被新操作顶掉）时才真正删除目录，
     * 见 [finalizePending]。
     */
    fun clearWallpaper() {
        viewModelScope.launch {
            val previousPath = settingsManager.getWallpaperPath()
            // 本来就没有壁纸：没有可撤销的内容
            if (previousPath.isBlank()) return@launch
            settingsManager.setWallpaperPath("")
            beginUndo(
                SettingsUndo.ClearWallpaper(
                    id = nextUndoId(),
                    deadlineMs = nextUndoDeadline(),
                    previousPath = previousPath
                )
            )
        }
    }

    // ── 形象（立绘线）──────────────────────────────

    /**
     * 形象导入的**唯一入口**：先按内容识别文件真实类型，再分派到落地路径。
     *
     * 旧实现让 UI 按 `endsWith(".zip")` 分派，两个方向都会说错话：
     * 改名成 `.bin` / 没有扩展名的模型包掉进图片分支（报"这不是能解码的图片"），
     * 恰好叫 `xxx.zip` 的图片掉进解压器（报"包里没有 .model3.json"）。
     * 现在类型判定只有这一处：识别 [PetImportKind] 之后才决定走哪条路；
     * 识别不出来也**不静默**——busy 一定落回来，并给出识别结论作为说明。
     */
    fun importPetForm(uri: android.net.Uri) {
        if (_state.value.petImportBusy) return
        viewModelScope.launch {
            _state.update {
                it.copy(petImportBusy = true, petImportMessage = text(R.string.settings_pet_detecting))
            }
            try {
                val verdict = PetImportInspector.inspect(getApplication<Application>(), uri)
                when (verdict.kind) {
                    PetImportKind.LIVE2D_ZIP ->
                        groundLive2d(uri, text(R.string.settings_pet_detect_live2d_fmt, verdict.modelCount))

                    PetImportKind.IMAGE ->
                        groundPng(uri, text(R.string.settings_pet_detect_image))

                    PetImportKind.EMPTY ->
                        finishPetImport(null, text(R.string.settings_pet_detect_empty))

                    // 是 zip 但里面没有 .model3.json：verdict.reason 已经是那句准话
                    // UNKNOWN：既不像图片也不像 zip，或根本没读到（原因在 verdict.reason）
                    PetImportKind.ZIP_WITHOUT_MODEL, PetImportKind.UNKNOWN ->
                        finishPetImport(null, verdict.reason ?: text(R.string.settings_pet_detect_unknown))
                }
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                // 识别/分派意外抛错（OOM、Provider 崩溃等）也必须把 busy 落回来，
                // 否则下一次点击导入会被 petImportBusy 永久挡住
                finishPetImport(null, text(R.string.settings_pet_import_failed_fmt, petErrorText(t)))
            }
        }
    }

    /**
     * 导入一个 Live2D 模型 zip：解压 → 按当前画质档降采样纹理 → 落地。
     * 包里几套就导成几套（用户 2026-11-04 裁 A），**默认切到第一套**，其余进列表随时可切。
     *
     * @param detected 识别结论文案（"识别为 Live2D 包（N 套模型）"），随结果一起回显，
     *   让用户看到这次是被当成什么导进去的
     */
    private suspend fun groundLive2d(uri: android.net.Uri, detected: String) {
        val edge = settingsManager.getPetTextureMaxEdge()
        petFormStore.importLive2dZip(uri, edge).onSuccess { reports ->
            val first = reports.first()
            switchPetForm("live2d:${first.id}")
            val names = reports
                .joinToString(text(R.string.common_list_separator)) { text(R.string.settings_pet_import_name_fmt, it.displayName) }
            val detail = if (reports.size == 1) {
                text(
                    R.string.settings_pet_import_detail_one_fmt,
                    first.textureCount, first.textureEdge, first.estimatedVramBytes / 1024 / 1024
                )
            } else {
                // 每套自己的张数与边长不同（实测同一包里有 8192×2 与 4096×2 两套），不能合并成一个数
                reports.joinToString(text(R.string.common_clause_separator)) {
                    text(
                        R.string.settings_pet_import_detail_row_fmt,
                        it.displayName, it.textureCount, it.textureEdge, it.estimatedVramBytes / 1024 / 1024
                    )
                }
            }
            _state.update {
                it.copy(
                    petImportBusy = false,
                    petForms = petFormStore.installed(),
                    petImportMessage = composePetMessage(
                        detected,
                        text(R.string.settings_pet_import_done_fmt, reports.size, names, detail)
                    ),
                )
            }
        }.onFailure { e ->
            finishPetImport(detected, text(R.string.settings_pet_import_failed_fmt, petErrorText(e)))
        }
    }

    // ── 撤销窗口 ──────────────────────────────────────

    /**
     * 撤销最近一次破坏性操作（Snackbar 的「撤销」键）。
     *
     * 用 pendingUndo 携带的快照回滚；回滚后清空 pendingUndo，UI 的撤销条随之消失。
     */
    fun undoPending() {
        val undo = _state.value.pendingUndo ?: return
        endUndoWindow()
        when (undo) {
            is SettingsUndo.ResetPrompt -> viewModelScope.launch {
                settingsManager.setSystemPrompt(undo.previousPrompt)
                _state.update { it.copy(pendingUndo = null) }
            }
            is SettingsUndo.ClearWallpaper -> viewModelScope.launch {
                settingsManager.setWallpaperPath(undo.previousPath)
                _state.update { it.copy(pendingUndo = null) }
            }
        }
    }

    /**
     * 导入一张静态立绘：按画质档把长边缩到上限后落地，成功即切过去。
     * 与 Live2D 包共用同一套目录约定与清点路径。
     */
    private suspend fun groundPng(uri: android.net.Uri, detected: String) {
        val edge = settingsManager.getPetTextureMaxEdge()
        petFormStore.importPng(uri, edge).onSuccess { report ->
            switchPetForm("png:${report.id}")
            _state.update {
                it.copy(
                    petImportBusy = false,
                    petForms = petFormStore.installed(),
                    petImportMessage = composePetMessage(
                        detected,
                        text(R.string.settings_pet_png_done_fmt, report.displayName, report.textureEdge)
                    ),
                )
            }
        }.onFailure { e ->
            finishPetImport(detected, text(R.string.settings_pet_import_failed_fmt, petErrorText(e)))
        }
    }

    /** 收尾：busy 落回来，结果文案按"识别结论 ； 结果"拼。 */
    private fun finishPetImport(detected: String?, body: String) {
        _state.update {
            it.copy(petImportBusy = false, petImportMessage = composePetMessage(detected, body))
        }
    }

    /**
     * 识别结论 + 结果拼成一行。
     *
     * 分隔符走 `common_clause_separator`（中文"；"、英文 "; "、日文"；"），
     * 不在这里写死标点——三套 strings.xml 已经各有一套约定。
     */
    private fun composePetMessage(detected: String?, body: String): String =
        if (detected.isNullOrBlank()) body else detected + text(R.string.common_clause_separator) + body

    /** 例外文案：优先 message，空则退类名（与旧实现在失败分支上的口径一致）。 */
    private fun petErrorText(e: Throwable): String =
        e.message?.takeIf { it.isNotBlank() } ?: e.javaClass.simpleName

    /**
     * 丢弃未到期的撤销窗口，**不做**延迟清理。
     *
     * 用于「同一份状态已被新的写入覆盖」的场景（保存了新提示词、导入了新壁纸）：
     * 此时旧快照已不代表当前状态，撤销只会把新值覆盖掉；也不该再做 [finalizePending]
     * 的清理——例如导入壁纸时旧文件已被清理逻辑带走，再 clearAll 会把新图删掉。
     */
    private fun discardPendingUndo() {
        if (_state.value.pendingUndo == null) return
        endUndoWindow()
        _state.update { it.copy(pendingUndo = null) }
    }

    /** 登记一个撤销窗口：把快照放进状态，并起一个到期的提交定时器。 */
    private fun beginUndo(undo: SettingsUndo) {
        // 新操作顶掉旧的：先关掉上一条窗口的定时器，再做它的延迟清理。
        // 只调 finalizePending 是不够的——旧定时器仍在跑，到点还会再调一次
        // finalizePending()，而那时槽里已经换成新快照，等于把新窗口提前关掉
        // （现象：新撤销条沿用上一条的倒计时，没走完就消失）。
        endUndoWindow()
        finalizePending()
        _state.update { it.copy(pendingUndo = undo) }
        undoTimer = viewModelScope.launch {
            delay((undo.deadlineMs - SystemClock.elapsedRealtime()).coerceAtLeast(0L))
            // 只结算自己这一代：期间可能已被更新的操作顶掉，
            // 那时交回撤销条的是别人的快照，不该由这条定时器关闭
            if (_state.value.pendingUndo?.id == undo.id) {
                undoTimer = null
                finalizePending()
            }
        }
    }

    /** 选中某个形象（空串 = 内置）。 */
    fun selectPetForm(form: String) {
        viewModelScope.launch {
            switchPetForm(form)
            _state.update { it.copy(petImportMessage = null) }
        }
    }

    /**
     * 把一套已导入的 Live2D 形象**另存成「去水印」派生形象**（人裁 2026-12-13）。
     *
     * 派生形象是列表里的新行（与普通形象同样可选、可删），源形象不动。
     * 派生成功后**自动切过去**（人裁 2026-12-13 16:2x：「应当自动切，理由是用户期望为自动切」）。
     * 此前刻意不切，配合 7 秒级的形象加载空窗（`pet-form-switch-feedback`：切换信号到
     * `Model ready` 实测 7.468 秒）会让人误读成「去水印失败」——屏幕上仍是带水印的源形象，
     * 而用户不知道自己还得再点一次。
     *
     * 校准键（pet-hitbox-debt 那套 `pet_calib_*`）按源形象的值复制过来——派生件与源件
     * 只有"少了几块注入网格"的差别，基准矩形不该要求用户重调一次位。
     */
    fun washPetForm(id: String) {
        if (_state.value.petWashBusy) return
        viewModelScope.launch {
            _state.update { it.copy(petWashBusy = true, petImportMessage = null) }
            val sourceName = _state.value.petForms.firstOrNull { it.id == id }?.displayName ?: id
            val outcome = washSource(id, text(R.string.petform_wash_name_fmt, sourceName))
            val message = when (outcome) {
                is com.meapet.mobile.live2d.PetFormStore.WashOutcome.Done -> {
                    val r = outcome.report
                    copyPetCalib("live2d:${outcome.report.sourceId}", "live2d:${r.id}")
                    // 自动切过去：切完再给回执，回执里的"已切到"才是当时界面上的事实。
                    // 加载本体在渲染线程上排（`PetFormReload` 只置旗标），所以这一下不阻塞本次协程；
                    // 空窗的可见性归 `pet-form-switch-feedback` 那一格治。
                    switchPetForm("live2d:${r.id}")
                    if (r.reused) {
                        // 幂等复用：没新建，只说"已存在、已切到"（人裁，不带数字免误导）
                        text(R.string.petform_wash_reused_switched_fmt, r.displayName)
                    } else {
                        text(
                            R.string.petform_wash_done_switched_fmt,
                            r.displayName, r.hiddenMeshes, r.changedSlots, readableMb(r.bytes),
                        )
                    }
                }

                com.meapet.mobile.live2d.PetFormStore.WashOutcome.NothingToWash ->
                    text(R.string.petform_wash_nothing)

                is com.meapet.mobile.live2d.PetFormStore.WashOutcome.Refused ->
                    text(R.string.petform_wash_refused_fmt, outcome.targets, com.meapet.mobile.live2d.moc3.Moc3FixGate.MAX_HIDE)

                is com.meapet.mobile.live2d.PetFormStore.WashOutcome.Failed -> washFailureText(outcome)
            }
            _state.update {
                it.copy(petWashBusy = false, petForms = petFormStore.installed(), petImportMessage = message)
            }
        }
    }

    /** 派生失败的类别 → 给用户的那句话；[detail] 只进日志括注，不给用户看技术串。 */
    private fun washFailureText(failed: com.meapet.mobile.live2d.PetFormStore.WashOutcome.Failed): String {
        if (failed.detail != null) android.util.Log.w("SettingsViewModel", "派生去水印失败：${failed.failure} ${failed.detail}")
        return when (failed.failure) {
            com.meapet.mobile.live2d.PetFormStore.WashFailure.SOURCE_MISSING -> text(R.string.petform_wash_err_source_missing)
            com.meapet.mobile.live2d.PetFormStore.WashFailure.NOT_LIVE2D -> text(R.string.petform_wash_err_not_live2d)
            com.meapet.mobile.live2d.PetFormStore.WashFailure.MODEL_JSON_MISSING -> text(R.string.petform_wash_err_model_json_missing)
            com.meapet.mobile.live2d.PetFormStore.WashFailure.MOC_MISSING -> text(R.string.petform_wash_err_moc_missing, failed.detail.orEmpty())
            com.meapet.mobile.live2d.PetFormStore.WashFailure.PARSE -> text(R.string.petform_wash_err_parse, failed.detail.orEmpty())
            com.meapet.mobile.live2d.PetFormStore.WashFailure.VERIFY -> text(R.string.petform_wash_err_verify)
            com.meapet.mobile.live2d.PetFormStore.WashFailure.MKDIR -> text(R.string.petform_error_mkdir_tmp)
            com.meapet.mobile.live2d.PetFormStore.WashFailure.LANDING -> text(R.string.petform_error_rename_landing)
            com.meapet.mobile.live2d.PetFormStore.WashFailure.INTERNAL -> text(R.string.petform_wash_err_failed, failed.detail.orEmpty())
        }
    }

    /**
     * 派生本体。做成 protected open 的口径与 [ioDispatcher] 那几条一样：
     * 测试要钉的是「派生成功后切不切过去」这条接线，不是派生怎么落盘（那归
     * [com.meapet.mobile.live2d.PetFormWashTest] 钉），而真跑派生要一套脏的 moc3 夹具。
     */
    protected open suspend fun washSource(
        id: String,
        derivedName: String,
    ): com.meapet.mobile.live2d.PetFormStore.WashOutcome =
        petFormStore.washMark(id, derivedName)

    /** 把一套形象的基准校准复制给另一套（派生形象继承源形象的位）。 */
    private suspend fun copyPetCalib(from: String, to: String) {
        val x = settingsManager.getPetCalibX(from)
        val y = settingsManager.getPetCalibY(from)
        if (x == 0f && y == 0f) return
        settingsManager.setPetCalibX(to, x)
        settingsManager.setPetCalibY(to, y)
    }

    private fun readableMb(bytes: Long): String =
        if (bytes >= 1024 * 1024) "${bytes / 1024 / 1024} MB" else "${(bytes / 1024).coerceAtLeast(1)} KB"

    /**
     * 删除一个已导入的形象（人裁 2026-12-13：删源先把派生补完为完全体再真删）。
     * 删的是当前选中的源 → 补完成功后自动切到补完的派生；删派生（无子）→ 维持退回内置。
     */
    fun deletePetForm(id: String) {
        viewModelScope.launch {
            val current = _state.value.petForm
            val currentId = if (current.contains(':')) current.substringAfter(':') else ""
            val message: String
            when (val outcome = deleteSourceWithDerivative(id)) {
                is com.meapet.mobile.live2d.PetFormStore.DeleteOutcome.Deleted -> {
                    val completedId = outcome.completedDerivedId
                    if (currentId == id) {
                        switchPetForm(if (completedId != null) "live2d:$completedId" else "")
                    }
                    message = ""
                }
                is com.meapet.mobile.live2d.PetFormStore.DeleteOutcome.CompletionFailed -> {
                    // 源与派生都没动，不切；只给回执（技术串进日志）
                    android.util.Log.w("SettingsViewModel", "删源补完失败：$id ${outcome.detail}")
                    message = text(R.string.petform_delete_complete_failed_fmt)
                }
                com.meapet.mobile.live2d.PetFormStore.DeleteOutcome.NotFound -> {
                    message = ""
                }
            }
            // 派生校准键不随形象目录走，删目录时必须显式清，否则孤儿键随备份漂在各机上
            // （pet-hitbox-debt）。id 不会跨类型撞，两把都清最诚实、本来没有的清掉也无害。
            settingsManager.removePetCalib("png:$id")
            settingsManager.removePetCalib("live2d:$id")
            _state.update { it.copy(petForms = petFormStore.installed(), petImportMessage = message.ifBlank { null }) }
        }
    }

    /**
     * 删源本体。做成 protected open 测试缝（口径同 [washSource]）：测试钉的是"删源后选中态切到
     * 补完派生"这条接线，不是补完怎么落盘（那归 PetFormWashTest）。无派生时走裸删。
     */
    protected open suspend fun deleteSourceWithDerivative(id: String): com.meapet.mobile.live2d.PetFormStore.DeleteOutcome =
        petFormStore.deleteSourceWithDerivative(id)

    /**
     * 改变选中的形象：先撤掉上一套的加载失败说明，再落盘并让渲染侧切过去。
     *
     * 红字归**选中态**管（2026-11-05 真机所见："一闪而逝"）：渲染侧加载成功时不清它——
     * 选中那套坏掉时的回落内置正是一次成功加载，在那儿清就等于把解释抹掉。
     * 只有换了选中对象这句话才到期，所以清的动作必须和 `setPetForm` 绑在一起、且**先清后 apply**
     * （反过来会把新这套自己加载失败的说明一并抹掉）。
     */
    private suspend fun switchPetForm(form: String) {
        com.meapet.mobile.live2d.PetFormLoadFailure.clear()
        settingsManager.setPetForm(form)
        com.meapet.mobile.live2d.PetFormApplier.apply(getApplication(), form)
        // 每形象校准跟着形象走（pet-hitbox-debt）：切过去之后基准矩形用的必须是**那套**的补偿值。
        applyPetCalib(form)
    }

    /**
     * 把某套形象的校准值装配进渲染侧运行时对象并同步进 UI state（pet-hitbox-debt）。
     *
     * 切形象、启动定源、备份恢复都走这里——GL 线程读 `PetPlacement`、读不了 DataStore，
     * 与全局摆位的装配是同一口径。
     */
    private fun applyPetCalib(form: String) {
        val x = settingsManager.getPetCalibX(form)
        val y = settingsManager.getPetCalibY(form)
        com.meapet.mobile.live2d.PetPlacement.setCalib(x, y)
        _state.update { it.copy(petCalibX = x, petCalibY = y) }
    }

    /** 画质档：只影响之后的导入；写入口在 SettingsManager 里夹到 [512, 2048]。 */
    fun updatePetTextureMaxEdge(edge: Int) {
        viewModelScope.launch {
            settingsManager.setPetTextureMaxEdge(edge)
            _state.update { it.copy(petImportMessage = null) }
        }
    }

    // ── 形象摆位（调位态）──────────────────────────────

    /**
     * 把状态里的摆位推给渲染侧。
     *
     * GL 线程与命中判定读的是 [com.meapet.mobile.live2d.PetPlacement]，不是 DataStore——
     * 所以调位过程中每一帧都要经这里，否则屏幕不动、只有命中框在动。
     */
    private fun publishPlacement() {
        val s = _state.value
        com.meapet.mobile.live2d.PetPlacement.applyFromSettings(
            s.petOffsetX, s.petOffsetY, s.petScale
        )
    }

    /** 进调位态：预备态（未激活）。三个全局值读回来当草稿起点（缩放不再按形象，2026-11-04 裁）。 */
    fun beginPetAdjust() {
        val startScale = settingsManager.getPetScale()
        _state.update {
            it.copy(
                petAdjusting = true,
                petAdjustArmed = false,
                heldWidgetKey = null,
                petOffsetX = settingsManager.getPetOffsetX(),
                petOffsetY = settingsManager.getPetOffsetY(),
                petScale = startScale,
            )
        }
        com.meapet.mobile.live2d.PetPlacement.setAdjustArmed(false)
        publishPlacement()
        com.meapet.mobile.live2d.PetPlacement.setAdjusting(true)
    }

    /** 长按 Live2D 成功：激活。此后才可拖可捏，T 字浮出作「长按成功」的信号。 */
    fun armPetAdjust() {
        _state.update { it.copy(petAdjustArmed = true, heldWidgetKey = null) }
        com.meapet.mobile.live2d.PetPlacement.setAdjustArmed(true)
    }

    // ── 组件摆位（抽屉添加 / 长按持有 / 拖捏 / 放下 / 删除）──────────

    /**
     * 抽屉长按拿起：组件加到**手指处**（屏幕比例中心）并落盘，**随即自动持有**（人 2026-11-08 裁）。
     *
     * 长按=拿起+持有+收起，同一根手指由 UI 根层接力拖拽，全程形态不变；
     * 点按空出，为后续组件个性化铺路；画布上长按持有已有组件的入口不变。
     * [key] 是 "id:style" 实例键（人裁 2026-11-09 变体改革）：同 (id,style) 只摆一个，
     * 同类不同样式互不挡；已在表里的键忽略——重复调用只可能是陈旧 UI，
     * 与其合并摆位（会静默改掉用户调好的位置）不如原样返回。
     *
     * 返回值 = 落表那条的实例键（custom_text 点按新增后 UI 要拿它弹编辑框，人裁 2026-12-06）；
     * 被忽略或变体不存在时返回 null——调用方据此决定要不要开编辑框。
     */
    fun addWidget(key: String, x: Float, y: Float): String? {
        val variant = com.meapet.mobile.widget.WidgetCatalog.variantByKey(key) ?: return null
        val s = _state.value
        val multiInstance = variant.id == com.meapet.mobile.widget.WidgetCatalog.CUSTOM_TEXT
        // custom_text 恒可再加（每次拿起=新增一条，人裁 2026-12-04）；其余类目同 (id,style) 只容一条，
        // 已在表里的键忽略——重复调用只可能是陈旧 UI，合并摆位会静默改掉用户调好的位置。
        if (!multiInstance && s.widgets.any { it.key == key }) return null
        val uid = if (multiInstance) nextCustomUid(s.widgets) else ""
        val placed = com.meapet.mobile.widget.WidgetPlacement(
            variant.id,
            x = com.meapet.mobile.widget.WidgetCatalog.clampPos(x),
            y = com.meapet.mobile.widget.WidgetCatalog.clampPos(y),
            scale = 1f,
            style = variant.style,
            uid = uid,
        )
        val next = s.widgets + placed
        _state.update { it.copy(widgets = next, heldWidgetKey = placed.key, petAdjustArmed = false) }
        com.meapet.mobile.live2d.PetPlacement.setAdjustArmed(false)
        viewModelScope.launch { settingsManager.setWidgets(next) }
        return placed.key
    }

    /** custom_text 的 uid：同类目里最小未用的正整数（词表守 `:`，纯数字最稳）。 */
    private fun nextCustomUid(existing: List<com.meapet.mobile.widget.WidgetPlacement>): String {
        val used = existing.filter { it.id == com.meapet.mobile.widget.WidgetCatalog.CUSTOM_TEXT }
            .mapNotNull { it.uid.toIntOrNull() }.toSet()
        var n = 1
        while (n in used) n++
        return n.toString()
    }

    /**
     * 保存一条组件的文本与外观（✎ 弹窗统一入口，widget-appearance-tuning，每组件各一份）。
     *
     * 入参全部是**存储口径**（0/0f = 未选哨兵），不在这里展开默认值——保持 JSON 往返无损、
     * 老摆位不被写成显式值。只有类目声明 supportsAppearance 的才落外观值，其余类目由 sanitize 归零。
     * 外观字段不进 dedupeKey，改外观不会产生重复条目。[text] 只 custom_text 消费。
     */
    fun updateWidgetAppearance(
        key: String,
        text: String,
        fontSp: Int,
        colorArgb: Int,
        backgroundAlpha: Float,
        boxRatio: Float,
    ) {
        val next = _state.value.widgets.map {
            if (it.key == key) {
                // 两族各自按类目声明落值（人裁 2026-12-08）：字号/比例只 supportsTextTuning 的类目吃，
                // 其余类目归零——与 sanitize 同口径，内存态与盘上态一致、渲染侧读回即基础字号/默认形状。
                val canTuneText = com.meapet.mobile.widget.WidgetCatalog.category(it.id)?.supportsTextTuning == true
                it.copy(
                    // 文本只 custom_text 消费（与 sanitize 同口径）：其余类目保留原值，不写脏字段。
                    text = if (it.id == com.meapet.mobile.widget.WidgetCatalog.CUSTOM_TEXT) text else it.text,
                    fontSizeSp = if (canTuneText) com.meapet.mobile.widget.WidgetCatalog.clampFontSizeStored(fontSp) else 0,
                    boxRatio = if (canTuneText) com.meapet.mobile.widget.WidgetCatalog.clampRatioStored(boxRatio) else 0f,
                    textColorArgb = com.meapet.mobile.widget.WidgetCatalog.clampTextColorStored(colorArgb),
                    backgroundAlpha = com.meapet.mobile.widget.WidgetCatalog.clampBackgroundAlphaStored(backgroundAlpha),
                )
            } else it
        }
        _state.update { it.copy(widgets = next) }
        viewModelScope.launch { settingsManager.setWidgets(next) }
    }

    /** 按实例键删除组件（编辑框「保存空文本」与「取消新增」都走它；垃圾桶仍走 removeHeldWidget）。 */
    fun removeWidget(key: String) {
        val before = _state.value.widgets
        val next = before.filterNot { it.key == key }
        if (next.size == before.size) return
        _state.update {
            it.copy(widgets = next, heldWidgetKey = if (it.heldWidgetKey == key) null else it.heldWidgetKey)
        }
        viewModelScope.launch { settingsManager.setWidgets(next) }
    }

    /** 长按命中组件：持有它（键="id:style"）。与持有 Live2D 互斥——T 字随之让位给组件选中框。 */
    fun holdWidget(key: String) {
        _state.update { it.copy(heldWidgetKey = key, petAdjustArmed = false) }
        com.meapet.mobile.live2d.PetPlacement.setAdjustArmed(false)
    }

    /** 拖拽持有中的组件：入参是屏幕比例增量，与存储量纲一致。 */
    fun dragWidget(key: String, deltaX: Float, deltaY: Float) {
        _state.update { st ->
            st.copy(
                widgets = st.widgets.map { w ->
                    if (w.key != key) w else w.copy(
                        x = com.meapet.mobile.widget.WidgetCatalog.clampPos(w.x + deltaX),
                        y = com.meapet.mobile.widget.WidgetCatalog.clampPos(w.y + deltaY),
                    )
                }
            )
        }
    }

    /** 捏合缩放持有中的组件（倍数叠加，夹进轨道）。 */
    fun zoomWidget(key: String, factor: Float) {
        _state.update { st ->
            st.copy(
                widgets = st.widgets.map { w ->
                    if (w.key != key) w else w.copy(
                        scale = com.meapet.mobile.widget.WidgetCatalog.clampScale(w.scale * factor)
                    )
                }
            )
        }
    }

    /** 放下（❎ 在持有组件档）：把草稿整表落盘，回到预备态。 */
    fun releaseHeldWidget() {
        val key = _state.value.heldWidgetKey ?: return
        val list = _state.value.widgets
        _state.update { it.copy(heldWidgetKey = null) }
        viewModelScope.launch { settingsManager.setWidgets(list) }
    }

    /** 垃圾桶：立即删除持有中的组件并落盘（人 2026-11-08 裁：垃圾桶=确认本身，无弹窗）。 */
    fun removeHeldWidget() {
        val key = _state.value.heldWidgetKey ?: return
        val next = _state.value.widgets.filterNot { it.key == key }
        _state.update { it.copy(widgets = next, heldWidgetKey = null) }
        viewModelScope.launch { settingsManager.setWidgets(next) }
    }

    /** 拖动手势走这里：入参是**屏幕比例增量**，与持久化的量纲一致，累加后再夹。 */
    fun dragPetOffset(deltaX: Float, deltaY: Float) {
        val p = com.meapet.mobile.live2d.PetPlacement
        val band = placementBand(_state.value.petScale)
        _state.update {
            val nx = it.petOffsetX + deltaX
            val ny = it.petOffsetY + deltaY
            it.copy(
                petOffsetX = p.clampOffset(band?.clampX(nx) ?: nx),
                petOffsetY = p.clampOffset(band?.clampY(ny) ?: ny)
            )
        }
        publishPlacement()
    }

    /**
     * 可达带要的两样：当前形态的**基准矩形**与画布尺寸。
     *
     * 做成 protected open 不是为了好看——单测里直接问 `Live2dDelegate` 会当场炸：
     * 它的构造要加载 Cubism 的 JNI，JVM 上没有那个 `.so`。生产实现就是去问渲染器。
     * 返回 null 表示拿不到几何（GL 还没起、立绘还没读出宽高比），调用方退回硬轨；
     * **不许**在这里兜一个默认带，那等于把旧的固定 ±0.4 换个名字再犯一次。
     */
    protected open fun placementGeometry(): Pair<com.meapet.mobile.live2d.PortraitFit.Rect, Pair<Int, Int>>? {
        val delegate = com.meapet.mobile.live2d.Live2dDelegate.getInstance()
        val base = delegate.baseRect() ?: return null
        val size = delegate.surfaceSize() ?: return null
        return base to size
    }

    private fun placementBand(scale: Float): com.meapet.mobile.live2d.PortraitFit.OffsetBand? {
        val (base, size) = placementGeometry() ?: return null
        return com.meapet.mobile.live2d.PortraitFit.offsetBand(base, size.first, size.second, scale)
    }

    /**
     * 捏合缩放：入参是**这一帧的倍率因子**（两指距离比），累乘后夹进 [MIN_SCALE, MAX_SCALE]。
     *
     * 存倍数而不是存目标值，是因为捏合天然是增量手势——一帧只知道自己比上一帧张开了多少。
     * 顶到上限后继续外扩不记账（夹完就是 [MAX_SCALE]），所以往回收能立刻下来，
     * 不需要先把"超出的那一段"捏回去。
     */
    fun zoomPetScale(factor: Float) {
        val p = com.meapet.mobile.live2d.PetPlacement
        val next = (_state.value.petScale * factor).coerceIn(
            com.meapet.mobile.live2d.PetPlacement.MIN_SCALE,
            com.meapet.mobile.live2d.PetPlacement.MAX_SCALE
        )
        // 用**新缩放**的带重夹偏移：身子压到下沿时露在屏里的是上缘，
        // 不重夹的话继续缩小能把整截把手一起收掉（形象整个没了）。
        val band = placementBand(next)
        _state.update {
            it.copy(
                petScale = next,
                petOffsetX = p.clampOffset(band?.clampX(it.petOffsetX) ?: it.petOffsetX),
                petOffsetY = p.clampOffset(band?.clampY(it.petOffsetY) ?: it.petOffsetY)
            )
        }
        publishPlacement()
    }

    /**
     * ❎ / 返回键的统一入口：按**当前**持有目标取档——
     * 持有组件=放下（提交摆位回预备），持有 Live2D=提交，都没持有=退出。
     *
     * 分流读 `_state.value` 而不是 UI 层组合期捕获的局部值：
     * ❎ 的 pointerInput 块捕获的是组合那一刻的 lambda，状态翻了它不重读，
     * 症状是激活态连点两下叉都走提交、永远退不出
     * （装机日志实证：两次 `fork onExit sees armed=true` 之后返回键一发 endPetAdjust 才退）。
     * 返回键那条链没事是因为 BackHandler 内部 rememberUpdatedState 总读最新。
     */
    fun pressPetAdjustFork() {
        val s = _state.value
        when {
            s.heldWidgetKey != null -> releaseHeldWidget()
            s.petAdjustArmed -> commitPetAdjust()
            else -> endPetAdjust()
        }
    }

    /**
     * 第一个 ❎（激活态下）：把草稿落盘并回到预备态。T 字随之消失，长按可再次激活。
     *
     * 激活态里返回键也等价于第一个 ❎（用户 2026-11-02 定的「返回键 = 一次 ❎」，
     * 两段式下落在当前态对应的那一档）。
     *
     * **先翻状态、后落盘**：armed 必须当场摘掉——落盘是三次挂起写，
     * 等写完再改状态的话，连点两下叉第二下仍见 armed=true，
     * 会再提交一次而永远退不出去（装机实测复现）。
     */
    fun commitPetAdjust() {
        _state.update { it.copy(petAdjustArmed = false) }
        com.meapet.mobile.live2d.PetPlacement.setAdjustArmed(false)
        val s = _state.value
        viewModelScope.launch {
            settingsManager.setPetOffsetX(s.petOffsetX)
            settingsManager.setPetOffsetY(s.petOffsetY)
            settingsManager.setPetScale(s.petScale)
        }
    }

    /**
     * 第二个 ❎（预备态下）：退出到主界面。
     *
     * 调位态里**没有"取消"**——返回键等价于一次 ❎（用户 2026-11-02 定的形态），
     * 预备态下这一按就是退出；走到这里前若还没 commit 过，磁上的草稿一并落盘
     * （预备态草稿 = 上一次 commit 的值，落盘是无害幂等）。没走到这里就进程被杀，
     * 丢的是没按 ❎ 的那次拖动，可接受。
     *
     * 与 commit 同口径：状态当场翻，落盘挂后台。
     */
    fun endPetAdjust() {
        _state.update { it.copy(petAdjusting = false, petAdjustArmed = false, heldWidgetKey = null) }
        com.meapet.mobile.live2d.PetPlacement.setAdjustArmed(false)
        com.meapet.mobile.live2d.PetPlacement.setAdjusting(false)
        publishPlacement()
        val s = _state.value
        viewModelScope.launch {
            settingsManager.setPetOffsetX(s.petOffsetX)
            settingsManager.setPetOffsetY(s.petOffsetY)
            settingsManager.setPetScale(s.petScale)
        }
    }

    /**
     * 保存当前形象的基准校准（立绘 ✎ 弹窗「保存」，pet-hitbox-debt，人裁 2026-12-11）。
     *
     * 入参是 UI 口径的**屏占比百分数**（正=向右/向下；-5 = 基准往左补半成屏宽）。
     * 存储口径仍是屏幕宽/高的比例 fraction（与全局摆位同口径，换机后同一个值成立）。
     *
     * 保存即落盘 + 立即生效（与组件 ✎ 弹窗同一口径，不吃调位草稿）：
     * 基准矩形当场跟着动，开着「显示触摸 T 字」能直接看见补偿落点。
     * 解析失败（空串/非数字）返回 false，UI 侧保留输入框给用户改。
     */
    fun savePetCalib(xPercentText: String, yPercentText: String): Boolean {
        val x = parsePercentOrNull(xPercentText) ?: return false
        val y = parsePercentOrNull(yPercentText) ?: return false
        // 存储真值而不是 state 里的订阅副本：派生键必须落在"当前选中的那套"上，
        // state 的 petForm 要等订阅流排下来才更新，读它会让人有机会抓到半新半旧。
        val form = settingsManager.getPetForm()
        val fx = com.meapet.mobile.live2d.PetPlacement.clampOffset(x / 100f)
        val fy = com.meapet.mobile.live2d.PetPlacement.clampOffset(y / 100f)
        com.meapet.mobile.live2d.PetPlacement.setCalib(fx, fy)
        _state.update { it.copy(petCalibX = fx, petCalibY = fy) }
        viewModelScope.launch {
            settingsManager.setPetCalibX(form, fx)
            settingsManager.setPetCalibY(form, fy)
        }
        return true
    }

    private fun parsePercentOrNull(raw: String): Float? {
        val t = raw.trim()
        if (t.isEmpty()) return null
        // 容忍用户手滑带 %（"5%" 与 "5" 同义），其余非数字一律拒。
        return t.removeSuffix("%").trim().toFloatOrNull()
    }

    /**
     * 复位：全局偏移与全局缩放一起回默认，并**立刻落盘**。
     *
     * 必须连持久化一起清——只改显示的话下次启动又回来，等于没复位。
     */
    fun resetPetPlacement() {
        viewModelScope.launch {
            settingsManager.setPetOffsetX(0f)
            settingsManager.setPetOffsetY(0f)
            settingsManager.setPetScale(1f)
            _state.update {
                it.copy(
                    petOffsetX = 0f, petOffsetY = 0f, petScale = 1f,
                    petForms = petFormStore.installed(),
                    petAdjusting = false,
                    petAdjustArmed = false,
                    heldWidgetKey = null,
                )
            }
            com.meapet.mobile.live2d.PetPlacement.setAdjustArmed(false)
            com.meapet.mobile.live2d.PetPlacement.setAdjusting(false)
            publishPlacement()
        }
    }

    /**
     * 窗口结束（到期 / 被新操作顶掉）：丢弃快照并执行延迟清理。
     *
     * 目前只有壁纸需要清理——文件在窗口内一直保留，确认用户不会再撤销后才删。
     */
    private fun finalizePending() {
        val undo = _state.value.pendingUndo ?: return
        _state.update { it.copy(pendingUndo = null) }
        if (undo is SettingsUndo.ClearWallpaper) {
            viewModelScope.launch(ioDispatcher) { container.wallpaperStore.clearAll() }
        }
    }

    private fun endUndoWindow() {
        undoTimer?.cancel()
        undoTimer = null
    }

    private fun nextUndoId(): Long = ++undoSeq

    private fun nextUndoDeadline(): Long = SystemClock.elapsedRealtime() + undoWindow

    /** 更新背景壁纸模糊强度（0~1，0 = 不模糊）。 */
    fun updateWallpaperBlur(blur: Double) {
        viewModelScope.launch { settingsManager.setWallpaperBlur(blur) }
    }

    /** 斜杠预览弹层底色不透明度（0.6~1.0）。 */
    fun updateSlashPreviewAlpha(alpha: Double) {
        viewModelScope.launch { settingsManager.setSlashPreviewAlpha(alpha) }
    }

    /**
     * 更新悬浮窗矩形的长宽比（两边各一个数，落盘只取商）。
     *
     * 只写比例两格，高与立绘高原样留着——大小不归这一页管（三指捏窗、两指捏立绘）。
     */
    fun updateOverlayRatio(w: Float, h: Float) {
        viewModelScope.launch { settingsManager.updateOverlayWinSpec(ratioW = w, ratioH = h) }
    }

    /** 启用自动：比例跟随量测到的立绘长宽比。取消勾选不清任何已存的数。 */
    fun updateOverlayWinAuto(enabled: Boolean) {
        viewModelScope.launch { settingsManager.updateOverlayWinSpec(auto = enabled) }
    }

    /** 悬浮窗「跟随手指」开关。 */
    fun updateOverlayTouchFollow(enabled: Boolean) {
        viewModelScope.launch { settingsManager.setOverlayTouchFollow(enabled) }
    }

    /** 悬浮窗「触摸穿透锁定」开关（悬浮窗服务订阅后重建窗口换 FLAG_NOT_TOUCHABLE）。 */
    fun updateOverlayTouchLocked(locked: Boolean) {
        viewModelScope.launch { settingsManager.setOverlayTouchLocked(locked) }
    }

    // ── 识屏 ──────────────────────────────────────────

    /**
     * 切换识屏总开关（默认关）。
     *
     * 顺序是"关着 → 用户亲手拨开 → 才可能读"：关着时闸对任何前台事件都判 MASTER_OFF，
     * 服务即便在系统层启用也不读。这里只落盘开关，不代为启用无障碍服务（那须用户去系统设置）。
     */
    fun updateScreenRecognitionEnabled(enabled: Boolean) {
        viewModelScope.launch { settingsManager.setScreenRecognitionEnabled(enabled) }
    }

    fun updateScreenRecognitionIntervalSec(sec: Int) {
        viewModelScope.launch { settingsManager.setScreenRecognitionIntervalSec(sec.coerceAtLeast(1)) }
    }

    fun updateScreenRecognitionJitterSec(sec: Int) {
        viewModelScope.launch { settingsManager.setScreenRecognitionJitterSec(sec.coerceAtLeast(0)) }
    }

    /**
     * 图像通道（OCR）子开关——截屏像素 + 端侧识字。默认关：总开关开也只走文本通道读节点文字；
     * 打开后才允许在文字读空时截取当前屏幕像素、在本地识别。关闭时下一次识屏即短路，不再取帧。
     */
    fun updateScreenOcrEnabled(enabled: Boolean) {
        viewModelScope.launch { settingsManager.setScreenOcrEnabled(enabled) }
    }

    /**
     * 启用识图（整屏直发）——第三级隐私面：把整屏画面发给你配置的 API，像素**离开设备**。
     * 切换开关会清零失败计数（重开＝重新试探云端）。
     */
    fun updateScreenVisionEnabled(enabled: Boolean) {
        viewModelScope.launch {
            settingsManager.setScreenVisionEnabled(enabled)
            // 重开＝重新试探：把上一轮探测结论也清掉，逼用户（或下次探测）重新确认能力。
            if (enabled) _state.update { it.copy(visionProbeMessage = null) }
        }
    }

    /** 手动改「聊天模型支持识图」（探测会自动置位；置位后「云端识图模型」档置灰）。 */
    fun updateScreenVisionChatModel(supported: Boolean) {
        viewModelScope.launch {
            settingsManager.setScreenVisionChatModel(supported)
            // 二选一：打开云端这一档，本地那路自动关（人 2026-11-06 裁）
            val localNow = settingsManager.isScreenLocalVisionEnabled()
            val localNext = localVisionAfterCloudOn(supported, localNow)
            if (localNext != localNow) settingsManager.setScreenLocalVisionEnabled(localNext)
        }
    }

    /** 云端识图模型名（同构两模型支）。 */
    fun updateScreenVisionModel(model: String) {
        viewModelScope.launch { settingsManager.setScreenVisionModel(model) }
    }

    /** 桌宠名（UI 文案专名）；失焦保存，空值由落盘侧清洗成回落。 */
    fun savePetName(name: String) {
        viewModelScope.launch {
            if (name == settingsManager.getPetName()) return@launch
            settingsManager.setPetName(name)
        }
    }

    /** 周期自动触发开关（默认关；熄屏跳过且不发声、失败静默）。 */
    fun updateScreenAutoTriggerEnabled(enabled: Boolean) {
        viewModelScope.launch { settingsManager.setScreenAutoTriggerEnabled(enabled) }
    }

    /** 勾选「用单独的识图模型」——两模型支只认这个勾选，不看输入框是否留有名。 */
    fun updateScreenVisionTwoModel(enabled: Boolean) {
        viewModelScope.launch {
            settingsManager.setScreenVisionTwoModel(enabled)
            val localNow = settingsManager.isScreenLocalVisionEnabled()
            val localNext = localVisionAfterCloudOn(enabled, localNow)
            if (localNext != localNow) settingsManager.setScreenLocalVisionEnabled(localNext)
        }
    }

    /** 从本地 zip 导入 SmolVLM2 三件套 + 词表；导入前释放旧引擎。 */
    fun importSmolVlmModelZip(uri: android.net.Uri) {
        viewModelScope.launch {
            container.releaseSmolVlmEngine()
            smolVlmModelManager.importFromZip(uri)
        }
    }

    /** 删除本地识图模型（引擎随之释放）。 */
    fun deleteSmolVlmModel() {
        viewModelScope.launch {
            container.releaseSmolVlmEngine()
            smolVlmModelManager.deleteModel()
        }
    }

    /**
     * 从本地 zip 资源包手动导入 PP-OCRv4 模型（det/rec/dict 三件）。
     * 导入前先释放旧引擎，避免旧 session 占用即将被覆盖的模型文件。
     */
    fun importPpOcrModelZip(uri: android.net.Uri) {
        viewModelScope.launch {
            container.releaseOcrEngine()
            ppOcrModelManager.importFromZip(uri)
        }
    }

    /** 删除 OCR 模型并关掉图像通道子开关（引擎随之释放）。 */
    fun deletePpOcrModel() {
        viewModelScope.launch {
            container.releaseOcrEngine()
            ppOcrModelManager.deleteModel()
            settingsManager.setScreenOcrEnabled(false)
        }
    }

    /**
     * 语义嵌入功能开关。与识屏两开关同形：关掉只挡生效，不动其他配置。
     * 默认值相反（无记录=开，检索主路没有"装了还要第二下打开"的空窗），消毒在 SettingsManager。
     */
    fun updateEmbeddingEnabled(enabled: Boolean) {
        viewModelScope.launch { settingsManager.setEmbeddingEnabled(enabled) }
    }

    /**
     * 从本地 zip 导入语义嵌入模型。先释放旧引擎再换文件（引擎常驻，同 OCR/VLM）。
     *
     * 导入成功后回填向量（fire-and-forget，导入不等它）——原先这条挂在 DLC 包导入的
     * onSuccess 上，容器随步 7 退役，落点搬到本页独立导入口。开关关 = 包惰性：
     * 回填等拨回开再由 warmUp 补，不在导入后空烧 CPU。
     */
    fun importEmbeddingModelZip(uri: android.net.Uri) {
        viewModelScope.launch {
            container.releaseEmbeddingEngine()
            val result = embeddingModelManager.importFromZip(uri)
            if (result.isFailure || !settingsManager.isEmbeddingEnabled()) return@launch
            container.applicationScope.launch {
                runCatching { container.embeddingIndexer.backfillAll(container.knowledgeStore) }
                    .onFailure { e ->
                        android.util.Log.w("SettingsViewModel", "嵌入模型导入后回填失败（下次启动再补）", e)
                    }
            }
        }
    }

    /**
     * 删除嵌入模型：删模型资源、释放引擎；**向量不动**——同模型同维度再导入时向量仍然有效，
     * 索引快照里多着的行对不上号的事件自然不参与（回填时清理）。
     * （原 `unloadDlcEmbeddingPack` 的口径，随 DLC 页嵌入行撤出改成本页独立入口。）
     */
    fun deleteEmbeddingModel() {
        viewModelScope.launch {
            container.releaseEmbeddingEngine()
            embeddingModelManager.deleteModel()
        }
    }

    /** 端侧语音识别功能开关：关掉只是按住说话不生效，导入态与按钮显隐都不受它决定。 */
    fun updateAsrMainEnabled(enabled: Boolean) {
        viewModelScope.launch { settingsManager.setAsrMainEnabled(enabled) }
    }

    /** 从本地 zip 导入 ASR 三件套（Paraformer + tokens + VAD）。 */
    fun importAsrModelZip(uri: android.net.Uri) {
        viewModelScope.launch { asrModelManager.importFromZip(uri) }
    }

    /** 删除 ASR 模型（引擎不常驻，无需先释放）。 */
    fun deleteAsrModel() {
        viewModelScope.launch { asrModelManager.deleteModel() }
    }

    /** 从本地 zip 导入端侧翻译模型五件套（Hy-MT3 q4f16）。 */
    fun importTranslationModelZip(uri: android.net.Uri) {
        viewModelScope.launch { translationModelManager.importFromZip(uri) }
    }

    /** 删除端侧翻译模型（引擎按次构造、用完即 close，无需先释放）。 */
    fun deleteTranslationModel() {
        viewModelScope.launch { translationModelManager.deleteModel() }
    }

    /** 本地识图子开关（端侧 SmolVLM2 给画面补一句描述）。 */
    fun updateScreenLocalVisionEnabled(enabled: Boolean) {
        viewModelScope.launch {
            settingsManager.setScreenLocalVisionEnabled(enabled)
            // 二选一：打开本地，云端两档自动关
            val (chat, two) = cloudFlagsAfterLocalOn(
                enabled, settingsManager.isScreenVisionChatModel(), settingsManager.isScreenVisionTwoModel()
            )
            if (chat != settingsManager.isScreenVisionChatModel()) settingsManager.setScreenVisionChatModel(chat)
            if (two != settingsManager.isScreenVisionTwoModel()) settingsManager.setScreenVisionTwoModel(two)
        }
    }

    /**
     * 探测当前聊天模型能否识图（裁单 46①）。
     * 通过 ⇒ 自动勾「聊天模型支持识图」（并把云端识图模型档置灰）；不通过 ⇒ 保持本地，不改配置；
     * 判不了（网络/鉴权）⇒ 只提示，不改配置。
     */
    fun startVisionProbe() {
        if (_state.value.visionProbeRunning) return
        viewModelScope.launch {
            _state.update { it.copy(visionProbeRunning = true, visionProbeMessage = null) }
            val outcome = VisionProbe.probe(
                container.apiClient,
                settingsManager.getModel(),
                ::text,
                container.aiLanguage
            )
            val message = when (outcome) {
                is VisionProbeOutcome.Supported -> {
                    settingsManager.setScreenVisionChatModel(true)
                    text(R.string.settings_vision_probe_supported)
                }
                is VisionProbeOutcome.Unsupported ->
                    text(
                        R.string.settings_vision_probe_unsupported_fmt,
                        outcome.detail?.let { text(R.string.settings_vision_probe_detail_fmt, it) } ?: ""
                    )
                is VisionProbeOutcome.Failed ->
                    text(R.string.settings_vision_probe_failed_fmt, outcome.message)
            }
            _state.update { it.copy(visionProbeRunning = false, visionProbeMessage = message) }
        }
    }

    /**
     * 黑名单逐条增删——排除某 App＝加入黑名单（绝对不看）；取消排除＝移出。
     * 传入 [label] 供原子写入显示名缓存，好让「已排除」一节在枚举失败时仍能显示名字。
     */
    fun setAppExcluded(packageName: String, label: String, excluded: Boolean) {
        viewModelScope.launch {
            settingsManager.setScreenRecognitionBlacklistEntry(packageName, label, excluded)
        }
    }

    /**
     * 重新读取前台检测服务的两个事实（用户从无障碍设置返回后调用）：系统那一格开没开、
     * 服务在本进程绑上没有。分开读是因为它们会分开坏——授权在而 `system_server` 占满
     * service connection 时，只有第二个是 false。
     */
    fun refreshScreenRecognitionServiceEnabled() {
        val enabled = isScreenRecognitionServiceEnabled()
        val bound = isScreenRecognitionServiceBound()
        _state.update { it.copy(screenRecServiceEnabled = enabled, screenRecServiceBound = bound) }
    }

    /**
     * 经 Shizuku 补救识屏无障碍（设置页「启动无障碍」按钮）：补写授权串+回读校验后刷新三态读数。
     * 返回是否补成/已连上，供 UI 给用户明确反馈——显式动作不静默。
     */
    suspend fun rescueScreenA11y(): Boolean {
        val outcome = container.screenRecognitionController.rescueA11y()
        refreshScreenRecognitionServiceEnabled()
        return outcome == com.meapet.mobile.shizuku.ShizukuA11y.Outcome.ENABLED ||
            outcome == com.meapet.mobile.shizuku.ShizukuA11y.Outcome.ALREADY_ON
    }

    /** 按需加载可启动应用清单（黑名单页进入时调用；IO 线程枚举，避免主线程读盘）。 */
    fun loadLaunchableApps() {
        viewModelScope.launch(Dispatchers.IO) {
            _launchableAppsLoaded.value = false
            val apps = runCatching {
                com.meapet.mobile.screen.InstalledAppLister.listLaunchableApps(getApplication())
            }.getOrDefault(emptyList())
            _launchableApps.value = apps
            _launchableAppsLoaded.value = true
        }
    }

    /** 下载 TTS 模型（6 个文件）。地址未配置则进入 Error 提示。 */
    fun downloadTtsModel() {
        viewModelScope.launch {
            val files = ttsModelManager.buildDownloadFiles(container.config.ttsModelBaseUrl)
            // 已有旧引擎时先置非就绪再释放：避免释放等待在途合成期间新回复继续合成，
            // 在模型文件被逐个替换的过程中重建 OfflineTts。无模型时等价空操作。
            ttsModelManager.markMutating()
            container.ttsManager.releaseEngine()
            ttsModelManager.download(files)
        }
    }

    /**
     * 从本地 zip 资源包手动导入 TTS 模型（绕过 GitHub 下载）。
     * 导入前先置非就绪并释放引擎，避免旧 session 占用即将被覆盖的模型文件。
     */
    fun importTtsModelZip(uri: android.net.Uri) {
        viewModelScope.launch {
            // 顺序不可换：先关 speak 门禁，再等 releaseEngine 结束在途合成，
            // 否则等待窗口内新回复仍会重建引擎并读到正在被替换的模型目录
            ttsModelManager.markMutating()
            container.ttsManager.releaseEngine()
            ttsModelManager.importFromZip(uri)
        }
    }

    /** 删除模型，并强制关闭两个语音开关。 */
    fun deleteTtsModel() {
        viewModelScope.launch {
            // 先置非就绪（门禁失效）+ 停播并关闭 OfflineTts session（75MB 模型 + 8.9MB lexicon 的
            // native 内存），再删磁盘文件，避免 releaseEngine 等待窗口内有新合成重建引擎
            ttsModelManager.markMutating()
            container.ttsManager.releaseEngine()
            ttsModelManager.deleteModel()
            settingsManager.setTtsMainEnabled(false)
            settingsManager.setTtsOverlayEnabled(false)
        }
    }

    /**
     * 用当前表单里的 Key / URL 拉取模型列表。
     *
     * 会先把 Key、URL 落盘并重建客户端（与后续聊天共用同一配置），
     * 再用临时客户端请求 `{base}/models`，避免依赖 lazy 初始化时机。
     */
    fun fetchModels(apiKey: String, apiUrl: String) {
        // 本地模型（Ollama / LM Studio 等）不需要 API Key，允许留空直接拉取
        if (apiUrl.isBlank()) {
            _state.update { it.copy(modelsError = text(R.string.settings_models_need_url)) }
            return
        }
        viewModelScope.launch {
            _state.update {
                it.copy(isLoadingModels = true, modelsError = null)
            }
            // 先落盘当前表单值（一次写全五键，闸门），保证后续聊天与拉取用同一配置
            val cur = settingsManager.currentSelection()
            if (apiKey != cur.apiKey || apiUrl != cur.apiUrl) {
                settingsManager.writeCurrentSelection(cur.copy(apiKey = apiKey, apiUrl = apiUrl))
            }
            container.reloadClient()

            val result = withContext(Dispatchers.IO) {
                val client = OpenAiCompatibleClient(apiKey = apiKey, baseUrl = apiUrl, text = ::text)
                try {
                    Result.success(ApiResponse.modelIds(client.listModels()))
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Result.failure(e)
                } finally {
                    client.close()
                }
            }

            result.fold(
                onSuccess = { ids ->
                    if (ids.isEmpty()) {
                        _state.update {
                            it.copy(
                                availableModels = emptyList(),
                                isLoadingModels = false,
                                modelsError = text(R.string.settings_models_empty)
                            )
                        }
                    } else {
                        _state.update {
                            it.copy(
                                availableModels = ids,
                                isLoadingModels = false,
                                modelsError = null
                            )
                        }
                    }
                },
                onFailure = { e ->
                    val message = when (e) {
                        // ApiException.message 已是友好提示（401 → 提示填 Key）
                        is ApiException -> e.message
                        else -> e.message?.takeIf { it.isNotBlank() } ?: text(R.string.settings_models_fetch_failed)
                    }
                    _state.update {
                        it.copy(
                            isLoadingModels = false,
                            modelsError = message
                        )
                    }
                }
            )
        }
    }

    /** 从拉取结果中选中一个模型，写回本地设置。 */
    fun selectModel(model: String) {
        viewModelScope.launch {
            if (model == settingsManager.getModel()) return@launch
            // DSH 对齐（reasoning-effort-dsh-align）：切模型时按新模型能力重算 effort——
            // 旧模型选的 wire 值若不在新模型合法集合内就归 off，避免请求时撞 400。
            val cur = settingsManager.currentSelection()
            val store = containerProviderStore
            val providerId = store.providerForModel(model)?.id
            val effort = if (cur.effort.isEmpty() || providerId == null) cur.effort
            else if (cur.effort in store.effortsFor(providerId, model).values) cur.effort
            else ""
            settingsManager.writeCurrentSelection(cur.copy(model = model, effort = effort))
        }
    }

    /**
     * 供应商页「获取模型列表」：按表单当前 URL/key 拉取该服务的模型 id，**不写全局设置**。
     * 与 [fetchModels]（全局单份配置）分开——这里拉的是正在编辑的 provider 的端点。
     * 失败原因由 onError 回传给 UI 显示，不污染全局 modelsError。
     */
    fun fetchProviderModelIds(
        apiKey: String,
        apiUrl: String,
        onResult: (List<com.meapet.mobile.client.model.DiscoveredModel>) -> Unit,
        onError: (String) -> Unit,
        providerId: String? = null,
    ) {
        // dsh：内置 catalog 收录的 provider 直接从 catalog 答，不发包（携带端点不披露的容量/能力）
        if (providerId != null) {
            val preset = containerModelCatalog.preset(providerId)
            if (preset != null && preset.models.isNotEmpty()) {
                onResult(preset.models.map { m ->
                    com.meapet.mobile.client.model.DiscoveredModel(
                        id = m.id, name = m.name,
                        contextWindow = m.context, maxTokens = m.output,
                    )
                })
                return
            }
        }
        if (apiUrl.isBlank()) {
            onError(text(R.string.settings_models_need_url))
            return
        }
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                val client = OpenAiCompatibleClient(apiKey = apiKey, baseUrl = apiUrl, text = ::text)
                try {
                    Result.success(ApiResponse.discoveredModels(client.listModels()))
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Result.failure(e)
                } finally {
                    client.close()
                }
            }
            result.fold(
                onSuccess = { ids -> if (ids.isEmpty()) onError(text(R.string.settings_models_empty)) else onResult(ids) },
                onFailure = { e ->
                    onError(
                        when (e) {
                            is ApiException -> e.message?.takeIf { it.isNotBlank() } ?: text(R.string.settings_models_fetch_failed)
                            else -> e.message?.takeIf { it.isNotBlank() } ?: text(R.string.settings_models_fetch_failed)
                        }
                    )
                },
            )
        }
    }

    fun dismissModelsError() {
        _state.update { it.copy(modelsError = null) }
    }

    // ── 工具 ──────────────────────────────────────────

    private fun maskApiKey(key: String): String {
        if (key.length <= 8) return "****"
        return "${key.take(4)}****${key.takeLast(4)}"
    }
}
