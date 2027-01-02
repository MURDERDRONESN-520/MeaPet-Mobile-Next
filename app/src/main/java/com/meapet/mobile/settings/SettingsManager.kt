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

package com.meapet.mobile.settings

import android.content.Context
import android.util.Log
import com.meapet.mobile.client.model.ProtocolKind
import com.meapet.mobile.settings.CurrentSelection
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.doublePreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * 应用设置管理器。
 *
 * 基于 DataStore 的键值持久化，所有操作通过 Flow 暴露，
 * UI 层可响应式订阅变更。
 *
 * 同步 getter 读取的是构造时在 IO 协程里预热、并持续跟随 DataStore 变更的
 * 内存快照，全程不产生磁盘 IO；进程启动后快照尚未就绪的极短窗口内，读取
 * 退化为空快照（各 getter 落到 [SettingsKeys.Defaults]），绝不阻塞主线程。
 * 首帧主题等需要真实值的场景由对应的 Flow（如 MainActivity 的主题订阅）
 * 在快照就绪后自动修正。
 *
 * 该模块**不依赖**任何其他模块，可独立测试。
 *
 * @param context Application Context
 * @param dataKeyProvider 常驻加密密钥档（null=值级不加密，明文时代全部行为不变；
 *   API Key 读写经 [com.meapet.mobile.security.ValueCipher] 透明编解码）
 */
class SettingsManager(
    context: Context,
    private val dataKeyProvider: com.meapet.mobile.security.DataKeyProvider? = null,
    /** 当前 AI 语种 provider（i18n L4-B）：systemPromptFlow 按「键缺席 = 出厂跟随语言」解析展示。 */
    private val aiLanguageProvider: () -> com.meapet.mobile.i18n.AiLanguage = { com.meapet.mobile.i18n.AiLanguage.ZH },
) : com.meapet.mobile.security.ApiKeySettings {

    private val dataStore = context.appDataStore

    /** 设置项内存快照（跟随 DataStore 变更；null = 尚未完成首次加载）。 */
    @Volatile
    private var cachedPrefs: Preferences? = null

    private val cacheScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** 首次快照就绪信号；预热失败或流结束时同样完成，避免等待方永久挂起。 */
    private val loadedSignal = CompletableDeferred<Unit>()

    init {
        // 构造即预热：首次加载后持续订阅，保证快照与磁盘一致
        cacheScope.launch {
            dataStore.data
                .catch { e -> Log.w(TAG, "settings warm-up failed: ${e.message}") }
                .collect { prefs ->
                    cachedPrefs = prefs
                    loadedSignal.complete(Unit)
                }
            loadedSignal.complete(Unit)
        }
    }

    companion object {
        private const val TAG = "SettingsManager"
        // 黑名单显示名缓存的分隔符：包名与 label 拼成一个字符串存进 StringSet。
        // 用 NUL——它不会出现在 Android 包名或应用显示名里。
        private const val LABEL_SEP = '\u0000'
    }

    // ── Keys ──────────────────────────────────────────

    private val KEY_API_KEY = stringPreferencesKey(SettingsKeys.API_KEY)
    private val KEY_API_URL = stringPreferencesKey(SettingsKeys.API_URL)
    private val KEY_MODEL = stringPreferencesKey(SettingsKeys.MODEL)
    private val KEY_PROTOCOL = stringPreferencesKey(SettingsKeys.PROTOCOL)
    private val KEY_REASONING_EFFORT = stringPreferencesKey(SettingsKeys.REASONING_EFFORT)
    private val KEY_TEMPERATURE = doublePreferencesKey(SettingsKeys.TEMPERATURE)
    private val KEY_MAX_TOKENS = intPreferencesKey(SettingsKeys.MAX_TOKENS)
    private val KEY_CONTEXT_WINDOW_TOKENS = intPreferencesKey(SettingsKeys.CONTEXT_WINDOW_TOKENS)
    private val KEY_ENABLE_MEMORY = booleanPreferencesKey(SettingsKeys.ENABLE_MEMORY)
    private val KEY_MEMORY_MODE = stringPreferencesKey(SettingsKeys.MEMORY_MODE)

    // ── 联网搜索（四档滑条：off/deepseek/anysearch/custom）──
    private val KEY_WEB_SEARCH_PROVIDER = stringPreferencesKey(SettingsKeys.WEB_SEARCH_PROVIDER)
    private val KEY_WEB_SEARCH_ANYSEARCH_KEY = stringPreferencesKey(SettingsKeys.WEB_SEARCH_ANYSEARCH_KEY)
    // ── MCP（远程工具服务器）：配置 JSON 随设置包；token 是 mcp_token_<id> 派生键 ──
    private val KEY_MCP_SERVERS = stringPreferencesKey(SettingsKeys.MCP_SERVERS)
    // ── 联网搜索自定义档（独立于 DeepSeek / AnySearch）──
    private val KEY_WEB_SEARCH_CUSTOM_PROTOCOL =
        stringPreferencesKey(SettingsKeys.WEB_SEARCH_CUSTOM_PROTOCOL)
    private val KEY_WEB_SEARCH_CUSTOM_ENDPOINT =
        stringPreferencesKey(SettingsKeys.WEB_SEARCH_CUSTOM_ENDPOINT)
    private val KEY_WEB_SEARCH_CUSTOM_KEY =
        stringPreferencesKey(SettingsKeys.WEB_SEARCH_CUSTOM_KEY)
    private val KEY_ENABLE_KNOWLEDGE = booleanPreferencesKey(SettingsKeys.ENABLE_KNOWLEDGE)
    private val KEY_KNOWLEDGE_CLOUD_SWEEP_ACKED =
        booleanPreferencesKey(SettingsKeys.KNOWLEDGE_CLOUD_SWEEP_ACKED)
    private val KEY_KNOWLEDGE_GEN_ACKED = booleanPreferencesKey(SettingsKeys.KNOWLEDGE_GEN_ACKED)
    private val KEY_ENABLE_DIARY_GENERATION = booleanPreferencesKey(SettingsKeys.ENABLE_DIARY_GENERATION)
    private val KEY_ENABLE_DAILY_OPENING = booleanPreferencesKey(SettingsKeys.ENABLE_DAILY_OPENING)
    private val KEY_DAILY_OPENING_ACKED = booleanPreferencesKey(SettingsKeys.DAILY_OPENING_ACKED)
    private val KEY_DAILY_OPENING_RSS_URLS = stringPreferencesKey(SettingsKeys.DAILY_OPENING_RSS_URLS)
    private val KEY_OPENING_LAST_DATE = stringPreferencesKey(SettingsKeys.OPENING_LAST_DATE)
    private val KEY_OPENING_FALLBACK_PICK = stringPreferencesKey(SettingsKeys.OPENING_FALLBACK_PICK)
    // self-initiative M2（talkNow 实例，I4/I5 人裁 2026-12-27）
    private val KEY_TALK_NOW_ENABLED = booleanPreferencesKey(SettingsKeys.TALK_NOW_ENABLED)
    private val KEY_TALK_NOW_ACKED = booleanPreferencesKey(SettingsKeys.TALK_NOW_ACKED)
    private val KEY_TALK_NOW_INTERVAL_SEC = intPreferencesKey(SettingsKeys.TALK_NOW_INTERVAL_SEC)
    private val KEY_TALK_NOW_JITTER_SEC = intPreferencesKey(SettingsKeys.TALK_NOW_JITTER_SEC)
    private val KEY_TALK_NOW_ON_LAUNCH = booleanPreferencesKey(SettingsKeys.TALK_NOW_ON_LAUNCH)
    private val KEY_TALK_NOW_DAILY_CAP = intPreferencesKey(SettingsKeys.TALK_NOW_DAILY_CAP)
    private val KEY_ENABLE_AUTO_SUMMARY = booleanPreferencesKey(SettingsKeys.ENABLE_AUTO_SUMMARY)
    private val KEY_SUMMARY_INTERVAL = intPreferencesKey(SettingsKeys.SUMMARY_INTERVAL)
    private val KEY_EXCHANGE_COUNT = intPreferencesKey(SettingsKeys.EXCHANGE_COUNT)
    private val KEY_SYSTEM_PROMPT = stringPreferencesKey(SettingsKeys.SYSTEM_PROMPT)
    private val KEY_THEME_MODE = stringPreferencesKey(SettingsKeys.THEME_MODE)
    private val KEY_APP_LANGUAGE = stringPreferencesKey(SettingsKeys.APP_LANGUAGE)
    private val KEY_ENABLE_DYNAMIC_COLOR = booleanPreferencesKey(SettingsKeys.ENABLE_DYNAMIC_COLOR)
    private val KEY_COLOR_PRESET = stringPreferencesKey(SettingsKeys.COLOR_PRESET)
    private val KEY_FIRST_LAUNCH = booleanPreferencesKey(SettingsKeys.FIRST_LAUNCH)
    private val KEY_TTS_MAIN_ENABLED = booleanPreferencesKey(SettingsKeys.TTS_MAIN_ENABLED)
    private val KEY_TTS_OVERLAY_ENABLED = booleanPreferencesKey(SettingsKeys.TTS_OVERLAY_ENABLED)
    private val KEY_TTS_LENGTH_SCALE = doublePreferencesKey(SettingsKeys.TTS_LENGTH_SCALE)
    private val KEY_TTS_DIARY_AUTO_READ = booleanPreferencesKey(SettingsKeys.TTS_DIARY_AUTO_READ)
    private val KEY_TTS_SKIP_PARENTHESES = booleanPreferencesKey(SettingsKeys.TTS_SKIP_PARENTHESES)
    private val KEY_CHAT_BUBBLE_ALPHA = doublePreferencesKey(SettingsKeys.CHAT_BUBBLE_ALPHA)
    private val KEY_SLASH_PREVIEW_ALPHA = doublePreferencesKey(SettingsKeys.SLASH_PREVIEW_ALPHA)
    private val KEY_ENABLE_AUTO_UPDATE_CHECK = booleanPreferencesKey(SettingsKeys.ENABLE_AUTO_UPDATE_CHECK)
    private val KEY_ENABLE_CLICK_POETRY = booleanPreferencesKey(SettingsKeys.ENABLE_CLICK_POETRY)
    private val KEY_CLICK_POETRY_PRIVACY_ACKED = booleanPreferencesKey(SettingsKeys.CLICK_POETRY_PRIVACY_ACKED)
    private val KEY_ENABLE_CLICK_POETRY_SEARCH = booleanPreferencesKey(SettingsKeys.ENABLE_CLICK_POETRY_SEARCH)
    private val KEY_CLICK_POETRY_SEARCH_PRIVACY_ACKED = booleanPreferencesKey(SettingsKeys.CLICK_POETRY_SEARCH_PRIVACY_ACKED)
    private val KEY_CLICK_POETRY_SEARCH_KEYWORDS = stringPreferencesKey(SettingsKeys.CLICK_POETRY_SEARCH_KEYWORDS)
    private val KEY_CLICK_POETRY_SEARCH_PROBABILITY = intPreferencesKey(SettingsKeys.CLICK_POETRY_SEARCH_PROBABILITY)
    private val KEY_DEVELOPER_MODE_ENABLED = booleanPreferencesKey(SettingsKeys.DEVELOPER_MODE_ENABLED)
    private val KEY_CLICK_POETRY_PROBABILITY = intPreferencesKey(SettingsKeys.CLICK_POETRY_PROBABILITY)
    private val KEY_SHOW_TAP_ZONES = booleanPreferencesKey(SettingsKeys.SHOW_TAP_ZONES)
    private val KEY_WALLPAPER_PATH = stringPreferencesKey(SettingsKeys.WALLPAPER_PATH)
    private val KEY_WALLPAPER_BLUR = doublePreferencesKey(SettingsKeys.WALLPAPER_BLUR)
    private val KEY_PET_FORM = stringPreferencesKey(SettingsKeys.PET_FORM)
    private val KEY_PET_NAME = stringPreferencesKey(SettingsKeys.PET_NAME)
    private val KEY_OVERLAY_WIN_RATIO_W = floatPreferencesKey(SettingsKeys.OVERLAY_WIN_RATIO_W)
    private val KEY_OVERLAY_WIN_RATIO_H = floatPreferencesKey(SettingsKeys.OVERLAY_WIN_RATIO_H)
    private val KEY_OVERLAY_WIN_H_DP = floatPreferencesKey(SettingsKeys.OVERLAY_WIN_H_DP)
    private val KEY_OVERLAY_ART_H_DP = floatPreferencesKey(SettingsKeys.OVERLAY_ART_H_DP)
    private val KEY_OVERLAY_WIN_AUTO = booleanPreferencesKey(SettingsKeys.OVERLAY_WIN_AUTO)
    private val KEY_OVERLAY_CONTENT_PROBE_DONE = booleanPreferencesKey(SettingsKeys.OVERLAY_CONTENT_PROBE_DONE)
    private val KEY_OVERLAY_TOUCH_FOLLOW = booleanPreferencesKey(SettingsKeys.OVERLAY_TOUCH_FOLLOW)
    private val KEY_OVERLAY_TOUCH_LOCKED = booleanPreferencesKey(SettingsKeys.OVERLAY_TOUCH_LOCKED)
    // self-initiative I7（人裁 2026-12-28）：复活档 + 「上次窗在」旗标
    private val KEY_OVERLAY_LAST_PRESENT = booleanPreferencesKey(SettingsKeys.OVERLAY_LAST_PRESENT)
    private val KEY_OVERLAY_REVIVE_MODE = stringPreferencesKey(SettingsKeys.OVERLAY_REVIVE_MODE)
    private val KEY_AVATAR = stringPreferencesKey(SettingsKeys.AVATAR)
    private val KEY_SHOW_AVATAR = booleanPreferencesKey(SettingsKeys.SHOW_AVATAR)
    private val KEY_PET_TEXTURE_MAX_EDGE = intPreferencesKey(SettingsKeys.PET_TEXTURE_MAX_EDGE)
    private val KEY_PET_OFFSET_X = floatPreferencesKey(SettingsKeys.PET_OFFSET_X)
    private val KEY_PET_OFFSET_Y = floatPreferencesKey(SettingsKeys.PET_OFFSET_Y)
    private val KEY_PET_SCALE = floatPreferencesKey(SettingsKeys.PET_SCALE)
    private val KEY_WIDGETS = stringPreferencesKey(SettingsKeys.WIDGETS)
    private val KEY_FIRST_CHAT_DATE = longPreferencesKey(SettingsKeys.FIRST_CHAT_DATE)
    private val KEY_GAME_PACE = intPreferencesKey(SettingsKeys.GAME_AI_PACE)
    private val KEY_GOMOKU_STYLE = stringPreferencesKey(SettingsKeys.GOMOKU_STYLE)
    private val KEY_GO_BOARD_SIZE = intPreferencesKey(SettingsKeys.GO_BOARD_SIZE)
    private val KEY_AFFECTION = intPreferencesKey(SettingsKeys.AFFECTION)
    private val KEY_GAME_STATE = stringPreferencesKey(SettingsKeys.GAME_STATE)
    private val KEY_CONTEXT_USAGE = stringPreferencesKey(SettingsKeys.CONTEXT_USAGE)
    private val KEY_REGION = stringPreferencesKey(SettingsKeys.REGION)
    private val KEY_UPDATE_CHECK_URL = stringPreferencesKey(SettingsKeys.UPDATE_CHECK_URL)
    private val KEY_UPDATE_CHECK_RESOLVED = booleanPreferencesKey(SettingsKeys.UPDATE_CHECK_RESOLVED)
    private val KEY_SCREEN_RECOGNITION_ENABLED = booleanPreferencesKey(SettingsKeys.SCREEN_RECOGNITION_ENABLED)
    private val KEY_SCREEN_RECOGNITION_BLACKLIST = stringSetPreferencesKey(SettingsKeys.SCREEN_RECOGNITION_BLACKLIST)
    private val KEY_SCREEN_RECOGNITION_BLACKLIST_LABELS = stringSetPreferencesKey(SettingsKeys.SCREEN_RECOGNITION_BLACKLIST_LABELS)
    private val KEY_SCREEN_RECOGNITION_INTERVAL_SEC = intPreferencesKey(SettingsKeys.SCREEN_RECOGNITION_INTERVAL_SEC)
    private val KEY_SCREEN_RECOGNITION_JITTER_SEC = intPreferencesKey(SettingsKeys.SCREEN_RECOGNITION_JITTER_SEC)
    private val KEY_SCREEN_A11Y_EVER_ENABLED = booleanPreferencesKey(SettingsKeys.SCREEN_A11Y_EVER_ENABLED)
    private val KEY_SCREEN_OCR_ENABLED = booleanPreferencesKey(SettingsKeys.SCREEN_OCR_ENABLED)
    private val KEY_SCREEN_VISION_ENABLED = booleanPreferencesKey(SettingsKeys.SCREEN_VISION_ENABLED)
    private val KEY_SCREEN_VISION_CHAT_MODEL = booleanPreferencesKey(SettingsKeys.SCREEN_VISION_CHAT_MODEL)
    private val KEY_SCREEN_VISION_MODEL = stringPreferencesKey(SettingsKeys.SCREEN_VISION_MODEL)
    private val KEY_SCREEN_VISION_FAIL_COUNT = intPreferencesKey(SettingsKeys.SCREEN_VISION_FAIL_COUNT)
    private val KEY_SCREEN_LOCAL_VISION_ENABLED = booleanPreferencesKey(SettingsKeys.SCREEN_LOCAL_VISION_ENABLED)
    /** toolbox 两轴：随步 6（toolbox 内置常开）退役，本步不动。 */
    private val KEY_ASR_MAIN_ENABLED = booleanPreferencesKey(SettingsKeys.ASR_MAIN_ENABLED)
    private val KEY_ASR_ONLY_FILL = booleanPreferencesKey(SettingsKeys.ASR_ONLY_FILL)
    private val KEY_EMBEDDING_ENABLED = booleanPreferencesKey(SettingsKeys.EMBEDDING_ENABLED)
    private val KEY_TRANSLATION_ENABLED = booleanPreferencesKey(SettingsKeys.TRANSLATION_ENABLED)
    private val KEY_TOOLBOX_ENABLED = booleanPreferencesKey(SettingsKeys.TOOLBOX_ENABLED)
    private val KEY_TOOLBOX_OCR_COPY_ENABLED = booleanPreferencesKey(SettingsKeys.TOOLBOX_OCR_COPY_ENABLED)
    private val KEY_TOOLBOX_OCR_READ_ALOUD_ENABLED = booleanPreferencesKey(SettingsKeys.TOOLBOX_OCR_READ_ALOUD_ENABLED)
    private val KEY_TOOLBOX_CLEAR_TRANSLATION_ENABLED = booleanPreferencesKey(SettingsKeys.TOOLBOX_CLEAR_TRANSLATION_ENABLED)
    private val KEY_TOOLBOX_FPS_ENABLED = booleanPreferencesKey(SettingsKeys.TOOLBOX_FPS_ENABLED)
    /** 改名前的旧名，只作一次性搬值的读侧（见 migrateDlcKeyNames）。 */
    private val RETIRED_DLC_KEY_ASR = booleanPreferencesKey("dlc_asr_enabled")
    private val RETIRED_DLC_KEY_EMBEDDING = booleanPreferencesKey("dlc_embedding_enabled")
    private val RETIRED_DLC_KEY_TRANSLATION = booleanPreferencesKey("dlc_translation_enabled")
    private val RETIRED_DLC_KEY_LOCAL_SCREEN = booleanPreferencesKey("dlc_local_screen_enabled")
    private val KEY_TRANSLATION_TARGET_LANG = stringPreferencesKey(SettingsKeys.TRANSLATION_TARGET_LANG)
    private val KEY_SCREEN_VISION_TWO_MODEL = booleanPreferencesKey(SettingsKeys.SCREEN_VISION_TWO_MODEL)
    private val KEY_SCREEN_AUTO_TRIGGER_ENABLED = booleanPreferencesKey(SettingsKeys.SCREEN_AUTO_TRIGGER_ENABLED)

    private val KEY_BACKUP_NOTICE_ACKED = booleanPreferencesKey(SettingsKeys.BACKUP_NOTICE_ACKED)
    private val KEY_BUILTIN_FILE_PICKER_ENABLED = booleanPreferencesKey(SettingsKeys.BUILTIN_FILE_PICKER_ENABLED)
    private val KEY_LAST_SEEN_VERSION_CODE = intPreferencesKey(SettingsKeys.LAST_SEEN_VERSION_CODE)
    private val KEY_AT_REST_ENCRYPTION_ENABLED = booleanPreferencesKey(SettingsKeys.AT_REST_ENCRYPTION_ENABLED)

    // ── Flows (响应式订阅) ────────────────────────────

    /** API Key 流。 */
    val apiKeyFlow: Flow<String> = dataStore.data.map { prefs ->
        prefs[KEY_API_KEY] ?: ""
    }

    /** API URL 流。 */
    val apiUrlFlow: Flow<String> = dataStore.data.map { prefs ->
        prefs[KEY_API_URL] ?: SettingsKeys.Defaults.API_URL
    }

    /** 模型流。 */
    val modelFlow: Flow<String> = dataStore.data.map { prefs ->
        prefs[KEY_MODEL] ?: SettingsKeys.Defaults.MODEL
    }

    /** 协议流（当前选择镜像第四键）。 */
    val protocolFlow: Flow<String> = dataStore.data.map { prefs ->
        prefs[KEY_PROTOCOL] ?: ProtocolKind.OPENAI_COMPLETIONS.wire
    }

    /** 思考档位流（第五键；空串=不发送/默认不思考）。 */
    val reasoningEffortFlow: Flow<String> = dataStore.data.map { prefs ->
        prefs[KEY_REASONING_EFFORT] ?: ""
    }

    /** Temperature 流。 */
    val temperatureFlow: Flow<Double> = dataStore.data.map { prefs ->
        prefs[KEY_TEMPERATURE] ?: SettingsKeys.Defaults.TEMPERATURE
    }

    /** Max tokens 流。 */
    val maxTokensFlow: Flow<Int> = dataStore.data.map { prefs ->
        prefs[KEY_MAX_TOKENS] ?: SettingsKeys.Defaults.MAX_TOKENS
    }

    /** 模型上下文窗口（token）流。供应商页那格输入框吃它。 */
    val contextWindowTokensFlow: Flow<Int> = dataStore.data.map { prefs ->
        prefs[KEY_CONTEXT_WINDOW_TOKENS] ?: SettingsKeys.Defaults.CONTEXT_WINDOW_TOKENS
    }

    /** 记忆开关流。 */
    val enableMemoryFlow: Flow<Boolean> = dataStore.data.map { prefs ->
        prefs[KEY_ENABLE_MEMORY] ?: SettingsKeys.Defaults.ENABLE_MEMORY
    }

    /** 记事本模式流（三档），与 getMemoryMode 同一套迁移口径。 */
    val memoryModeFlow: Flow<com.meapet.mobile.config.MemoryMode> = dataStore.data.map { prefs ->
        prefs[KEY_MEMORY_MODE]?.let { com.meapet.mobile.config.MemoryMode.parse(it) }
            ?: prefs[KEY_ENABLE_MEMORY]?.let { com.meapet.mobile.config.MemoryMode.fromLegacyEnabled(it) }
            ?: com.meapet.mobile.config.MemoryMode.DEFAULT
    }

    /** 知识库检索开关流（默认开）。 */
    val enableKnowledgeFlow: Flow<Boolean> = dataStore.data.map { prefs ->
        prefs[KEY_ENABLE_KNOWLEDGE] ?: SettingsKeys.Defaults.ENABLE_KNOWLEDGE
    }

    /** 知识库「云端寻找」回退的知情确认流（默认未确认；是知情不是闸）。 */
    val knowledgeCloudSweepAckedFlow: Flow<Boolean> = dataStore.data.map { prefs ->
        prefs[KEY_KNOWLEDGE_CLOUD_SWEEP_ACKED] ?: SettingsKeys.Defaults.KNOWLEDGE_CLOUD_SWEEP_ACKED
    }

    /** 日记生成的知情确认流（默认未确认；是闸——未确认不发起生成请求）。 */
    val knowledgeGenAckedFlow: Flow<Boolean> = dataStore.data.map { prefs ->
        prefs[KEY_KNOWLEDGE_GEN_ACKED] ?: SettingsKeys.Defaults.KNOWLEDGE_GEN_ACKED
    }

    /** 日记生成功能启用开关流（默认开，unified-ack-gates：AckGate.DIARY 的 enabled 真值）。 */
    val enableDiaryGenerationFlow: Flow<Boolean> = dataStore.data.map { prefs ->
        prefs[KEY_ENABLE_DIARY_GENERATION] ?: SettingsKeys.Defaults.ENABLE_DIARY_GENERATION
    }

    /** 每日开场白启用开关流（出厂默认开，AckGate.DAILY_OPENING 的 enabled 真值）。 */
    val enableDailyOpeningFlow: Flow<Boolean> = dataStore.data.map { prefs ->
        prefs[KEY_ENABLE_DAILY_OPENING] ?: SettingsKeys.Defaults.ENABLE_DAILY_OPENING
    }

    /** 开场白订阅源原文流（换行分隔字符串，UI 编辑用；解析见 [getDailyOpeningRssUrls]）。 */
    val dailyOpeningRssUrlsFlow: Flow<String> = dataStore.data.map { prefs ->
        prefs[KEY_DAILY_OPENING_RSS_URLS] ?: SettingsKeys.Defaults.DAILY_OPENING_RSS_URLS
    }

    // talkNow（self-initiative M2）：设置页订阅的五条流
    val talkNowEnabledFlow: Flow<Boolean> = dataStore.data.map { prefs ->
        prefs[KEY_TALK_NOW_ENABLED] ?: SettingsKeys.Defaults.TALK_NOW_ENABLED
    }
    val talkNowIntervalSecFlow: Flow<Int> = dataStore.data.map { prefs ->
        prefs[KEY_TALK_NOW_INTERVAL_SEC] ?: SettingsKeys.Defaults.TALK_NOW_INTERVAL_SEC
    }
    val talkNowJitterSecFlow: Flow<Int> = dataStore.data.map { prefs ->
        prefs[KEY_TALK_NOW_JITTER_SEC] ?: SettingsKeys.Defaults.TALK_NOW_JITTER_SEC
    }
    val talkNowOnLaunchFlow: Flow<Boolean> = dataStore.data.map { prefs ->
        prefs[KEY_TALK_NOW_ON_LAUNCH] ?: SettingsKeys.Defaults.TALK_NOW_ON_LAUNCH
    }
    val talkNowDailyCapFlow: Flow<Int> = dataStore.data.map { prefs ->
        prefs[KEY_TALK_NOW_DAILY_CAP] ?: SettingsKeys.Defaults.TALK_NOW_DAILY_CAP
    }

    /** 自动摘要开关流。 */
    val enableAutoSummaryFlow: Flow<Boolean> = dataStore.data.map { prefs ->
        prefs[KEY_ENABLE_AUTO_SUMMARY] ?: SettingsKeys.Defaults.ENABLE_AUTO_SUMMARY
    }

    /** 摘要轮次流（每隔多少轮对话触发一次短期记忆摘要）。 */
    val summaryIntervalFlow: Flow<Int> = dataStore.data.map { prefs ->
        prefs[KEY_SUMMARY_INTERVAL] ?: SettingsKeys.Defaults.SUMMARY_INTERVAL
    }

    /** System prompt 流。键缺席 = 出厂人设，跟随语言（i18n L4-B，#174）。 */
    val systemPromptFlow: Flow<String> = dataStore.data.map { prefs ->
        com.meapet.mobile.i18n.PersonaTexts.resolve(prefs[KEY_SYSTEM_PROMPT], aiLanguageProvider())
    }

    /** 主题模式流。 */
    val themeModeFlow: Flow<String> = dataStore.data.map { prefs ->
        prefs[KEY_THEME_MODE] ?: SettingsKeys.Defaults.THEME_MODE
    }

    /**
     * 应用语言流（"system" | "zh-CN" | "en-US" | "ja-JP"）。
     * 读侧消毒：不在合法集合内的存量脏值一律回落 system（同 getPetTextureMaxEdge 的 clamp 口径）。
     * 注意 33+ 上这一格**不写**、恒为 system——真值在系统 per-app locale，别拿它当当前语言的现值。
     */
    val appLanguageFlow: Flow<String> = dataStore.data.map { prefs ->
        val stored = prefs[KEY_APP_LANGUAGE] ?: SettingsKeys.Defaults.APP_LANGUAGE
        if (stored in SettingsKeys.APP_LANGUAGE_VALUES) stored else SettingsKeys.Defaults.APP_LANGUAGE
    }

    /** 动态颜色开关流。 */
    val enableDynamicColorFlow: Flow<Boolean> = dataStore.data.map { prefs ->
        prefs[KEY_ENABLE_DYNAMIC_COLOR] ?: SettingsKeys.Defaults.ENABLE_DYNAMIC_COLOR
    }

    /** 颜色预设流。 */
    val colorPresetFlow: Flow<String> = dataStore.data.map { prefs ->
        prefs[KEY_COLOR_PRESET] ?: SettingsKeys.Defaults.COLOR_PRESET
    }

    /** 首次启动标记流。 */
    val isFirstLaunchFlow: Flow<Boolean> = dataStore.data.map { prefs ->
        prefs[KEY_FIRST_LAUNCH] ?: true
    }

    /** 主界面语音开关流。 */
    val ttsMainEnabledFlow: Flow<Boolean> = dataStore.data.map { prefs ->
        prefs[KEY_TTS_MAIN_ENABLED] ?: SettingsKeys.Defaults.TTS_MAIN_ENABLED
    }

    /** 悬浮窗语音开关流。 */
    val ttsOverlayEnabledFlow: Flow<Boolean> = dataStore.data.map { prefs ->
        prefs[KEY_TTS_OVERLAY_ENABLED] ?: SettingsKeys.Defaults.TTS_OVERLAY_ENABLED
    }

    /** 语速流（length_scale，1.0 原速）。 */
    val ttsLengthScaleFlow: Flow<Double> = dataStore.data.map { prefs ->
        prefs[KEY_TTS_LENGTH_SCALE] ?: SettingsKeys.Defaults.TTS_LENGTH_SCALE
    }

    /** 日记详情自动朗读开关流。 */
    val ttsDiaryAutoReadFlow: Flow<Boolean> = dataStore.data.map { prefs ->
        prefs[KEY_TTS_DIARY_AUTO_READ] ?: SettingsKeys.Defaults.TTS_DIARY_AUTO_READ
    }

    val ttsSkipParenthesesFlow: Flow<Boolean> = dataStore.data.map { prefs ->
        prefs[KEY_TTS_SKIP_PARENTHESES] ?: SettingsKeys.Defaults.TTS_SKIP_PARENTHESES
    }

    /** 助手头像流（文本档是那 1 个字素或空串；图片档是 `image:<路径>`）。 */
    val avatarFlow: Flow<String> = dataStore.data.map { prefs ->
        prefs[KEY_AVATAR] ?: SettingsKeys.Defaults.AVATAR
    }

    /** 是否显示助手头像（只切显示，不碰 [avatarFlow] 里存的配置）。 */
    val showAvatarFlow: Flow<Boolean> = dataStore.data.map { prefs ->
        prefs[KEY_SHOW_AVATAR] ?: SettingsKeys.Defaults.SHOW_AVATAR
    }

    /** 主页聊天气泡透明度流（0.2~1.0，1.0 不透明）。 */
    val chatBubbleAlphaFlow: Flow<Double> = dataStore.data.map { prefs ->
        prefs[KEY_CHAT_BUBBLE_ALPHA] ?: SettingsKeys.Defaults.CHAT_BUBBLE_ALPHA
    }

    /** 斜杠预览弹层底色不透明度流（读出来夹进 [0.6,1.0]，太透就读不清了）。 */
    val slashPreviewAlphaFlow: Flow<Double> = dataStore.data.map { prefs ->
        clampSlashPreviewAlpha(prefs[KEY_SLASH_PREVIEW_ALPHA] ?: SettingsKeys.Defaults.SLASH_PREVIEW_ALPHA)
    }

    /** 启动自动检查更新开关流（默认开启）。 */
    val enableAutoUpdateCheckFlow: Flow<Boolean> = dataStore.data.map { prefs ->
        prefs[KEY_ENABLE_AUTO_UPDATE_CHECK] ?: SettingsKeys.Defaults.ENABLE_AUTO_UPDATE_CHECK
    }

    /** 点击取诗开关流（默认关闭）。 */
    val enableClickPoetryFlow: Flow<Boolean> = dataStore.data.map { prefs ->
        prefs[KEY_ENABLE_CLICK_POETRY] ?: SettingsKeys.Defaults.ENABLE_CLICK_POETRY
    }

    /** 点击取诗的启用隐私告知是否已确认流（默认未确认）。 */
    val clickPoetryPrivacyAckedFlow: Flow<Boolean> = dataStore.data.map { prefs ->
        prefs[KEY_CLICK_POETRY_PRIVACY_ACKED] ?: SettingsKeys.Defaults.CLICK_POETRY_PRIVACY_ACKED
    }

    /** 检索线开关流（默认关闭）。 */
    val enableClickPoetrySearchFlow: Flow<Boolean> = dataStore.data.map { prefs ->
        prefs[KEY_ENABLE_CLICK_POETRY_SEARCH] ?: SettingsKeys.Defaults.ENABLE_CLICK_POETRY_SEARCH
    }

    /** 检索线启用告知是否已确认流（默认未确认）。 */
    val clickPoetrySearchPrivacyAckedFlow: Flow<Boolean> = dataStore.data.map { prefs ->
        prefs[KEY_CLICK_POETRY_SEARCH_PRIVACY_ACKED] ?: SettingsKeys.Defaults.CLICK_POETRY_SEARCH_PRIVACY_ACKED
    }

    /** 检索关键词原文流（逗号分隔字符串，UI 编辑用；解析见 [getClickPoetrySearchKeywords]）。 */
    val clickPoetrySearchKeywordsFlow: Flow<String> = dataStore.data.map { prefs ->
        prefs[KEY_CLICK_POETRY_SEARCH_KEYWORDS] ?: SettingsKeys.Defaults.CLICK_POETRY_SEARCH_KEYWORDS
    }

    /** 检索线独立概率流（0–100，默认 100）。 */
    val clickPoetrySearchProbabilityFlow: Flow<Int> = dataStore.data.map { prefs ->
        prefs[KEY_CLICK_POETRY_SEARCH_PROBABILITY] ?: SettingsKeys.Defaults.CLICK_POETRY_SEARCH_PROBABILITY
    }

    /** 开发者选项解锁状态流（默认未解锁）。 */
    val developerModeEnabledFlow: Flow<Boolean> = dataStore.data.map { prefs ->
        prefs[KEY_DEVELOPER_MODE_ENABLED] ?: SettingsKeys.Defaults.DEVELOPER_MODE_ENABLED
    }

    /** 单击取诗概率流（0–100，默认 100）。 */
    val clickPoetryProbabilityFlow: Flow<Int> = dataStore.data.map { prefs ->
        prefs[KEY_CLICK_POETRY_PROBABILITY] ?: SettingsKeys.Defaults.CLICK_POETRY_PROBABILITY
    }

    /** 「显示触摸 T 字」流（开发者选项里的调试覆盖层，默认关）。 */
    val showTapZonesFlow: Flow<Boolean> = dataStore.data.map { prefs ->
        prefs[KEY_SHOW_TAP_ZONES] ?: SettingsKeys.Defaults.SHOW_TAP_ZONES
    }

    /** 主界面背景壁纸路径流（空串 = 默认纯色）。 */
    val wallpaperPathFlow: Flow<String> = dataStore.data.map { prefs ->
        prefs[KEY_WALLPAPER_PATH] ?: SettingsKeys.Defaults.WALLPAPER_PATH
    }

    /** 当前形象流（空 = 内置；`live2d:<id>` = 导入目录）。 */
    val petFormFlow: Flow<String> = dataStore.data.map { prefs ->
        prefs[KEY_PET_FORM] ?: SettingsKeys.Defaults.PET_FORM
    }

    /** 桌宠名流（UI 文案专名；空 = 回落默认「梅尔」）。 */
    val petNameFlow: Flow<String> = dataStore.data.map { prefs ->
        prefs[KEY_PET_NAME]?.takeIf { it.isNotBlank() } ?: SettingsKeys.Defaults.PET_NAME
    }

    val petTextureMaxEdgeFlow: Flow<Int> = dataStore.data.map { prefs ->
        com.meapet.mobile.live2d.PetFormStore.clampMaxEdge(
            prefs[KEY_PET_TEXTURE_MAX_EDGE] ?: SettingsKeys.Defaults.PET_TEXTURE_MAX_EDGE
        )
    }

    /**
     * 悬浮窗矩形的三要素 + 自动开关，打包成一条流。
     *
     * 读出来一律夹进合法区间（比例两边各 [20,1000]、高 [48,600]dp），不信存储里的值；
     * 0 = 还没定过，由悬浮窗侧的内容框量测回填。
     */
    val overlayWinSpecFlow: Flow<OverlayWinSpec> = dataStore.data.map { prefs ->
        overlayWinSpecFrom(prefs)
    }

    /** 悬浮窗「跟随手指」开关流（默认开）。 */
    val overlayTouchFollowFlow: Flow<Boolean> = dataStore.data.map { prefs ->
        prefs[KEY_OVERLAY_TOUCH_FOLLOW] ?: SettingsKeys.Defaults.OVERLAY_TOUCH_FOLLOW
    }

    /** 悬浮窗「触摸穿透锁定」流（默认关）：悬浮窗服务订阅它重建窗口（换 FLAG_NOT_TOUCHABLE）。 */
    val overlayTouchLockedFlow: Flow<Boolean> = dataStore.data.map { prefs ->
        prefs[KEY_OVERLAY_TOUCH_LOCKED] ?: SettingsKeys.Defaults.OVERLAY_TOUCH_LOCKED
    }

    /** 在场复活档流（I7 三档，设置页订阅）。未知值退化默认档，与 [getOverlayReviveMode] 同一套解析。 */
    val overlayReviveModeFlow: Flow<com.meapet.mobile.keepalive.ReviveMode> = dataStore.data.map { prefs ->
        com.meapet.mobile.keepalive.ReviveMode.parse(prefs[KEY_OVERLAY_REVIVE_MODE])
    }

    /** 形象摆位的全局偏移（屏幕比例，正=右/下）。读出来一律夹进合法区间，不信存储里的值。 */
    val petOffsetXFlow: Flow<Float> = dataStore.data.map { prefs ->
        com.meapet.mobile.live2d.PetPlacement.clampOffset(
            prefs[KEY_PET_OFFSET_X] ?: SettingsKeys.Defaults.PET_OFFSET_X
        )
    }

    val petOffsetYFlow: Flow<Float> = dataStore.data.map { prefs ->
        com.meapet.mobile.live2d.PetPlacement.clampOffset(
            prefs[KEY_PET_OFFSET_Y] ?: SettingsKeys.Defaults.PET_OFFSET_Y
        )
    }

    /**
     * 更新检查地址读侧的一次性解析（2026-12-27 仓库搬家，人裁「加一次性迁移」）：
     * 存储值恰等于旧默认 [SettingsKeys.LEGACY_UPDATE_CHECK_URL]（当年出厂默认写进去的）
     * → 一律给新仓地址；缺席给新默认；空串（=不检查）与用户自填的别的地址原样不动。
     *
     * 挂总线不行：总线按存储的旧 versionCode 派发、表外拒（升级路径不可达），
     * 且已装机用户的那格恰恰是「默认值被显式写过」——只有读侧解析对谁都成立。
     * 解析不写盘：存储脏值留着也无妨，每个读点都经这里；用户下次显式编辑自然覆盖。
     */
    private fun resolveUpdateCheckUrl(stored: String?): String = when (stored) {
        null, SettingsKeys.LEGACY_UPDATE_CHECK_URL -> SettingsKeys.Defaults.UPDATE_CHECK_URL
        else -> stored
    }

    /** 更新检查地址（完整 releases API URL）。空串 = 不检查。 */
    val updateCheckUrlFlow: Flow<String> = dataStore.data.map { prefs ->
        resolveUpdateCheckUrl(prefs[KEY_UPDATE_CHECK_URL])
    }

    /** 形象摆位的全局缩放（倍数）。读出来一律夹进合法区间，不信存储里的值。 */
    val petScaleFlow: Flow<Float> = dataStore.data.map { prefs ->
        com.meapet.mobile.live2d.PetPlacement.clampScale(
            prefs[KEY_PET_SCALE] ?: SettingsKeys.Defaults.PET_SCALE
        )
    }

    /** 内嵌小组件摆位表。坏串/未知 id 的消毒口径见 `widget.WidgetJson.decode`。 */
    val widgetsFlow: Flow<List<com.meapet.mobile.widget.WidgetPlacement>> = dataStore.data.map { prefs ->
        com.meapet.mobile.widget.WidgetJson.decode(
            prefs[KEY_WIDGETS] ?: SettingsKeys.Defaults.WIDGETS
        )
    }

    /** 首日时间戳（epoch 毫秒；0 = 还没落）。相处组件的唯一数据源。 */
    val firstChatDateFlow: Flow<Long> = dataStore.data.map { prefs ->
        prefs[KEY_FIRST_CHAT_DATE] ?: SettingsKeys.Defaults.FIRST_CHAT_DATE
    }

    /** 地区编码（空 = 未设置）。地点与天气两组件共用。 */
    val regionFlow: Flow<String> = dataStore.data.map { prefs ->
        prefs[KEY_REGION] ?: SettingsKeys.Defaults.REGION
    }

    /** 在途对局存档（空 = 无局）。读侧不消毒——验证在 ViewModel 的 restoreStateJson try 里。 */
    val gameStateFlow: Flow<String> = dataStore.data.map { prefs ->
        prefs[KEY_GAME_STATE] ?: SettingsKeys.Defaults.GAME_STATE
    }

    val wallpaperBlurFlow: Flow<Double> = dataStore.data.map { prefs ->
        prefs[KEY_WALLPAPER_BLUR] ?: SettingsKeys.Defaults.WALLPAPER_BLUR
    }

    /** 识屏总开关流（默认关——装机不读）。 */
    val screenRecognitionEnabledFlow: Flow<Boolean> = dataStore.data.map { prefs ->
        prefs[KEY_SCREEN_RECOGNITION_ENABLED] ?: SettingsKeys.Defaults.SCREEN_RECOGNITION_ENABLED
    }

    /** 识屏黑名单包名集合流（默认空——出厂不排除任何 App）。 */
    val screenRecognitionBlacklistFlow: Flow<Set<String>> = dataStore.data.map { prefs ->
        prefs[KEY_SCREEN_RECOGNITION_BLACKLIST] ?: emptySet()
    }

    /** 识屏黑名单的「包名→显示名」缓存流（仅展示用，不参与闸判定）。 */
    val screenRecognitionBlacklistLabelsFlow: Flow<Map<String, String>> = dataStore.data.map { prefs ->
        labelsFromSet(prefs[KEY_SCREEN_RECOGNITION_BLACKLIST_LABELS] ?: emptySet())
    }

    /** 识屏周期自动档触发间隔（秒）流。 */
    val screenRecognitionIntervalSecFlow: Flow<Int> = dataStore.data.map { prefs ->
        prefs[KEY_SCREEN_RECOGNITION_INTERVAL_SEC] ?: SettingsKeys.Defaults.SCREEN_RECOGNITION_INTERVAL_SEC
    }

    /** 识屏周期自动档随机偏移上限（秒）流。 */
    val screenRecognitionJitterSecFlow: Flow<Int> = dataStore.data.map { prefs ->
        prefs[KEY_SCREEN_RECOGNITION_JITTER_SEC] ?: SettingsKeys.Defaults.SCREEN_RECOGNITION_JITTER_SEC
    }

    /** 识屏图像通道（OCR）子开关流（默认关）。 */
    val screenOcrEnabledFlow: Flow<Boolean> = dataStore.data.map { prefs ->
        prefs[KEY_SCREEN_OCR_ENABLED] ?: SettingsKeys.Defaults.SCREEN_OCR_ENABLED
    }

    /** 启用识图（整屏直发）开关流（默认关）。 */
    val screenVisionEnabledFlow: Flow<Boolean> = dataStore.data.map { prefs ->
        prefs[KEY_SCREEN_VISION_ENABLED] ?: SettingsKeys.Defaults.SCREEN_VISION_ENABLED
    }

    /** 聊天模型自身支持识图（探测结果）流。 */
    val screenVisionChatModelFlow: Flow<Boolean> = dataStore.data.map { prefs ->
        prefs[KEY_SCREEN_VISION_CHAT_MODEL] ?: SettingsKeys.Defaults.SCREEN_VISION_CHAT_MODEL
    }

    /** 云端识图模型名流。 */
    val screenVisionModelFlow: Flow<String> = dataStore.data.map { prefs ->
        prefs[KEY_SCREEN_VISION_MODEL] ?: SettingsKeys.Defaults.SCREEN_VISION_MODEL
    }

    /** 云端识图累计失败次数流。 */
    val screenVisionFailCountFlow: Flow<Int> = dataStore.data.map { prefs ->
        prefs[KEY_SCREEN_VISION_FAIL_COUNT] ?: SettingsKeys.Defaults.SCREEN_VISION_FAIL_COUNT
    }

    /** 「用单独的识图模型」勾选流（默认关）。 */
    val screenVisionTwoModelFlow: Flow<Boolean> = dataStore.data.map { prefs ->
        prefs[KEY_SCREEN_VISION_TWO_MODEL] ?: SettingsKeys.Defaults.SCREEN_VISION_TWO_MODEL
    }

    /** 周期自动触发开关流（默认关）。 */
    val screenAutoTriggerEnabledFlow: Flow<Boolean> = dataStore.data.map { prefs ->
        prefs[KEY_SCREEN_AUTO_TRIGGER_ENABLED] ?: SettingsKeys.Defaults.SCREEN_AUTO_TRIGGER_ENABLED
    }

    /** 本地识图（端侧 SmolVLM2）子开关流（默认关）。 */
    val screenLocalVisionEnabledFlow: Flow<Boolean> = dataStore.data.map { prefs ->
        prefs[KEY_SCREEN_LOCAL_VISION_ENABLED] ?: SettingsKeys.Defaults.SCREEN_LOCAL_VISION_ENABLED
    }

    /** 语义嵌入功能开关流（检索 dense 腿走不走端侧；显式值优先，无记录默认开）。 */
    val embeddingEnabledFlow: Flow<Boolean> = dataStore.data.map { prefs ->
        prefs[KEY_EMBEDDING_ENABLED] ?: SettingsKeys.Defaults.EMBEDDING_ENABLED
    }

    /** 端侧语音识别功能开关流（只管用不用；界面显隐由模型状态决定，见步 3）。默认开。 */
    val asrMainEnabledFlow: Flow<Boolean> = dataStore.data.map { prefs ->
        prefs[KEY_ASR_MAIN_ENABLED] ?: SettingsKeys.Defaults.ASR_MAIN_ENABLED
    }

    /** 语音识别「仅填写」流：开了结果只进输入框不自动发送（默认开）。 */
    val asrOnlyFillFlow: Flow<Boolean> = dataStore.data.map { prefs ->
        prefs[KEY_ASR_ONLY_FILL] ?: SettingsKeys.Defaults.ASR_ONLY_FILL
    }

    /** 整屏翻译功能开关流（默认开）。 */
    val translationEnabledFlow: Flow<Boolean> = dataStore.data.map { prefs ->
        prefs[KEY_TRANSLATION_ENABLED] ?: SettingsKeys.Defaults.TRANSLATION_ENABLED
    }

    /** 小工具功能开关流（默认开；人裁 2026-12-15，只管五项小工具用不用）。 */
    val toolboxEnabledFlow: Flow<Boolean> = dataStore.data.map { prefs ->
        prefs[KEY_TOOLBOX_ENABLED] ?: SettingsKeys.Defaults.TOOLBOX_ENABLED
    }

    /** 五项小工具各自的独立开关流（人裁 2026-12-15「五项全配独立开关」）。 */
    val toolboxItemFlows: Map<String, Flow<Boolean>> = mapOf(
        com.meapet.mobile.screen.dlc.ToolboxCapabilities.OCR_COPY to dataStore.data.map { prefs ->
            prefs[KEY_TOOLBOX_OCR_COPY_ENABLED] ?: SettingsKeys.Defaults.TOOLBOX_OCR_COPY_ENABLED
        },
        com.meapet.mobile.screen.dlc.ToolboxCapabilities.OCR_READ_ALOUD to dataStore.data.map { prefs ->
            prefs[KEY_TOOLBOX_OCR_READ_ALOUD_ENABLED] ?: SettingsKeys.Defaults.TOOLBOX_OCR_READ_ALOUD_ENABLED
        },
        com.meapet.mobile.screen.dlc.ToolboxCapabilities.CLEAR_TRANSLATION to dataStore.data.map { prefs ->
            prefs[KEY_TOOLBOX_CLEAR_TRANSLATION_ENABLED] ?: SettingsKeys.Defaults.TOOLBOX_CLEAR_TRANSLATION_ENABLED
        },
        com.meapet.mobile.screen.dlc.ToolboxCapabilities.FPS_OVERLAY to dataStore.data.map { prefs ->
            prefs[KEY_TOOLBOX_FPS_ENABLED] ?: SettingsKeys.Defaults.TOOLBOX_FPS_ENABLED
        },
    )

    /** 整屏翻译目标语言流（非法值回落 English）。 */
    val translationTargetLangFlow: Flow<String> = dataStore.data.map { prefs ->
        com.meapet.mobile.tts.translation.TranslationLang.safeCode(
            prefs[KEY_TRANSLATION_TARGET_LANG] ?: SettingsKeys.Defaults.TRANSLATION_TARGET_LANG)
    }

    // ── 同步 getter（非 Flow 场景使用，如 Client 构造）──
    // 读取内存快照，全程无磁盘 IO；快照未就绪时返回空快照，各 getter 落到 Defaults，
    // 绝不在主线程阻塞读盘（首帧真实值由对应 Flow 就绪后修正）

    private fun currentPrefs(): Preferences = cachedPrefs ?: emptyPreferences()

    /**
     * 等待内存快照完成首次加载（预热失败时也会立即返回）。
     *
     * 只供启动期的**判定型**读取使用：快照未就绪时同步 getter 落到默认值，而
     * 「是否首次启动」这类判定的默认值恰好是可执行分支（true），误判会写入持久化
     * 状态并弹窗，无法自行恢复。展示型读取不必等待，由对应 Flow 就绪后修正即可。
     */
    suspend fun awaitLoaded() {
        loadedSignal.await()
    }

    /** 导出采集用：当前全量快照。取舍（哪些键能进包）在 SettingsWhitelist 侧做，这里不筛。 */
    fun exportSnapshot(): Preferences = currentPrefs()

    /**
     * 导入回灌用：在一个 DataStore 编辑事务里跑 [block]，返回**事务前**的全量快照。
     *
     * 把快照与写入放在同一次调用里，回滚才能拿到"被这次导入打扰之前"的真值
     * （包括"这个键原本根本不存在"这种状态）。同步快照照常刷新，UI 下帧即生效。
     */
    suspend fun editForImport(block: (MutablePreferences) -> Unit): Preferences {
        val before = currentPrefs()
        cachedPrefs = dataStore.edit { prefs -> block(prefs) }
        return before
    }

    /**
     * API Key 现值。值带 `k1:` 前缀时经密钥档解密——**读侧不查开关**。
     * 密钥丢失按未配置处理（空串）并把原因进日志：调用方遍布网络层，
     * 抛出去会炸冷启动；解不开的密文当 Key 发出去更不可接受。
     */
    fun getApiKey(): String {
        val stored = currentPrefs()[KEY_API_KEY] ?: ""
        val provider = dataKeyProvider ?: return stored.trim()
        return try {
            // trim（2027-01-02）：移动端粘贴常带换行/空格，带空白出门必 401。
            // key 本身不含空白，读侧 trim 无副作用。
            com.meapet.mobile.security.ValueCipher.decode(stored, provider).trim()
        } catch (e: Exception) {
            Log.e(TAG, "API key present but undecryptable (treated as unset): ${e.javaClass.simpleName}")
            ""
        }
    }
    fun getApiUrl(): String = currentPrefs()[KEY_API_URL] ?: SettingsKeys.Defaults.API_URL
    fun getModel(): String = currentPrefs()[KEY_MODEL] ?: SettingsKeys.Defaults.MODEL
    /** 当前选择镜像的协议（第四键）；未知值回落 openai-completions。 */
    fun getProtocol(): ProtocolKind = ProtocolKind.from(currentPrefs()[KEY_PROTOCOL])
    /** 当前选择镜像的思考档位 wire 发送值（第五键）；空串=不发送/默认不思考。 */
    fun getReasoningEffort(): String = currentPrefs()[KEY_REASONING_EFFORT] ?: ""

    /**
     * 读「当前选择」完整快照（五键一起读）。
     * 写入必须先读全、改其中一维、再整体调 [writeCurrentSelection]——杜绝部分更新。
     */
    fun currentSelection(): CurrentSelection = CurrentSelection(
        apiKey = getApiKey(),
        apiUrl = getApiUrl(),
        model = getModel(),
        protocol = getProtocol(),
        effort = getReasoningEffort(),
    )

    // ── 联网搜索（四档滑条：off/deepseek/anysearch/custom）──
    /** 档位流（默认 off）。 */
    val webSearchProviderFlow: Flow<com.meapet.mobile.config.WebSearchProviderId> =
        dataStore.data.map { prefs ->
            com.meapet.mobile.config.WebSearchProviderId.parse(prefs[KEY_WEB_SEARCH_PROVIDER])
        }

    fun getWebSearchProvider(): com.meapet.mobile.config.WebSearchProviderId =
        com.meapet.mobile.config.WebSearchProviderId.parse(currentPrefs()[KEY_WEB_SEARCH_PROVIDER])
    fun getWebSearchAnySearchKey(): String = currentPrefs()[KEY_WEB_SEARCH_ANYSEARCH_KEY].orEmpty()

    // ── MCP ──────────────────────────────────────────
    /** MCP 服务器列表流（JSON 解码 + 消毒；坏值按空表）。 */
    val mcpServersFlow: Flow<List<com.meapet.mobile.mcp.McpServerConfig>> = dataStore.data.map { prefs ->
        com.meapet.mobile.mcp.McpServerCodec.decode(prefs[KEY_MCP_SERVERS])
    }

    fun getMcpServers(): List<com.meapet.mobile.mcp.McpServerConfig> =
        com.meapet.mobile.mcp.McpServerCodec.decode(currentPrefs()[KEY_MCP_SERVERS])

    suspend fun setMcpServers(servers: List<com.meapet.mobile.mcp.McpServerConfig>) {
        cachedPrefs = dataStore.edit { prefs ->
            prefs[KEY_MCP_SERVERS] = com.meapet.mobile.mcp.McpServerCodec.encode(servers)
        }
    }

    /** 某台 MCP 服务器的 token；没配过 = 空串（不发鉴权头）。 */
    fun getMcpToken(serverId: String): String =
        currentPrefs()[stringPreferencesKey(SettingsKeys.mcpTokenKeyOf(serverId))].orEmpty()

    /** 写 token；空串 = 删除派生键（清除凭据/清空 token 都走这一条）。 */
    suspend fun setMcpToken(serverId: String, token: String) {
        val clean = token.trim()
        cachedPrefs = dataStore.edit { prefs ->
            val key = stringPreferencesKey(SettingsKeys.mcpTokenKeyOf(serverId))
            if (clean.isEmpty()) prefs.remove(key) else prefs[key] = clean
        }
    }

    /** 自定义档配置流（端点空串 = 未配置；协议缺省 openai）。 */
    val webSearchCustomProtocolFlow: Flow<com.meapet.mobile.config.WebSearchProtocol> =
        dataStore.data.map {
            com.meapet.mobile.config.WebSearchProtocol.parse(it[KEY_WEB_SEARCH_CUSTOM_PROTOCOL])
        }
    val webSearchCustomEndpointFlow: Flow<String> =
        dataStore.data.map { it[KEY_WEB_SEARCH_CUSTOM_ENDPOINT].orEmpty() }

    fun getWebSearchCustomProtocol(): com.meapet.mobile.config.WebSearchProtocol =
        com.meapet.mobile.config.WebSearchProtocol.parse(currentPrefs()[KEY_WEB_SEARCH_CUSTOM_PROTOCOL])
    fun getWebSearchCustomEndpoint(): String =
        currentPrefs()[KEY_WEB_SEARCH_CUSTOM_ENDPOINT].orEmpty()
    fun getWebSearchCustomKey(): String = currentPrefs()[KEY_WEB_SEARCH_CUSTOM_KEY].orEmpty()

    /** 一次快照同时取聊天端点与明文 Key，供 DeepSeek 官方端点复用聊天 Key（llz canReuseChatKey）。 */
    fun getApiConnection(): Pair<String, String> = getApiUrl() to getApiKey()

    suspend fun setWebSearchProvider(id: com.meapet.mobile.config.WebSearchProviderId) {
        cachedPrefs = dataStore.edit { it[KEY_WEB_SEARCH_PROVIDER] = id.id }
    }

    suspend fun setWebSearchAnySearchKey(key: String) {
        cachedPrefs = dataStore.edit { it[KEY_WEB_SEARCH_ANYSEARCH_KEY] = key }
    }

    suspend fun setWebSearchCustomProtocol(protocol: com.meapet.mobile.config.WebSearchProtocol) {
        cachedPrefs = dataStore.edit { it[KEY_WEB_SEARCH_CUSTOM_PROTOCOL] = protocol.id }
    }

    suspend fun setWebSearchCustomEndpoint(endpoint: String) {
        cachedPrefs = dataStore.edit { it[KEY_WEB_SEARCH_CUSTOM_ENDPOINT] = endpoint.trim() }
    }

    suspend fun setWebSearchCustomKey(key: String) {
        cachedPrefs = dataStore.edit { it[KEY_WEB_SEARCH_CUSTOM_KEY] = key }
    }

    fun getTemperature(): Double = currentPrefs()[KEY_TEMPERATURE] ?: SettingsKeys.Defaults.TEMPERATURE
    fun getMaxTokens(): Int = currentPrefs()[KEY_MAX_TOKENS] ?: SettingsKeys.Defaults.MAX_TOKENS
    fun getContextWindowTokens(): Int =
        currentPrefs()[KEY_CONTEXT_WINDOW_TOKENS] ?: SettingsKeys.Defaults.CONTEXT_WINDOW_TOKENS

    /**
     * 用户是否手填过上下文窗口（键缺席 = 未手填，容量探测应生效）。
     * 与 [getContextWindowTokens] 的默认值口径区分：后者总有值，本方法表达"是否被覆盖"。
     */
    fun getContextWindowTokensOrNull(): Int? = currentPrefs()[KEY_CONTEXT_WINDOW_TOKENS]
    /**
     * 生效 System Prompt（i18n L4-B，#174）：键**缺席 = 出厂人设跟随语言**——没有存过
     * 自定义值时，按 [lang] 取 PersonaTexts 的变体（zh 变体即既有出厂值，存量装机不变）；
     * 存过自定义值（含与出厂变体等值的旧盘）就原样用，不随语言变。
     */
    fun getSystemPrompt(lang: com.meapet.mobile.i18n.AiLanguage): String =
        com.meapet.mobile.i18n.PersonaTexts.resolve(currentPrefs()[KEY_SYSTEM_PROMPT], lang)

    fun getSystemPrompt(): String = getSystemPrompt(com.meapet.mobile.i18n.AiLanguage.ZH)
    fun isMemoryEnabled(): Boolean = currentPrefs()[KEY_ENABLE_MEMORY] ?: SettingsKeys.Defaults.ENABLE_MEMORY

    /**
     * 记事本模式（四档）。键缺席时从老布尔开关迁移：true→AUTO、false→OFF；
     * 两者都缺席时按 [com.meapet.mobile.config.MemoryMode.DEFAULT]。
     */
    fun getMemoryMode(): com.meapet.mobile.config.MemoryMode {
        val prefs = currentPrefs()
        return prefs[KEY_MEMORY_MODE]?.let { com.meapet.mobile.config.MemoryMode.parse(it) }
            ?: prefs[KEY_ENABLE_MEMORY]?.let { com.meapet.mobile.config.MemoryMode.fromLegacyEnabled(it) }
            ?: com.meapet.mobile.config.MemoryMode.DEFAULT
    }

    /** 写四档模式，并同步老布尔开关（保持导入导出与其它读取方一致）。 */
    suspend fun setMemoryMode(mode: com.meapet.mobile.config.MemoryMode) {
        cachedPrefs = dataStore.edit { prefs ->
            prefs[KEY_MEMORY_MODE] = mode.name
            prefs[KEY_ENABLE_MEMORY] = mode != com.meapet.mobile.config.MemoryMode.OFF
        }
    }

    /** 知识库检索开关（同步读取；默认开）。 */
    fun isKnowledgeEnabled(): Boolean =
        currentPrefs()[KEY_ENABLE_KNOWLEDGE] ?: SettingsKeys.Defaults.ENABLE_KNOWLEDGE

    /** 知识库「云端寻找」回退的知情确认（默认未确认；是知情不是闸，不参与放行判定）。 */
    fun isKnowledgeCloudSweepAcked(): Boolean =
        currentPrefs()[KEY_KNOWLEDGE_CLOUD_SWEEP_ACKED] ?: SettingsKeys.Defaults.KNOWLEDGE_CLOUD_SWEEP_ACKED

    /** 日记生成的知情确认（默认未确认；**是闸**——未确认时 DiaryGenerator 拒发请求）。 */
    fun isKnowledgeGenAcked(): Boolean =
        currentPrefs()[KEY_KNOWLEDGE_GEN_ACKED] ?: SettingsKeys.Defaults.KNOWLEDGE_GEN_ACKED

    /** 日记生成功能是否启用（默认开；unified-ack-gates：AckGate.DIARY 的 enabled 真值）。 */
    fun isDiaryGenerationEnabled(): Boolean =
        currentPrefs()[KEY_ENABLE_DIARY_GENERATION] ?: SettingsKeys.Defaults.ENABLE_DIARY_GENERATION

    /** 每日开场白是否启用（出厂默认开；AckGate.DAILY_OPENING 的 enabled 真值）。 */
    fun isDailyOpeningEnabled(): Boolean =
        currentPrefs()[KEY_ENABLE_DAILY_OPENING] ?: SettingsKeys.Defaults.ENABLE_DAILY_OPENING

    /** 开场白出端告知是否已处理过（AckGate.DAILY_OPENING 的 notified；未处理则生成器拒发请求）。 */
    fun isDailyOpeningAcked(): Boolean =
        currentPrefs()[KEY_DAILY_OPENING_ACKED] ?: SettingsKeys.Defaults.DAILY_OPENING_ACKED

    /** 最近一次开场白发起生成的日期原文（空串 = 从没跑过）。 */
    fun getOpeningLastDate(): String =
        currentPrefs()[KEY_OPENING_LAST_DATE] ?: SettingsKeys.Defaults.OPENING_LAST_DATE

    /** 开场白兜底选句持久化原文（空串 = 从没选过）。 */
    fun getOpeningFallbackPick(): String =
        currentPrefs()[KEY_OPENING_FALLBACK_PICK] ?: SettingsKeys.Defaults.OPENING_FALLBACK_PICK

    /** 开场白订阅源原文（换行分隔）。 */
    fun getDailyOpeningRssUrlsRaw(): String =
        currentPrefs()[KEY_DAILY_OPENING_RSS_URLS] ?: SettingsKeys.Defaults.DAILY_OPENING_RSS_URLS

    /** 开场白订阅源列表（按换行切分 + 去空去重，见 [parseRssFeedUrls]）。 */
    fun getDailyOpeningRssUrls(): List<String> = parseRssFeedUrls(getDailyOpeningRssUrlsRaw())

    // ── talkNow（self-initiative M2，I4/I5 人裁 2026-12-27）──
    /** talkNow 是否启用（AckGate.TALK_NOW 的 enabled 真值；出厂默认开）。 */
    fun isTalkNowEnabled(): Boolean =
        currentPrefs()[KEY_TALK_NOW_ENABLED] ?: SettingsKeys.Defaults.TALK_NOW_ENABLED

    /** talkNow 出端告知是否已处理过（AckGate.TALK_NOW 的 notified；未处理则生成器拒发请求）。 */
    fun isTalkNowAcked(): Boolean =
        currentPrefs()[KEY_TALK_NOW_ACKED] ?: SettingsKeys.Defaults.TALK_NOW_ACKED

    /** talkNow 节拍基准 x（秒）。 */
    fun getTalkNowIntervalSec(): Int =
        currentPrefs()[KEY_TALK_NOW_INTERVAL_SEC] ?: SettingsKeys.Defaults.TALK_NOW_INTERVAL_SEC

    /** talkNow 节拍偏移上限 P（秒）。 */
    fun getTalkNowJitterSec(): Int =
        currentPrefs()[KEY_TALK_NOW_JITTER_SEC] ?: SettingsKeys.Defaults.TALK_NOW_JITTER_SEC

    /** talkNow AppLaunch 叠用开关（I1「必须存在且可选」，默认开）。 */
    fun isTalkNowOnLaunch(): Boolean =
        currentPrefs()[KEY_TALK_NOW_ON_LAUNCH] ?: SettingsKeys.Defaults.TALK_NOW_ON_LAUNCH

    /** talkNow 日上限（I5 默认 3，用户可调）。 */
    fun getTalkNowDailyCap(): Int =
        currentPrefs()[KEY_TALK_NOW_DAILY_CAP] ?: SettingsKeys.Defaults.TALK_NOW_DAILY_CAP
    fun isAutoSummaryEnabled(): Boolean = currentPrefs()[KEY_ENABLE_AUTO_SUMMARY] ?: SettingsKeys.Defaults.ENABLE_AUTO_SUMMARY
    fun getSummaryInterval(): Int = currentPrefs()[KEY_SUMMARY_INTERVAL] ?: SettingsKeys.Defaults.SUMMARY_INTERVAL

    /** 主题模式（"system" | "light" | "dark"）。 */
    fun getThemeMode(): String = currentPrefs()[KEY_THEME_MODE] ?: SettingsKeys.Defaults.THEME_MODE

    /**
     * 应用语言（同步快照，"system" | "zh-CN" | "en-US" | "ja-JP"）。
     * 读侧消毒：不在合法集合内的存量脏值一律回落 system。
     * 33+ 上真值在系统 per-app locale（见 `ui/i18n/AppLocales.effectiveLanguage`），本格只服务 <33。
     */
    fun getAppLanguage(): String {
        val stored = currentPrefs()[KEY_APP_LANGUAGE] ?: SettingsKeys.Defaults.APP_LANGUAGE
        return if (stored in SettingsKeys.APP_LANGUAGE_VALUES) stored else SettingsKeys.Defaults.APP_LANGUAGE
    }

    /** 是否启用动态取色（Material You）。 */
    fun isDynamicColorEnabled(): Boolean = currentPrefs()[KEY_ENABLE_DYNAMIC_COLOR] ?: SettingsKeys.Defaults.ENABLE_DYNAMIC_COLOR

    /** 颜色预设 ID（"default" | "ocean" | ...）。 */
    fun getColorPreset(): String = currentPrefs()[KEY_COLOR_PRESET] ?: SettingsKeys.Defaults.COLOR_PRESET

    /** 距上次摘要已进行的对话轮数（跨进程存活，见 [SettingsKeys.EXCHANGE_COUNT]）。 */
    fun getExchangeCount(): Int = currentPrefs()[KEY_EXCHANGE_COUNT] ?: 0

    /** 主界面语音开关。 */
    fun isTtsMainEnabled(): Boolean = currentPrefs()[KEY_TTS_MAIN_ENABLED] ?: SettingsKeys.Defaults.TTS_MAIN_ENABLED

    /** 悬浮窗语音开关。 */
    fun isTtsOverlayEnabled(): Boolean = currentPrefs()[KEY_TTS_OVERLAY_ENABLED] ?: SettingsKeys.Defaults.TTS_OVERLAY_ENABLED

    /** 语速（length_scale，1.0 原速）。 */
    fun getTtsLengthScale(): Double = currentPrefs()[KEY_TTS_LENGTH_SCALE] ?: SettingsKeys.Defaults.TTS_LENGTH_SCALE

    /** 日记详情自动朗读（默认关）。 */
    fun isTtsDiaryAutoRead(): Boolean =
        currentPrefs()[KEY_TTS_DIARY_AUTO_READ] ?: SettingsKeys.Defaults.TTS_DIARY_AUTO_READ

    fun isTtsSkipParentheses(): Boolean =
        currentPrefs()[KEY_TTS_SKIP_PARENTHESES] ?: SettingsKeys.Defaults.TTS_SKIP_PARENTHESES

    /** 主页聊天气泡透明度（0.2~1.0，1.0 不透明）。 */
    fun getChatBubbleAlpha(): Double = currentPrefs()[KEY_CHAT_BUBBLE_ALPHA] ?: SettingsKeys.Defaults.CHAT_BUBBLE_ALPHA

    /** 是否启用启动自动检查更新（默认开启）。 */
    fun isAutoUpdateCheckEnabled(): Boolean =
        currentPrefs()[KEY_ENABLE_AUTO_UPDATE_CHECK] ?: SettingsKeys.Defaults.ENABLE_AUTO_UPDATE_CHECK

    /** 是否启用点击取诗（默认关闭）。 */
    fun isClickPoetryEnabled(): Boolean =
        currentPrefs()[KEY_ENABLE_CLICK_POETRY] ?: SettingsKeys.Defaults.ENABLE_CLICK_POETRY

    /** 点击取诗的启用隐私告知是否已确认（默认未确认）。 */
    fun isClickPoetryPrivacyAcked(): Boolean =
        currentPrefs()[KEY_CLICK_POETRY_PRIVACY_ACKED] ?: SettingsKeys.Defaults.CLICK_POETRY_PRIVACY_ACKED

    /** 检索线开关（默认关闭）。 */
    fun isClickPoetrySearchEnabled(): Boolean =
        currentPrefs()[KEY_ENABLE_CLICK_POETRY_SEARCH] ?: SettingsKeys.Defaults.ENABLE_CLICK_POETRY_SEARCH

    /** 检索线启用告知是否已确认（默认未确认；未确认不许外发关键词，桌面双闸同形）。 */
    fun isClickPoetrySearchPrivacyAcked(): Boolean =
        currentPrefs()[KEY_CLICK_POETRY_SEARCH_PRIVACY_ACKED] ?: SettingsKeys.Defaults.CLICK_POETRY_SEARCH_PRIVACY_ACKED

    /** 检索关键词表：逗号/空白分隔解析、去空、按首次出现去重。 */
    fun getClickPoetrySearchKeywords(): List<String> =
        parseClickPoetryKeywords(getClickPoetrySearchKeywordsRaw())

    /** 检索关键词表原文（设置页编辑框用）。 */
    fun getClickPoetrySearchKeywordsRaw(): String =
        currentPrefs()[KEY_CLICK_POETRY_SEARCH_KEYWORDS] ?: SettingsKeys.Defaults.CLICK_POETRY_SEARCH_KEYWORDS

    /** 检索线独立概率（0–100，默认 100）：与随机线各掷各的签。 */
    fun getClickPoetrySearchProbability(): Int =
        currentPrefs()[KEY_CLICK_POETRY_SEARCH_PROBABILITY] ?: SettingsKeys.Defaults.CLICK_POETRY_SEARCH_PROBABILITY

    /** 开发者选项是否已解锁（默认未解锁）。 */
    fun isDeveloperModeEnabled(): Boolean =
        currentPrefs()[KEY_DEVELOPER_MODE_ENABLED] ?: SettingsKeys.Defaults.DEVELOPER_MODE_ENABLED

    /** 单击取诗概率（0–100，默认 100）。悬浮窗单击时同步读，按概率决定是否取诗。 */
    fun getClickPoetryProbability(): Int =
        currentPrefs()[KEY_CLICK_POETRY_PROBABILITY] ?: SettingsKeys.Defaults.CLICK_POETRY_PROBABILITY

    /** 是否把命中框与分区 T 画在主界面上（默认关）。 */
    fun isShowTapZonesEnabled(): Boolean =
        currentPrefs()[KEY_SHOW_TAP_ZONES] ?: SettingsKeys.Defaults.SHOW_TAP_ZONES

    /** 主界面背景壁纸路径（空串 = 默认纯色）。 */
    fun getWallpaperPath(): String = currentPrefs()[KEY_WALLPAPER_PATH] ?: SettingsKeys.Defaults.WALLPAPER_PATH

    /** 主界面背景壁纸模糊强度（0~1，0 = 不模糊）。 */
    fun getWallpaperBlur(): Double = currentPrefs()[KEY_WALLPAPER_BLUR] ?: SettingsKeys.Defaults.WALLPAPER_BLUR

    /** 当前形象：空 = 内置；`live2d:<id>` = 导入目录。 */
    fun getPetForm(): String = currentPrefs()[KEY_PET_FORM] ?: SettingsKeys.Defaults.PET_FORM

    /** 桌宠名（UI 文案专名）；空 = 回落默认「梅尔」。 */
    fun getPetName(): String =
        currentPrefs()[KEY_PET_NAME]?.takeIf { it.isNotBlank() } ?: SettingsKeys.Defaults.PET_NAME

    suspend fun setPetName(name: String) {
        val trimmed = name.trim()
        val value = if (trimmed.isBlank()) "" else trimmed
        cachedPrefs = dataStore.edit { prefs -> prefs[KEY_PET_NAME] = value }
    }

    /**
     * 悬浮窗矩形规格：比例（只取商）、高（dp）、立绘高（dp）、自动开关。
     * 全 0 的 ratio/高 = 还没定过，等内容框量测回填。
     */
    data class OverlayWinSpec(
        val ratioW: Float,
        val ratioH: Float,
        val winHDp: Float,
        val artHDp: Float,
        val auto: Boolean
    ) {
        /** 比例是否可用（两数都 >0）。 */
        val hasRatio: Boolean get() = ratioW > 0f && ratioH > 0f
        val ratio: Float get() = if (hasRatio) ratioW / ratioH else 0f
    }

    private fun clampOverlayRatioSide(v: Float): Float = when {
        v.isNaN() || v.isInfinite() || v < 0f -> 0f
        v == 0f -> 0f
        else -> v.coerceIn(20f, 1000f)
    }

    /** 单边高（dp）合法区间 [48,600]；0 = 未定，原样返回。 */
    fun clampOverlayWinDp(v: Float): Float = when {
        v.isNaN() || v.isInfinite() || v < 0f -> 0f
        v == 0f -> 0f
        else -> v.coerceIn(48f, 600f)
    }

    private fun overlayWinSpecFrom(prefs: Preferences): OverlayWinSpec =
        OverlayWinSpec(
            ratioW = clampOverlayRatioSide(prefs[KEY_OVERLAY_WIN_RATIO_W] ?: SettingsKeys.Defaults.OVERLAY_WIN_RATIO_W),
            ratioH = clampOverlayRatioSide(prefs[KEY_OVERLAY_WIN_RATIO_H] ?: SettingsKeys.Defaults.OVERLAY_WIN_RATIO_H),
            winHDp = clampOverlayWinDp(prefs[KEY_OVERLAY_WIN_H_DP] ?: SettingsKeys.Defaults.OVERLAY_WIN_H_DP),
            artHDp = clampOverlayWinDp(prefs[KEY_OVERLAY_ART_H_DP] ?: SettingsKeys.Defaults.OVERLAY_ART_H_DP),
            auto = prefs[KEY_OVERLAY_WIN_AUTO] ?: SettingsKeys.Defaults.OVERLAY_WIN_AUTO
        )

    /** 同步读，供服务建窗用。 */
    fun getOverlayWinSpec(): OverlayWinSpec = overlayWinSpecFrom(currentPrefs())

    /**
     * 悬浮窗内容框探针是否已完成过初始化（overlay-pinch-zoom-gone）。
     * true = 三件已回填 spec 落盘，之后开窗跳过探针、measuredUnits 直接取满幅离屏框。
     */
    fun isOverlayContentProbeDone(): Boolean =
        currentPrefs()[KEY_OVERLAY_CONTENT_PROBE_DONE] ?: SettingsKeys.Defaults.OVERLAY_CONTENT_PROBE_DONE

    /** 标记探针初始化完成（首次量测回填后调用一次）。 */
    suspend fun setOverlayContentProbeDone() {
        cachedPrefs = dataStore.edit { prefs -> prefs[KEY_OVERLAY_CONTENT_PROBE_DONE] = true }
    }

    /** 悬浮窗「跟随手指」是否开启（默认开）。同步读，供服务侧建窗时取初值。 */
    fun isOverlayTouchFollow(): Boolean =
        currentPrefs()[KEY_OVERLAY_TOUCH_FOLLOW] ?: SettingsKeys.Defaults.OVERLAY_TOUCH_FOLLOW

    /** 写悬浮窗「跟随手指」开关。 */
    suspend fun setOverlayTouchFollow(enabled: Boolean) {
        cachedPrefs = dataStore.edit { prefs -> prefs[KEY_OVERLAY_TOUCH_FOLLOW] = enabled }
    }

    /** 悬浮窗「触摸穿透锁定」当前值。 */
    fun isOverlayTouchLocked(): Boolean =
        currentPrefs()[KEY_OVERLAY_TOUCH_LOCKED] ?: SettingsKeys.Defaults.OVERLAY_TOUCH_LOCKED

    /** 写悬浮窗「触摸穿透锁定」开关（悬浮窗服务订阅 [overlayTouchLockedFlow] 重建窗口）。 */
    suspend fun setOverlayTouchLocked(locked: Boolean) {
        cachedPrefs = dataStore.edit { prefs -> prefs[KEY_OVERLAY_TOUCH_LOCKED] = locked }
    }

    // ── 在场复活档 + 窗在旗标（self-initiative I7，人裁 2026-12-28）──
    /** 当前复活档（同步读，BOOT 门控用；键缺席/未知值落默认 OVERLAY）。 */
    fun getOverlayReviveMode(): com.meapet.mobile.keepalive.ReviveMode =
        com.meapet.mobile.keepalive.ReviveMode.parse(currentPrefs()[KEY_OVERLAY_REVIVE_MODE])

    suspend fun setOverlayReviveMode(mode: com.meapet.mobile.keepalive.ReviveMode) {
        cachedPrefs = dataStore.edit { prefs -> prefs[KEY_OVERLAY_REVIVE_MODE] = mode.name.lowercase() }
    }

    /** 「上次 App 运行时悬浮窗是否在」旗标现值（复活判据输入格）。 */
    fun isOverlayLastPresent(): Boolean =
        currentPrefs()[KEY_OVERLAY_LAST_PRESENT] ?: SettingsKeys.Defaults.OVERLAY_LAST_PRESENT

    /** 写窗在旗标：加窗成功落真、真退出落假；被系统杀不经这条路（不落＝保持真）。 */
    suspend fun setOverlayLastPresent(present: Boolean) {
        cachedPrefs = dataStore.edit { prefs -> prefs[KEY_OVERLAY_LAST_PRESENT] = present }
    }

    /**
     * 局部写入：只动传进来的字段，其余原样留着。
     *
     * 这四格是同一个规格的不同面（比例由量测回填、高由三指写、立绘高由两指写、开关由人拨），
     * 整格覆盖会互相抹掉，所以一律按字段合并。
     */
    suspend fun updateOverlayWinSpec(
        ratioW: Float? = null,
        ratioH: Float? = null,
        winHDp: Float? = null,
        artHDp: Float? = null,
        auto: Boolean? = null
    ) {
        cachedPrefs = dataStore.edit { prefs ->
            val now = overlayWinSpecFrom(prefs)
            prefs[KEY_OVERLAY_WIN_RATIO_W] = ratioW?.let { clampOverlayRatioSide(it) } ?: now.ratioW
            prefs[KEY_OVERLAY_WIN_RATIO_H] = ratioH?.let { clampOverlayRatioSide(it) } ?: now.ratioH
            prefs[KEY_OVERLAY_WIN_H_DP] = winHDp?.let { clampOverlayWinDp(it) } ?: now.winHDp
            prefs[KEY_OVERLAY_ART_H_DP] = artHDp?.let { clampOverlayWinDp(it) } ?: now.artHDp
            prefs[KEY_OVERLAY_WIN_AUTO] = auto ?: now.auto
        }
    }

    /** 导入时纹理单边上限；读出来一律夹进合法值（0 = 原画质，否则 [512, 2048]，不信存储里的值）。 */
    fun getPetTextureMaxEdge(): Int = com.meapet.mobile.live2d.PetFormStore.clampMaxEdge(
        currentPrefs()[KEY_PET_TEXTURE_MAX_EDGE] ?: SettingsKeys.Defaults.PET_TEXTURE_MAX_EDGE
    )

    /** 形象摆位的全局偏移 X（屏幕宽的比例，正=向右）。 */
    fun getPetOffsetX(): Float = com.meapet.mobile.live2d.PetPlacement.clampOffset(
        currentPrefs()[KEY_PET_OFFSET_X] ?: SettingsKeys.Defaults.PET_OFFSET_X
    )

    /** 形象摆位的全局偏移 Y（屏幕高的比例，正=向下）。 */
    fun getPetOffsetY(): Float = com.meapet.mobile.live2d.PetPlacement.clampOffset(
        currentPrefs()[KEY_PET_OFFSET_Y] ?: SettingsKeys.Defaults.PET_OFFSET_Y
    )

    /** 更新检查的 releases API 地址；空串 = 不检查。旧默认存储值经 [resolveUpdateCheckUrl] 换到新仓。 */
    fun getUpdateCheckUrl(): String =
        resolveUpdateCheckUrl(currentPrefs()[KEY_UPDATE_CHECK_URL])

    /**
     * 更新检查 opt-in 是否已答复（unified-ack-gates CHOICE 闸）。
     * 判定口径：resolved 标记已写 **或** 开关键本身显式存在（老首启必经一次
     * enable/disable 写入）——老用户天然已答复、统一页零打扰；只有从没答复过的
     * 机器（新装，或 1.7.0 前装上、没写过开关键的老机器）进 pending（SettingsKeys 有注）。
     */
    fun isUpdateCheckResolved(): Boolean =
        currentPrefs()[KEY_UPDATE_CHECK_RESOLVED] == true ||
            currentPrefs()[KEY_ENABLE_AUTO_UPDATE_CHECK] != null

    /** 答复更新检查 opt-in（写 resolved 标记；开关真值由调用侧另写 ENABLE_AUTO_UPDATE_CHECK）。 */
    suspend fun setUpdateCheckResolved() {
        cachedPrefs = dataStore.edit { prefs -> prefs[KEY_UPDATE_CHECK_RESOLVED] = true }
    }

    /** 形象摆位的全局缩放倍数。 */
    fun getPetScale(): Float = com.meapet.mobile.live2d.PetPlacement.clampScale(
        currentPrefs()[KEY_PET_SCALE] ?: SettingsKeys.Defaults.PET_SCALE
    )

    /** 「导出包里有什么」的告知是否已确认过（默认未确认，首次导出前必弹一次）。 */
    fun isBackupNoticeAcked(): Boolean =
        currentPrefs()[KEY_BACKUP_NOTICE_ACKED] ?: SettingsKeys.Defaults.BACKUP_NOTICE_ACKED

    /** 内置文件选择器开关（built-in-file-picker；出厂默认关，用户显式勾选才申请宽权限）。 */
    fun isBuiltinFilePickerEnabled(): Boolean =
        currentPrefs()[KEY_BUILTIN_FILE_PICKER_ENABLED] ?: SettingsKeys.Defaults.BUILTIN_FILE_PICKER_ENABLED

    val builtinFilePickerFlow: Flow<Boolean> = dataStore.data.map { prefs ->
        prefs[KEY_BUILTIN_FILE_PICKER_ENABLED] ?: SettingsKeys.Defaults.BUILTIN_FILE_PICKER_ENABLED
    }

    /** 上次打开时的 versionCode（0 = 没记录过）。覆盖升级＝当前值比它大，见 [SettingsKeys.LAST_SEEN_VERSION_CODE]。 */
    fun getLastSeenVersionCode(): Int =
        currentPrefs()[KEY_LAST_SEEN_VERSION_CODE] ?: SettingsKeys.Defaults.LAST_SEEN_VERSION_CODE

    /** 记录「这次打开见到的版本号」（升级备份门放行后写；幂等）。 */
    suspend fun setLastSeenVersionCode(code: Int) {
        cachedPrefs = dataStore.edit { prefs -> prefs[KEY_LAST_SEEN_VERSION_CODE] = code }
    }

    /** 地区编码（同步读取；空 = 未设置）。 */
    fun getRegion(): String =
        currentPrefs()[KEY_REGION] ?: SettingsKeys.Defaults.REGION

    /** 是否首次启动（同步读取；默认 true）。 */
    fun isFirstLaunch(): Boolean = currentPrefs()[KEY_FIRST_LAUNCH] ?: true

    /** 识屏总开关（同步读取；默认关——无障碍服务据此决定"读还是不读"）。 */
    fun isScreenRecognitionEnabled(): Boolean =
        currentPrefs()[KEY_SCREEN_RECOGNITION_ENABLED] ?: SettingsKeys.Defaults.SCREEN_RECOGNITION_ENABLED

    /** 识屏无障碍「既往在场」旗标（同步读取；语义见 [SettingsKeys.SCREEN_A11Y_EVER_ENABLED]）。 */
    fun isScreenA11yEverEnabled(): Boolean =
        currentPrefs()[KEY_SCREEN_A11Y_EVER_ENABLED] ?: SettingsKeys.Defaults.SCREEN_A11Y_EVER_ENABLED

    /** 识屏黑名单包名集合（同步读取；默认空）。 */
    fun getScreenRecognitionBlacklist(): Set<String> =
        currentPrefs()[KEY_SCREEN_RECOGNITION_BLACKLIST] ?: emptySet()

    /** 识屏黑名单的显示名缓存（同步读取；默认空）。 */
    fun getScreenRecognitionBlacklistLabels(): Map<String, String> =
        labelsFromSet(currentPrefs()[KEY_SCREEN_RECOGNITION_BLACKLIST_LABELS] ?: emptySet())

    /** 识屏周期自动档触发间隔（秒）。 */
    fun getScreenRecognitionIntervalSec(): Int =
        currentPrefs()[KEY_SCREEN_RECOGNITION_INTERVAL_SEC] ?: SettingsKeys.Defaults.SCREEN_RECOGNITION_INTERVAL_SEC

    /** 识屏周期自动档随机偏移上限（秒）。 */
    fun getScreenRecognitionJitterSec(): Int =
        currentPrefs()[KEY_SCREEN_RECOGNITION_JITTER_SEC] ?: SettingsKeys.Defaults.SCREEN_RECOGNITION_JITTER_SEC

    /** 识屏图像通道（OCR）子开关（同步读取；默认关＝不截屏、不读像素）。 */
    fun isScreenOcrEnabled(): Boolean =
        currentPrefs()[KEY_SCREEN_OCR_ENABLED] ?: SettingsKeys.Defaults.SCREEN_OCR_ENABLED

    /** 启用识图（整屏画面发给模型；默认关＝不离开设备）。 */
    fun isScreenVisionEnabled(): Boolean =
        currentPrefs()[KEY_SCREEN_VISION_ENABLED] ?: SettingsKeys.Defaults.SCREEN_VISION_ENABLED

    /** 聊天模型自身是否支持识图（探测题结果）。 */
    fun isScreenVisionChatModel(): Boolean =
        currentPrefs()[KEY_SCREEN_VISION_CHAT_MODEL] ?: SettingsKeys.Defaults.SCREEN_VISION_CHAT_MODEL

    /** 云端识图模型名（空＝未配置）。 */
    fun getScreenVisionModel(): String =
        currentPrefs()[KEY_SCREEN_VISION_MODEL] ?: SettingsKeys.Defaults.SCREEN_VISION_MODEL

    /** 云端识图累计失败次数。 */
    fun getScreenVisionFailCount(): Int =
        currentPrefs()[KEY_SCREEN_VISION_FAIL_COUNT] ?: SettingsKeys.Defaults.SCREEN_VISION_FAIL_COUNT

    /** 是否勾选「用单独的识图模型」（两模型支的唯一开关）。 */
    fun isScreenVisionTwoModel(): Boolean =
        currentPrefs()[KEY_SCREEN_VISION_TWO_MODEL] ?: SettingsKeys.Defaults.SCREEN_VISION_TWO_MODEL

    /** 周期自动触发开关（同步读取；默认关）。 */
    fun isScreenAutoTriggerEnabled(): Boolean =
        currentPrefs()[KEY_SCREEN_AUTO_TRIGGER_ENABLED] ?: SettingsKeys.Defaults.SCREEN_AUTO_TRIGGER_ENABLED

    /** 本地识图子开关（端侧 SmolVLM2 出画面描述；默认关）。 */
    fun isScreenLocalVisionEnabled(): Boolean =
        currentPrefs()[KEY_SCREEN_LOCAL_VISION_ENABLED] ?: SettingsKeys.Defaults.SCREEN_LOCAL_VISION_ENABLED

    /** 语义嵌入功能开关：检索语义路走不走端侧 dense 腿。显式值优先，无记录默认开（主路）。 */
    fun isEmbeddingEnabled(): Boolean =
        currentPrefs()[KEY_EMBEDDING_ENABLED] ?: SettingsKeys.Defaults.EMBEDDING_ENABLED

    /** 端侧语音识别功能开关（默认开）。关掉只是按住说话不生效，按钮显隐由模型状态决定。 */
    fun isAsrMainEnabled(): Boolean =
        currentPrefs()[KEY_ASR_MAIN_ENABLED] ?: SettingsKeys.Defaults.ASR_MAIN_ENABLED

    /** 语音识别「仅填写」：开了结果只进输入框不自动发送（默认开）。 */
    fun isAsrOnlyFill(): Boolean =
        currentPrefs()[KEY_ASR_ONLY_FILL] ?: SettingsKeys.Defaults.ASR_ONLY_FILL

    /** 整屏翻译功能开关（默认开）。 */
    fun isTranslationEnabled(): Boolean =
        currentPrefs()[KEY_TRANSLATION_ENABLED] ?: SettingsKeys.Defaults.TRANSLATION_ENABLED

    /** 小工具功能开关（默认开）。 */
    fun isToolboxEnabled(): Boolean =
        currentPrefs()[KEY_TOOLBOX_ENABLED] ?: SettingsKeys.Defaults.TOOLBOX_ENABLED

    /** 某一项小工具的独立开关（翻译那项走 isTranslationEnabled，这里只管其余四项）。 */
    fun isToolboxItemEnabled(id: String): Boolean = when (id) {
        com.meapet.mobile.screen.dlc.ToolboxCapabilities.OCR_COPY ->
            currentPrefs()[KEY_TOOLBOX_OCR_COPY_ENABLED] ?: SettingsKeys.Defaults.TOOLBOX_OCR_COPY_ENABLED
        com.meapet.mobile.screen.dlc.ToolboxCapabilities.OCR_READ_ALOUD ->
            currentPrefs()[KEY_TOOLBOX_OCR_READ_ALOUD_ENABLED] ?: SettingsKeys.Defaults.TOOLBOX_OCR_READ_ALOUD_ENABLED
        com.meapet.mobile.screen.dlc.ToolboxCapabilities.CLEAR_TRANSLATION ->
            currentPrefs()[KEY_TOOLBOX_CLEAR_TRANSLATION_ENABLED] ?: SettingsKeys.Defaults.TOOLBOX_CLEAR_TRANSLATION_ENABLED
        com.meapet.mobile.screen.dlc.ToolboxCapabilities.FPS_OVERLAY ->
            currentPrefs()[KEY_TOOLBOX_FPS_ENABLED] ?: SettingsKeys.Defaults.TOOLBOX_FPS_ENABLED
        com.meapet.mobile.screen.dlc.ToolboxCapabilities.SCREEN_TRANSLATE -> isTranslationEnabled()
        else -> true
    }

    /** 整屏翻译目标语言。 */
    fun getTranslationTargetLang(): String =
        currentPrefs()[KEY_TRANSLATION_TARGET_LANG]?.takeIf { it in SettingsKeys.TRANSLATION_TARGET_LANGUAGES }
            ?: SettingsKeys.Defaults.TRANSLATION_TARGET_LANG

    // ── 写入方法 ──────────────────────────────────────
    // edit 返回写入后的最新快照，随手更新缓存，保证同步 getter 读己之写

    /** 仅内部/迁移编排用；「当前选择」写入一律走 [writeCurrentSelection]。 */
    private suspend fun setApiKey(key: String) {
        val provider = dataKeyProvider
        val stored = if (provider != null && isAtRestEncryptionEnabled()) {
            com.meapet.mobile.security.ValueCipher.encode(key, provider)
        } else {
            key
        }
        cachedPrefs = dataStore.edit { prefs -> prefs[KEY_API_KEY] = stored }
        Log.d(TAG, "API Key updated")
    }

    /** 常驻加密总开关（写侧口径；读侧看值的自描述，不查这里）。 */
    fun isAtRestEncryptionEnabled(): Boolean =
        currentPrefs()[KEY_AT_REST_ENCRYPTION_ENABLED] ?: SettingsKeys.Defaults.AT_REST_ENCRYPTION_ENABLED

    /** 总开关落盘。迁移编排成功之前不写 true——失败保持原态由调用方兜。 */
    suspend fun setAtRestEncryptionEnabled(enabled: Boolean) {
        cachedPrefs = dataStore.edit { prefs -> prefs[KEY_AT_REST_ENCRYPTION_ENABLED] = enabled }
        Log.i(TAG, "At-rest encryption toggle set to $enabled")
    }

    /** API Key 现值原样（不透明编解码）——迁移编排专用，双支路的"这一路"走它。 */
    fun peekApiKeyRawStored(): String = currentPrefs()[KEY_API_KEY] ?: ""

    /** 迁移编排专用：把存储值按给定变换改写（明文↔k1: 密文），不碰其他键。 */
    suspend fun rewriteApiKeyStored(transform: (String) -> String) {
        // 变换放进 edit 内：读-改-写是 DataStore 的一次原子事务，转换途中新设的 Key 不会被旧快照盖掉
        cachedPrefs = dataStore.edit { prefs ->
            prefs[KEY_API_KEY] = transform(prefs[KEY_API_KEY] ?: "")
        }
    }

    // ── ApiKeySettings（迁移编排的三路接缝，委托上面三法） ──────────

    override fun peekRawStored(): String = peekApiKeyRawStored()

    override suspend fun rewriteStored(transform: (String) -> String) = rewriteApiKeyStored(transform)

    override var atRestEnabled: Boolean
        get() = isAtRestEncryptionEnabled()
        set(value) {
            // 接口要同步 setter，DataStore 只有异步 edit——冷启动快照已预热，
            // 这里 runBlocking 的阻塞窗口只在一次性切换时出现（毫秒级）
            cachedPrefs = kotlinx.coroutines.runBlocking {
                dataStore.edit { prefs -> prefs[KEY_AT_REST_ENCRYPTION_ENABLED] = value }
            }
        }

    private suspend fun setApiUrl(url: String) {
        cachedPrefs = dataStore.edit { prefs -> prefs[KEY_API_URL] = url }
        Log.d(TAG, "API URL updated: $url")
    }

    private suspend fun setModel(model: String) {
        cachedPrefs = dataStore.edit { prefs -> prefs[KEY_MODEL] = model }
    }

    /**
     * 老三键的镜像写回（multi-provider 兼容层/统一接口）。
     *
     * 老键 api_key/api_url/model 的**工程语义改为「当前选择」**：下游几十处继续读它们，
     * 新 provider 系统在切换/编辑时把当前值写回这三个键，保持镜像同步。key 走与 setApiKey
     * 相同的加密口径，保证 getApiKey() 读回来一致。
     */
    suspend fun writeCurrentSelection(selection: CurrentSelection) {
        val kp = dataKeyProvider
        val storedKey = if (kp != null && isAtRestEncryptionEnabled()) {
            com.meapet.mobile.security.ValueCipher.encode(selection.apiKey, kp)
        } else selection.apiKey
        cachedPrefs = dataStore.edit { prefs ->
            // 一次写全五键——闸门：任何"当前选择"写入都必须构造完整 CurrentSelection，
            // 编译期杜绝只写其中一维（此前单键 setter 与镜像混用导致状态错配）。
            prefs[KEY_API_KEY] = storedKey
            prefs[KEY_API_URL] = selection.apiUrl
            prefs[KEY_MODEL] = selection.model
            prefs[KEY_PROTOCOL] = selection.protocol.wire
            prefs[KEY_REASONING_EFFORT] = selection.effort
        }
    }

    suspend fun setTemperature(temp: Double) {
        cachedPrefs = dataStore.edit { prefs -> prefs[KEY_TEMPERATURE] = temp }
    }

    suspend fun setMaxTokens(tokens: Int) {
        cachedPrefs = dataStore.edit { prefs -> prefs[KEY_MAX_TOKENS] = tokens }
    }

    /**
     * 写模型上下文窗口。**校验在写入侧**：装不下就当场拒，不写进去一个算不出预算的值——
     * 读的时候静默夹一个数，人看到的和生效的就不是一回事了。
     * @return null = 已写入；否则是要展示的拒绝理由
     */
    suspend fun setContextWindowTokens(tokens: Int, outputReserve: Int): com.meapet.mobile.chat.ContextBudget.Reason? {
        val reason = com.meapet.mobile.chat.ContextBudget.validate(tokens, outputReserve) ?: run {
            cachedPrefs = dataStore.edit { prefs -> prefs[KEY_CONTEXT_WINDOW_TOKENS] = tokens }
            return null
        }
        return reason
    }

    suspend fun setEnableMemory(enabled: Boolean) {
        cachedPrefs = dataStore.edit { prefs -> prefs[KEY_ENABLE_MEMORY] = enabled }
    }

    /** 开关知识库检索（设置页每次拨动都落盘；只关闸不删库）。 */
    suspend fun setEnableKnowledge(enabled: Boolean) {
        cachedPrefs = dataStore.edit { prefs -> prefs[KEY_ENABLE_KNOWLEDGE] = enabled }
    }

    /** 记录知识库「云端寻找」回退的知情已确认（只写 true，幂等）。 */
    suspend fun setKnowledgeCloudSweepAcked() {
        cachedPrefs = dataStore.edit { prefs -> prefs[KEY_KNOWLEDGE_CLOUD_SWEEP_ACKED] = true }
    }

    /** 记录日记生成的知情已确认（只写 true，幂等；确认后生成闸常开）。 */
    suspend fun setKnowledgeGenAcked() {
        cachedPrefs = dataStore.edit { prefs -> prefs[KEY_KNOWLEDGE_GEN_ACKED] = true }
    }

    /** 开关日记生成功能（设置页拨动落盘；只关功能不删已写日记）。 */
    suspend fun setDiaryGenerationEnabled(enabled: Boolean) {
        cachedPrefs = dataStore.edit { prefs -> prefs[KEY_ENABLE_DIARY_GENERATION] = enabled }
    }

    /** 开关每日开场白（设置页拨动落盘；AckGate.DAILY_OPENING 的 enabled）。 */
    suspend fun setDailyOpeningEnabled(enabled: Boolean) {
        cachedPrefs = dataStore.edit { prefs -> prefs[KEY_ENABLE_DAILY_OPENING] = enabled }
    }

    /** 记录开场白出端告知已处理（只写 true，幂等；AckGate.DAILY_OPENING 的 notified）。 */
    suspend fun setDailyOpeningAcked() {
        cachedPrefs = dataStore.edit { prefs -> prefs[KEY_DAILY_OPENING_ACKED] = true }
    }

    /** 写开场白订阅源原文（换行分隔；UI 侧整串覆写）。 */
    suspend fun setDailyOpeningRssUrls(raw: String) {
        cachedPrefs = dataStore.edit { prefs -> prefs[KEY_DAILY_OPENING_RSS_URLS] = raw }
    }

    /** 记开场白最近一次发起生成的日期（ISO 日期串）。**发起生成前**调用：失败/崩溃都不当天重跑。 */
    suspend fun setOpeningLastDate(date: String) {
        cachedPrefs = dataStore.edit { prefs -> prefs[KEY_OPENING_LAST_DATE] = date }
    }

    /** 写开场白兜底选句持久化原文（见 FallbackPickStore.PickStateCodec）。 */
    suspend fun setOpeningFallbackPick(raw: String) {
        cachedPrefs = dataStore.edit { prefs -> prefs[KEY_OPENING_FALLBACK_PICK] = raw }
    }

    // ── talkNow setters（self-initiative M2）──
    /** 开关 talkNow（设置页拨动落盘；AckGate.TALK_NOW 的 enabled）。 */
    suspend fun setTalkNowEnabled(enabled: Boolean) {
        cachedPrefs = dataStore.edit { prefs -> prefs[KEY_TALK_NOW_ENABLED] = enabled }
    }

    /** 记录 talkNow 出端告知已处理（只写 true，幂等；AckGate.TALK_NOW 的 notified）。 */
    suspend fun setTalkNowAcked() {
        cachedPrefs = dataStore.edit { prefs -> prefs[KEY_TALK_NOW_ACKED] = true }
    }

    suspend fun setTalkNowIntervalSec(sec: Int) {
        cachedPrefs = dataStore.edit { prefs -> prefs[KEY_TALK_NOW_INTERVAL_SEC] = sec.coerceAtLeast(1) }
    }

    suspend fun setTalkNowJitterSec(sec: Int) {
        cachedPrefs = dataStore.edit { prefs -> prefs[KEY_TALK_NOW_JITTER_SEC] = sec.coerceAtLeast(0) }
    }

    suspend fun setTalkNowOnLaunch(enabled: Boolean) {
        cachedPrefs = dataStore.edit { prefs -> prefs[KEY_TALK_NOW_ON_LAUNCH] = enabled }
    }

    suspend fun setTalkNowDailyCap(cap: Int) {
        cachedPrefs = dataStore.edit { prefs -> prefs[KEY_TALK_NOW_DAILY_CAP] = cap.coerceAtLeast(0) }
    }

    suspend fun setEnableAutoSummary(enabled: Boolean) {
        cachedPrefs = dataStore.edit { prefs -> prefs[KEY_ENABLE_AUTO_SUMMARY] = enabled }
    }

    suspend fun setSummaryInterval(interval: Int) {
        cachedPrefs = dataStore.edit { prefs -> prefs[KEY_SUMMARY_INTERVAL] = interval }
    }

    suspend fun setExchangeCount(count: Int) {
        cachedPrefs = dataStore.edit { prefs -> prefs[KEY_EXCHANGE_COUNT] = count }
    }

    suspend fun setSystemPrompt(prompt: String) {
        cachedPrefs = dataStore.edit { prefs -> prefs[KEY_SYSTEM_PROMPT] = prompt }
    }

    /**
     * 复位 System Prompt（i18n L4-B）：**删键**而不是写默认值——「出厂」这一格的语义
     * 是键缺席，删掉后各语言各取各的变体。旧版把 zh 变体写回盘上的行为由
     * [getSystemPrompt] 的等值归一在读取侧兜住。
     */
    suspend fun removeSystemPrompt() {
        cachedPrefs = dataStore.edit { prefs -> prefs.remove(KEY_SYSTEM_PROMPT) }
    }

    suspend fun setThemeMode(mode: String) {
        cachedPrefs = dataStore.edit { prefs -> prefs[KEY_THEME_MODE] = mode }
    }

    /**
     * 应用语言落盘。写侧同样消毒：非法 tag 一律落 system。
     * 仅 <33 由切换链路写入（33+ 走 LocaleManager，系统自持久化）。
     */
    suspend fun setAppLanguage(tag: String) {
        val clean = if (tag in SettingsKeys.APP_LANGUAGE_VALUES) tag else SettingsKeys.Defaults.APP_LANGUAGE
        cachedPrefs = dataStore.edit { prefs -> prefs[KEY_APP_LANGUAGE] = clean }
    }

    suspend fun setEnableDynamicColor(enabled: Boolean) {
        cachedPrefs = dataStore.edit { prefs -> prefs[KEY_ENABLE_DYNAMIC_COLOR] = enabled }
    }

    suspend fun setColorPreset(preset: String) {
        cachedPrefs = dataStore.edit { prefs -> prefs[KEY_COLOR_PRESET] = preset }
    }

    suspend fun markFirstLaunchDone() {
        cachedPrefs = dataStore.edit { prefs -> prefs[KEY_FIRST_LAUNCH] = false }
    }

    suspend fun setTtsMainEnabled(enabled: Boolean) {
        cachedPrefs = dataStore.edit { prefs -> prefs[KEY_TTS_MAIN_ENABLED] = enabled }
    }

    suspend fun setTtsOverlayEnabled(enabled: Boolean) {
        cachedPrefs = dataStore.edit { prefs -> prefs[KEY_TTS_OVERLAY_ENABLED] = enabled }
    }

    suspend fun setTtsLengthScale(scale: Double) {
        cachedPrefs = dataStore.edit { prefs -> prefs[KEY_TTS_LENGTH_SCALE] = scale }
    }

    suspend fun setTtsDiaryAutoRead(enabled: Boolean) {
        cachedPrefs = dataStore.edit { prefs -> prefs[KEY_TTS_DIARY_AUTO_READ] = enabled }
    }

    suspend fun setTtsSkipParentheses(enabled: Boolean) {
        cachedPrefs = dataStore.edit { prefs -> prefs[KEY_TTS_SKIP_PARENTHESES] = enabled }
    }

    /** 下限 0.6：再低就变成「隔着毛玻璃读命令」，装机已经证明 0.96 都不干净。 */
    fun clampSlashPreviewAlpha(v: Double): Double =
        if (v.isNaN()) SettingsKeys.Defaults.SLASH_PREVIEW_ALPHA else v.coerceIn(0.6, 1.0)

    fun getSlashPreviewAlpha(): Double = clampSlashPreviewAlpha(
        currentPrefs()[KEY_SLASH_PREVIEW_ALPHA] ?: SettingsKeys.Defaults.SLASH_PREVIEW_ALPHA
    )

    suspend fun setSlashPreviewAlpha(alpha: Double) {
        cachedPrefs = dataStore.edit { prefs -> prefs[KEY_SLASH_PREVIEW_ALPHA] = clampSlashPreviewAlpha(alpha) }
    }

    suspend fun setChatBubbleAlpha(alpha: Double) {
        cachedPrefs = dataStore.edit { prefs -> prefs[KEY_CHAT_BUBBLE_ALPHA] = alpha }
    }

    suspend fun setEnableAutoUpdateCheck(enabled: Boolean) {
        cachedPrefs = dataStore.edit { prefs -> prefs[KEY_ENABLE_AUTO_UPDATE_CHECK] = enabled }
    }

    /** 开关点击取诗（设置页每次拨动都落盘）。 */
    suspend fun setClickPoetryEnabled(enabled: Boolean) {
        cachedPrefs = dataStore.edit { prefs -> prefs[KEY_ENABLE_CLICK_POETRY] = enabled }
    }

    /** 记录点击取诗的启用隐私告知已确认（只写 true，幂等）。 */
    suspend fun setClickPoetryPrivacyAcked() {
        cachedPrefs = dataStore.edit { prefs -> prefs[KEY_CLICK_POETRY_PRIVACY_ACKED] = true }
    }

    /** 开关检索线（设置页每次拨动都落盘）。 */
    suspend fun setClickPoetrySearchEnabled(enabled: Boolean) {
        cachedPrefs = dataStore.edit { prefs -> prefs[KEY_ENABLE_CLICK_POETRY_SEARCH] = enabled }
    }

    /** 记录检索线的启用告知已确认（只写 true，幂等）。 */
    suspend fun setClickPoetrySearchPrivacyAcked() {
        cachedPrefs = dataStore.edit { prefs -> prefs[KEY_CLICK_POETRY_SEARCH_PRIVACY_ACKED] = true }
    }

    /** 写入检索关键词表（存原文，读时解析；空表不拦——生效判定在门控侧按"没词就不参与"处理）。 */
    suspend fun setClickPoetrySearchKeywords(raw: String) {
        cachedPrefs = dataStore.edit { prefs -> prefs[KEY_CLICK_POETRY_SEARCH_KEYWORDS] = raw }
    }

    /** 写入检索线概率，越界值钳到 [0, 100]（与随机线 setter 同形）。 */
    suspend fun setClickPoetrySearchProbability(percent: Int) {
        val clamped = percent.coerceIn(0, 100)
        cachedPrefs = dataStore.edit { prefs -> prefs[KEY_CLICK_POETRY_SEARCH_PROBABILITY] = clamped }
    }

    /** 解锁开发者选项（只写 true，幂等；不提供回关入口是有意口径）。 */
    suspend fun setDeveloperModeEnabled() {
        cachedPrefs = dataStore.edit { prefs -> prefs[KEY_DEVELOPER_MODE_ENABLED] = true }
    }

    /** 写入单击取诗概率，越界值钳到 [0, 100]。 */
    suspend fun setClickPoetryProbability(percent: Int) {
        val clamped = percent.coerceIn(0, 100)
        cachedPrefs = dataStore.edit { prefs -> prefs[KEY_CLICK_POETRY_PROBABILITY] = clamped }
    }

    suspend fun setShowTapZones(enabled: Boolean) {
        cachedPrefs = dataStore.edit { prefs -> prefs[KEY_SHOW_TAP_ZONES] = enabled }
    }

    suspend fun setWallpaperPath(path: String) {
        cachedPrefs = dataStore.edit { prefs -> prefs[KEY_WALLPAPER_PATH] = path }
    }

    /** 助手头像整值（见 `SettingsKeys.AVATAR` 的三态编码）。 */
    fun getAvatar(): String = currentPrefs()[KEY_AVATAR] ?: SettingsKeys.Defaults.AVATAR

    suspend fun setAvatar(value: String) {
        cachedPrefs = dataStore.edit { prefs -> prefs[KEY_AVATAR] = value }
    }

    /** 是否显示助手头像。设备本地显示偏好，不进备份包（`show_tap_zones` 先例）。 */
    fun isShowAvatar(): Boolean = currentPrefs()[KEY_SHOW_AVATAR] ?: SettingsKeys.Defaults.SHOW_AVATAR

    suspend fun setShowAvatar(value: Boolean) {
        cachedPrefs = dataStore.edit { prefs -> prefs[KEY_SHOW_AVATAR] = value }
    }

    suspend fun setPetForm(form: String) {
        cachedPrefs = dataStore.edit { prefs -> prefs[KEY_PET_FORM] = form }
    }

    /** 写入口也夹：合法值只有 512/1024/2048 与 0（原画质），随手填的大数一律回到默认上限。 */
    suspend fun setPetTextureMaxEdge(edge: Int) {
        val clamped = com.meapet.mobile.live2d.PetFormStore.clampMaxEdge(edge)
        cachedPrefs = dataStore.edit { prefs -> prefs[KEY_PET_TEXTURE_MAX_EDGE] = clamped }
    }

    /**
     * 全局摆位偏移。这里只夹脏值轨（±1.0 屏比例），不是可达范围——
     * 真正的可达带随形态与缩放变，见 `PortraitFit.offsetBand`，它只在拖拽那一路施加。
     * 读盘侧不能拿带夹：带要几何，而启动时 GL 还没起。
     */
    suspend fun setPetOffsetX(offset: Float) {
        val clamped = com.meapet.mobile.live2d.PetPlacement.clampOffset(offset)
        cachedPrefs = dataStore.edit { prefs -> prefs[KEY_PET_OFFSET_X] = clamped }
    }

    suspend fun setPetOffsetY(offset: Float) {
        val clamped = com.meapet.mobile.live2d.PetPlacement.clampOffset(offset)
        cachedPrefs = dataStore.edit { prefs -> prefs[KEY_PET_OFFSET_Y] = clamped }
    }

    /** 全局缩放倍数（一份值服所有形象，用户 2026-11-04 裁）。 */
    /**
     * 更新检查地址。存前 trim——用户多半是从浏览器地址栏粘来的，尾部空白不是他想要的值。
     * 不做格式校验：填错了让检测自己报 HTTP 失败，比在这里猜"什么算合法 URL"诚实。
     */
    suspend fun setUpdateCheckUrl(url: String) {
        cachedPrefs = dataStore.edit { prefs -> prefs[KEY_UPDATE_CHECK_URL] = url.trim() }
    }

    suspend fun setPetScale(scale: Float) {
        val clamped = com.meapet.mobile.live2d.PetPlacement.clampScale(scale)
        cachedPrefs = dataStore.edit { prefs -> prefs[KEY_PET_SCALE] = clamped }
    }

    // ── 每形象基准校准偏移（pet-hitbox-debt，人裁 2026-12-11：DataStore 派生键）──
    //
    // 键是动态的（SettingsKeys.petCalibXKeyOf/YKeyOf），所以这里不走成员 Key 常量，
    // 每次按选中值现算——与 ProviderStore 的 provider_key_<id> 同一形态。
    // 语义与全局摆位不同：这不是"把形象挪到哪"，是"这套立绘的居中基准该往哪补"，
    // 只喂基准矩形（命中/分区/可达带），不进 PetPlacement 的 Placement、不改画面。

    /** 某套形象的基准校准 X（屏幕宽比例）；没校准过 = 0（内置偏移实测为零，未配置即恒等）。 */
    fun getPetCalibX(form: String): Float = com.meapet.mobile.live2d.PetPlacement.clampOffset(
        currentPrefs()[floatPreferencesKey(SettingsKeys.petCalibXKeyOf(form))] ?: 0f
    )

    fun getPetCalibY(form: String): Float = com.meapet.mobile.live2d.PetPlacement.clampOffset(
        currentPrefs()[floatPreferencesKey(SettingsKeys.petCalibYKeyOf(form))] ?: 0f
    )

    suspend fun setPetCalibX(form: String, v: Float) {
        val clamped = com.meapet.mobile.live2d.PetPlacement.clampOffset(v)
        val key = floatPreferencesKey(SettingsKeys.petCalibXKeyOf(form))
        cachedPrefs = dataStore.edit { prefs -> prefs[key] = clamped }
    }

    suspend fun setPetCalibY(form: String, v: Float) {
        val clamped = com.meapet.mobile.live2d.PetPlacement.clampOffset(v)
        val key = floatPreferencesKey(SettingsKeys.petCalibYKeyOf(form))
        cachedPrefs = dataStore.edit { prefs -> prefs[key] = clamped }
    }

    /**
     * 删掉某套形象的两条校准键。派生键不随形象目录走（目录删了键还留在 DataStore），
     * 所以形象删除时必须显式清——孤儿键不会显示在任何 UI，但会随备份往返漂在各机上。
     */
    suspend fun removePetCalib(form: String) {
        val kx = floatPreferencesKey(SettingsKeys.petCalibXKeyOf(form))
        val ky = floatPreferencesKey(SettingsKeys.petCalibYKeyOf(form))
        cachedPrefs = dataStore.edit { prefs -> prefs.remove(kx); prefs.remove(ky) }
    }

    /** 组件摆位表整表写。写前消毒（同读盘口径），表短、整存整取比逐键诚实。 */
    suspend fun setWidgets(list: List<com.meapet.mobile.widget.WidgetPlacement>) {
        val clean = com.meapet.mobile.widget.WidgetCatalog.sanitize(list)
        cachedPrefs = dataStore.edit { prefs -> prefs[KEY_WIDGETS] = com.meapet.mobile.widget.WidgetJson.encode(clean) }
    }

    /**
     * 首日只落一次：已有值（>0）时**一个字都不写**。
     *
     * 这不是幂等 convenience——是语义本身：/clear、恢复备份都不该把「从认识到现在」拨回今天。
     * 用 update 而不是先读后写，是为了让并发首条消息的两个写者里只有一个真正落值。
     */
    suspend fun ensureFirstChatDate(ts: Long) {
        if (ts <= 0L) return
        cachedPrefs = dataStore.edit { prefs ->
            val current = prefs[KEY_FIRST_CHAT_DATE] ?: 0L
            if (current <= 0L) prefs[KEY_FIRST_CHAT_DATE] = ts
        }
    }

    /** 地区编码整值写（trim；空 = 未设置，地点/天气组件回占位档）。 */
    suspend fun setRegion(code: String) {
        cachedPrefs = dataStore.edit { prefs -> prefs[KEY_REGION] = code.trim() }
    }

    /** 在途对局存档整值写；空串 = 清档（局终/重开时）。 */
    suspend fun setGameState(json: String) {
        cachedPrefs = dataStore.edit { prefs -> prefs[KEY_GAME_STATE] = json }
    }

    /** 同步读在途对局存档（启动恢复用）。 */
    /** 五子棋棋风（与提示词同属性格，对话页可改）。 */
    fun getGomokuStyle(): com.meapet.mobile.game.GomokuStyle =
        runCatching {
            com.meapet.mobile.game.GomokuStyle.valueOf(
                currentPrefs()[KEY_GOMOKU_STYLE] ?: SettingsKeys.Defaults.GOMOKU_STYLE
            )
        }.getOrDefault(com.meapet.mobile.game.GomokuStyle.DEFENSIVE)

    suspend fun setGomokuStyle(style: com.meapet.mobile.game.GomokuStyle) {
        cachedPrefs = dataStore.edit { prefs -> prefs[KEY_GOMOKU_STYLE] = style.name }
    }

    /** 围棋路数档位（9/13/19）；非法值回落 9。 */
    fun getGoBoardSize(): Int = com.meapet.mobile.game.GoEngine.normalizeBoardSize(
        currentPrefs()[KEY_GO_BOARD_SIZE] ?: SettingsKeys.Defaults.GO_BOARD_SIZE
    )

    /** 设置围棋路数档位，写盘前先收敛到合法档位。 */
    suspend fun setGoBoardSize(size: Int) {
        val normalized = com.meapet.mobile.game.GoEngine.normalizeBoardSize(size)
        cachedPrefs = dataStore.edit { prefs -> prefs[KEY_GO_BOARD_SIZE] = normalized }
    }

    // ── 好感度当前值 a（人裁 2026-11-26）──
    fun getAffection(): Int = currentPrefs()[KEY_AFFECTION] ?: SettingsKeys.Defaults.AFFECTION

    suspend fun setAffection(value: Int) {
        cachedPrefs = dataStore.edit { it[KEY_AFFECTION] = value }
    }

    /**
     * 守恒更新：a += Δb，饱和加法防溢出（不回绕成负数）。
     * 调用方（好感度服务）在改/删/重生成日记时按 b 的增量调用这个。
     */
    suspend fun adjustAffection(delta: Int) {
        val current = getAffection()
        val next = when {
            delta > 0 && current > Int.MAX_VALUE - delta -> Int.MAX_VALUE
            delta < 0 && current < Int.MIN_VALUE - delta -> Int.MIN_VALUE
            else -> current + delta
        }
        cachedPrefs = dataStore.edit { it[KEY_AFFECTION] = next }
    }

    /** 小游戏 AI 节奏档位（0快/1中/2慢）。 */
    fun getGameAiPace(): Int = currentPrefs()[KEY_GAME_PACE] ?: SettingsKeys.Defaults.GAME_AI_PACE

    /** 设置小游戏 AI 节奏档位。 */
    suspend fun setGameAiPace(pace: Int) {
        cachedPrefs = dataStore.edit { prefs ->
            prefs[KEY_GAME_PACE] = pace.coerceIn(0, 2)
        }
    }

    fun getGameState(): String =
        currentPrefs()[KEY_GAME_STATE] ?: SettingsKeys.Defaults.GAME_STATE

    /** 最近一次请求的上下文用量读数（JSON，空＝从未请求过）。 */
    fun getContextUsage(): String = currentPrefs()[KEY_CONTEXT_USAGE].orEmpty()

    /** 上下文用量读数随每次请求落盘，跨启动留存。 */
    suspend fun setContextUsage(json: String) {
        cachedPrefs = dataStore.edit { it[KEY_CONTEXT_USAGE] = json }
    }

    suspend fun setWallpaperBlur(blur: Double) {
        cachedPrefs = dataStore.edit { prefs -> prefs[KEY_WALLPAPER_BLUR] = blur }
    }

    suspend fun setScreenRecognitionEnabled(enabled: Boolean) {
        cachedPrefs = dataStore.edit { prefs -> prefs[KEY_SCREEN_RECOGNITION_ENABLED] = enabled }
        Log.i(TAG, "识屏总开关: $enabled")
    }

    /** 旗标落盘——无障碍服务连接/急救成功的现场写入，写入侧禁止直翻 false（消歧走 onUnbind）。 */
    suspend fun setScreenA11yEverEnabled(enabled: Boolean) {
        cachedPrefs = dataStore.edit { prefs -> prefs[KEY_SCREEN_A11Y_EVER_ENABLED] = enabled }
        Log.i(TAG, "识屏无障碍既往在场旗标: $enabled")
    }

    suspend fun setScreenRecognitionBlacklist(packages: Set<String>) {
        cachedPrefs = dataStore.edit { prefs -> prefs[KEY_SCREEN_RECOGNITION_BLACKLIST] = packages }
    }

    /**
     * 黑名单逐条增删 + 同步显示名缓存——一次 edit 原子写两键，避免集合与标签漂移。
     * 排除时记下 label，撤销时删掉，标签只保留当前黑名单里的项。
     */
    suspend fun setScreenRecognitionBlacklistEntry(packageName: String, label: String, excluded: Boolean) {
        cachedPrefs = dataStore.edit { prefs ->
            val current = prefs[KEY_SCREEN_RECOGNITION_BLACKLIST] ?: emptySet()
            prefs[KEY_SCREEN_RECOGNITION_BLACKLIST] =
                if (excluded) current + packageName else current - packageName
            val labels = (prefs[KEY_SCREEN_RECOGNITION_BLACKLIST_LABELS] ?: emptySet()).toMutableSet()
            labels.removeAll { it.substringBefore('\u0000') == packageName }
            if (excluded) labels += "$packageName${LABEL_SEP}$label"
            prefs[KEY_SCREEN_RECOGNITION_BLACKLIST_LABELS] = labels
        }
    }

    /** 把「包名\u0000显示名」集合还原成 map；无分隔符的脏项跳过。 */
    private fun labelsFromSet(set: Set<String>): Map<String, String> =
        set.mapNotNull {
            val i = it.indexOf(LABEL_SEP)
            if (i < 0) null else it.substring(0, i) to it.substring(i + 1)
        }.toMap()

    suspend fun setScreenRecognitionIntervalSec(sec: Int) {
        cachedPrefs = dataStore.edit { prefs -> prefs[KEY_SCREEN_RECOGNITION_INTERVAL_SEC] = sec }
    }

    suspend fun setScreenRecognitionJitterSec(sec: Int) {
        cachedPrefs = dataStore.edit { prefs -> prefs[KEY_SCREEN_RECOGNITION_JITTER_SEC] = sec }
    }

    suspend fun setScreenOcrEnabled(enabled: Boolean) {
        cachedPrefs = dataStore.edit { prefs -> prefs[KEY_SCREEN_OCR_ENABLED] = enabled }
    }

    /** 开关识图。**切换开关同时清零失败计数**——用户重开即视为重新试探云端。 */
    suspend fun setScreenVisionEnabled(enabled: Boolean) {
        cachedPrefs = dataStore.edit { prefs ->
            prefs[KEY_SCREEN_VISION_ENABLED] = enabled
            if (enabled) prefs.remove(KEY_SCREEN_VISION_FAIL_COUNT)
        }
    }

    /** 记录探测结果（聊天模型能否识图）。**改判同时清零失败计数**。 */
    suspend fun setScreenVisionChatModel(supported: Boolean) {
        cachedPrefs = dataStore.edit { prefs ->
            prefs[KEY_SCREEN_VISION_CHAT_MODEL] = supported
            prefs.remove(KEY_SCREEN_VISION_FAIL_COUNT)
        }
    }

    /** 设置云端识图模型名（空白＝未配置）。改配置同时清零失败计数。 */
    suspend fun setScreenVisionModel(model: String) {
        cachedPrefs = dataStore.edit { prefs ->
            prefs[KEY_SCREEN_VISION_MODEL] = model.trim()
            prefs.remove(KEY_SCREEN_VISION_FAIL_COUNT)
        }
    }

    /** 累加一次云端识图失败（返回累计值）。 */
    suspend fun incrementScreenVisionFailCount(): Int {
        var next = SettingsKeys.Defaults.SCREEN_VISION_FAIL_COUNT
        cachedPrefs = dataStore.edit { prefs ->
            next = (prefs[KEY_SCREEN_VISION_FAIL_COUNT] ?: 0) + 1
            prefs[KEY_SCREEN_VISION_FAIL_COUNT] = next
        }
        return next
    }

    /** 勾选/取消「用单独的识图模型」；切换即清零失败计数。 */
    suspend fun setScreenVisionTwoModel(enabled: Boolean) {
        cachedPrefs = dataStore.edit { prefs ->
            prefs[KEY_SCREEN_VISION_TWO_MODEL] = enabled
            prefs.remove(KEY_SCREEN_VISION_FAIL_COUNT)
        }
    }

    suspend fun setScreenAutoTriggerEnabled(enabled: Boolean) {
        cachedPrefs = dataStore.edit { prefs -> prefs[KEY_SCREEN_AUTO_TRIGGER_ENABLED] = enabled }
    }

    suspend fun setScreenLocalVisionEnabled(enabled: Boolean) {
        cachedPrefs = dataStore.edit { prefs -> prefs[KEY_SCREEN_LOCAL_VISION_ENABLED] = enabled }
    }

    suspend fun setEmbeddingEnabled(enabled: Boolean) {
        cachedPrefs = dataStore.edit { prefs -> prefs[KEY_EMBEDDING_ENABLED] = enabled }
    }

    suspend fun setAsrMainEnabled(enabled: Boolean) {
        cachedPrefs = dataStore.edit { prefs -> prefs[KEY_ASR_MAIN_ENABLED] = enabled }
    }

    suspend fun setAsrOnlyFill(enabled: Boolean) {
        cachedPrefs = dataStore.edit { prefs -> prefs[KEY_ASR_ONLY_FILL] = enabled }
    }

    suspend fun setTranslationEnabled(enabled: Boolean) {
        cachedPrefs = dataStore.edit { prefs -> prefs[KEY_TRANSLATION_ENABLED] = enabled }
    }

    suspend fun setToolboxEnabled(enabled: Boolean) {
        cachedPrefs = dataStore.edit { prefs -> prefs[KEY_TOOLBOX_ENABLED] = enabled }
    }

    /** 某一项小工具的独立开关写入（翻译那项走 setTranslationEnabled）。 */
    suspend fun setToolboxItemEnabled(id: String, enabled: Boolean) {
        val key = when (id) {
            com.meapet.mobile.screen.dlc.ToolboxCapabilities.OCR_COPY -> KEY_TOOLBOX_OCR_COPY_ENABLED
            com.meapet.mobile.screen.dlc.ToolboxCapabilities.OCR_READ_ALOUD -> KEY_TOOLBOX_OCR_READ_ALOUD_ENABLED
            com.meapet.mobile.screen.dlc.ToolboxCapabilities.CLEAR_TRANSLATION -> KEY_TOOLBOX_CLEAR_TRANSLATION_ENABLED
            com.meapet.mobile.screen.dlc.ToolboxCapabilities.FPS_OVERLAY -> KEY_TOOLBOX_FPS_ENABLED
            else -> return
        }
        cachedPrefs = dataStore.edit { prefs -> prefs[key] = enabled }
    }

    /**
     * DLC 装载轴退役（人裁 2026-12-13 / 2026-12-14，dlc-as-plain-import 步 1、步 2）：
     * 三条改名键的**用户在用值**从旧名搬进新名，搬完摘掉旧名；`dlc_local_screen_enabled`
     * 没有新名（装载轴整条退役），按下面的保真规则处置后摘除。
     *
     * 为什么必须搬而不能只换名：新名查无记录就落默认值，而「用户显式关过」与「从没拨过」在 DataStore 里
     * 是同一个缺席——只换名等于把老用户拨过的档位静默改掉。旧导出包里还带着旧名，
     * 那些走 SettingsWhitelist.RETIRED_KEYS 静默跳过，不在这条路上。
     *
     * 装载键的保真规则（步 2）：旧语义是「生效 = 装载 ∧ 子开关」。逐档对照才不劣化现行为——
     * 旧名显式 false ⇒ 两个子开关落 false（它被用户关掉时这一路本来就不生效，新语义下只有子开关能表达这个"关"）；
     * 旧名显式 true 或缺席 ⇒ 子开关照留（生效判定本来就由它们自己表达）。
     *
     * 幂等：旧名缺席即跳过（不写默认值，保持「缺席 = 默认」这条既有语义）；
     * 旧名在、新名也已有值时只摘旧名，不覆盖新名。
     * 由 `LegacyDlcSwitchRename` 调用，随该 step 一起移除。
     */
    suspend fun migrateDlcKeyNames() {
        cachedPrefs = dataStore.edit { prefs ->
            for ((oldKey, newKey) in listOf(
                RETIRED_DLC_KEY_ASR to KEY_ASR_MAIN_ENABLED,
                RETIRED_DLC_KEY_EMBEDDING to KEY_EMBEDDING_ENABLED,
                RETIRED_DLC_KEY_TRANSLATION to KEY_TRANSLATION_ENABLED,
            )) {
                val carried = prefs[oldKey] ?: continue
                if (prefs[newKey] == null) prefs[newKey] = carried
                prefs.remove(oldKey)
            }
            val carriedPack = prefs[RETIRED_DLC_KEY_LOCAL_SCREEN] ?: return@edit
            if (!carriedPack) {
                prefs[KEY_SCREEN_OCR_ENABLED] = false
                prefs[KEY_SCREEN_LOCAL_VISION_ENABLED] = false
            }
            prefs.remove(RETIRED_DLC_KEY_LOCAL_SCREEN)
        }
    }

    suspend fun setTranslationTargetLang(lang: String) {
        if (lang !in SettingsKeys.TRANSLATION_TARGET_LANGUAGES) return
        cachedPrefs = dataStore.edit { prefs -> prefs[KEY_TRANSLATION_TARGET_LANG] = lang }
    }

    /** 云端识图成功一次：清零累计失败。 */
    suspend fun resetScreenVisionFailCount() {
        if (getScreenVisionFailCount() == SettingsKeys.Defaults.SCREEN_VISION_FAIL_COUNT) return
        cachedPrefs = dataStore.edit { prefs -> prefs.remove(KEY_SCREEN_VISION_FAIL_COUNT) }
    }

    /** 记录导出告知已确认（只写 true，幂等）。 */
    suspend fun setBackupNoticeAcked() {
        cachedPrefs = dataStore.edit { prefs -> prefs[KEY_BACKUP_NOTICE_ACKED] = true }
    }

    /** 开/关内置文件选择器（built-in-file-picker）。用户主动切换，两边都写。 */
    suspend fun setBuiltinFilePickerEnabled(enabled: Boolean) {
        cachedPrefs = dataStore.edit { prefs -> prefs[KEY_BUILTIN_FILE_PICKER_ENABLED] = enabled }
    }

    /** 清除所有设置（恢复出厂）。 */
    suspend fun clearAll() {
        cachedPrefs = dataStore.edit { it.clear() }
        Log.i(TAG, "All settings cleared")
    }

    /**
     * 数据管理用（data-category-clear）：只清凭证类别——主 LLM key、联网搜索 AnySearch key、
     * 各 provider 的派生 key（`provider_key_*`）、各 MCP 服务器的 token（`mcp_token_*`）。
     * provider / MCP 的定义本身（URL、名称）属设置类别，留在这里不动；「当前选择」的五键里只有 key 归凭证。
     * @return 实际删掉的 key 数（含派生 key）。
     */
    suspend fun clearCredentials(): Int {
        var removed = 0
        cachedPrefs = dataStore.edit { prefs ->
            for (name in BackupExportKeys.CREDENTIALS) {
                val key = stringPreferencesKey(name)
                if (key in prefs) {
                    prefs.remove(key)
                    removed++
                }
            }
            for (key in prefs.asMap().keys.filter {
                it.name.startsWith(ProviderStore.KEY_PREFIX) ||
                    it.name.startsWith(SettingsKeys.MCP_TOKEN_PREFIX)
            }) {
                prefs.remove(key)
                removed++
            }
        }
        Log.i(TAG, "Credentials cleared ($removed keys)")
        return removed
    }
}

/**
 * 解析检索关键词原文：接受中英文逗号、顿号与换行分隔，去空白项并按首次出现去重。
 * 顶层纯函数便于单测；[SettingsManager.getClickPoetrySearchKeywords] 用同一口径。
 */
internal fun parseClickPoetryKeywords(raw: String): List<String> =
    raw.split(',', '，', '、', '\n')
        .map { it.trim() }
        .filter { it.isNotEmpty() }
        .distinct()

/**
 * 解析开场白订阅源原文：**只按换行切**（URL 的 query 里合法地可能出现逗号，按逗号切会把一条源
 * 切成两条坏源）。去空白项并按首次出现去重。顶层纯函数便于单测。
 */
internal fun parseRssFeedUrls(raw: String): List<String> =
    raw.split('\n')
        .map { it.trim() }
        .filter { it.isNotEmpty() }
        .distinct()
