package com.meapet.mobile.settings

import android.content.Context
import android.util.Log
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.doublePreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking

/**
 * 应用设置管理器。
 *
 * 基于 DataStore 的键值持久化，所有操作通过 Flow 暴露，
 * UI 层可响应式订阅变更。
 *
 * 同步 getter 读取的是构造时在 IO 协程里预热、并持续跟随 DataStore 变更的
 * 内存快照，正常路径不会产生磁盘 IO；仅在进程启动后的极短窗口内快照尚未
 * 就绪时，才退化为一次 runBlocking 读盘兜底。
 *
 * 该模块**不依赖**任何其他模块，可独立测试。
 *
 * @param context Application Context
 */
class SettingsManager(context: Context) {

    private val dataStore = context.appDataStore

    /** 设置项内存快照（跟随 DataStore 变更；null = 尚未完成首次加载）。 */
    @Volatile
    private var cachedPrefs: Preferences? = null

    private val cacheScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    init {
        // 构造即预热：首次加载后持续订阅，保证快照与磁盘一致
        cacheScope.launch {
            dataStore.data.collect { prefs ->
                cachedPrefs = prefs
            }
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
    private val KEY_TEMPERATURE = doublePreferencesKey(SettingsKeys.TEMPERATURE)
    private val KEY_MAX_TOKENS = intPreferencesKey(SettingsKeys.MAX_TOKENS)
    private val KEY_ENABLE_MEMORY = booleanPreferencesKey(SettingsKeys.ENABLE_MEMORY)
    private val KEY_ENABLE_AUTO_SUMMARY = booleanPreferencesKey(SettingsKeys.ENABLE_AUTO_SUMMARY)
    private val KEY_SUMMARY_INTERVAL = intPreferencesKey(SettingsKeys.SUMMARY_INTERVAL)
    private val KEY_EXCHANGE_COUNT = intPreferencesKey(SettingsKeys.EXCHANGE_COUNT)
    private val KEY_SYSTEM_PROMPT = stringPreferencesKey(SettingsKeys.SYSTEM_PROMPT)
    private val KEY_THEME_MODE = stringPreferencesKey(SettingsKeys.THEME_MODE)
    private val KEY_ENABLE_DYNAMIC_COLOR = booleanPreferencesKey(SettingsKeys.ENABLE_DYNAMIC_COLOR)
    private val KEY_COLOR_PRESET = stringPreferencesKey(SettingsKeys.COLOR_PRESET)
    private val KEY_FIRST_LAUNCH = booleanPreferencesKey(SettingsKeys.FIRST_LAUNCH)
    private val KEY_TTS_MAIN_ENABLED = booleanPreferencesKey(SettingsKeys.TTS_MAIN_ENABLED)
    private val KEY_TTS_OVERLAY_ENABLED = booleanPreferencesKey(SettingsKeys.TTS_OVERLAY_ENABLED)
    private val KEY_TTS_LENGTH_SCALE = doublePreferencesKey(SettingsKeys.TTS_LENGTH_SCALE)
    private val KEY_CHAT_BUBBLE_ALPHA = doublePreferencesKey(SettingsKeys.CHAT_BUBBLE_ALPHA)
    private val KEY_ENABLE_AUTO_UPDATE_CHECK = booleanPreferencesKey(SettingsKeys.ENABLE_AUTO_UPDATE_CHECK)
    private val KEY_WALLPAPER_PATH = stringPreferencesKey(SettingsKeys.WALLPAPER_PATH)
    private val KEY_WALLPAPER_BLUR = doublePreferencesKey(SettingsKeys.WALLPAPER_BLUR)
    private val KEY_PRIVACY_VERSION_SHOWN = stringPreferencesKey(SettingsKeys.PRIVACY_VERSION_SHOWN)
    private val KEY_SCREEN_RECOGNITION_ENABLED = booleanPreferencesKey(SettingsKeys.SCREEN_RECOGNITION_ENABLED)
    private val KEY_SCREEN_RECOGNITION_BLACKLIST = stringSetPreferencesKey(SettingsKeys.SCREEN_RECOGNITION_BLACKLIST)
    private val KEY_SCREEN_RECOGNITION_BLACKLIST_LABELS = stringSetPreferencesKey(SettingsKeys.SCREEN_RECOGNITION_BLACKLIST_LABELS)
    private val KEY_SCREEN_RECOGNITION_INTERVAL_SEC = intPreferencesKey(SettingsKeys.SCREEN_RECOGNITION_INTERVAL_SEC)
    private val KEY_SCREEN_RECOGNITION_JITTER_SEC = intPreferencesKey(SettingsKeys.SCREEN_RECOGNITION_JITTER_SEC)
    private val KEY_SCREEN_OCR_ENABLED = booleanPreferencesKey(SettingsKeys.SCREEN_OCR_ENABLED)
    private val KEY_SCREEN_VISION_ENABLED = booleanPreferencesKey(SettingsKeys.SCREEN_VISION_ENABLED)
    private val KEY_SCREEN_VISION_CHAT_MODEL = booleanPreferencesKey(SettingsKeys.SCREEN_VISION_CHAT_MODEL)
    private val KEY_SCREEN_VISION_MODEL = stringPreferencesKey(SettingsKeys.SCREEN_VISION_MODEL)
    private val KEY_SCREEN_VISION_FAIL_COUNT = intPreferencesKey(SettingsKeys.SCREEN_VISION_FAIL_COUNT)
    private val KEY_SCREEN_LOCAL_VISION_ENABLED = booleanPreferencesKey(SettingsKeys.SCREEN_LOCAL_VISION_ENABLED)
    private val KEY_SCREEN_VISION_TWO_MODEL = booleanPreferencesKey(SettingsKeys.SCREEN_VISION_TWO_MODEL)
    private val KEY_SCREEN_AUTO_TRIGGER_ENABLED = booleanPreferencesKey(SettingsKeys.SCREEN_AUTO_TRIGGER_ENABLED)
    private val KEY_ONBOARDING_TOUR_VERSION = intPreferencesKey(SettingsKeys.ONBOARDING_TOUR_VERSION)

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

    /** Temperature 流。 */
    val temperatureFlow: Flow<Double> = dataStore.data.map { prefs ->
        prefs[KEY_TEMPERATURE] ?: SettingsKeys.Defaults.TEMPERATURE
    }

    /** Max tokens 流。 */
    val maxTokensFlow: Flow<Int> = dataStore.data.map { prefs ->
        prefs[KEY_MAX_TOKENS] ?: SettingsKeys.Defaults.MAX_TOKENS
    }

    /** 记忆开关流。 */
    val enableMemoryFlow: Flow<Boolean> = dataStore.data.map { prefs ->
        prefs[KEY_ENABLE_MEMORY] ?: SettingsKeys.Defaults.ENABLE_MEMORY
    }

    /** 自动摘要开关流。 */
    val enableAutoSummaryFlow: Flow<Boolean> = dataStore.data.map { prefs ->
        prefs[KEY_ENABLE_AUTO_SUMMARY] ?: SettingsKeys.Defaults.ENABLE_AUTO_SUMMARY
    }

    /** 摘要轮次流（每隔多少轮对话触发一次短期记忆摘要）。 */
    val summaryIntervalFlow: Flow<Int> = dataStore.data.map { prefs ->
        prefs[KEY_SUMMARY_INTERVAL] ?: SettingsKeys.Defaults.SUMMARY_INTERVAL
    }

    /** System prompt 流。 */
    val systemPromptFlow: Flow<String> = dataStore.data.map { prefs ->
        prefs[KEY_SYSTEM_PROMPT] ?: SettingsKeys.Defaults.SYSTEM_PROMPT
    }

    /** 主题模式流。 */
    val themeModeFlow: Flow<String> = dataStore.data.map { prefs ->
        prefs[KEY_THEME_MODE] ?: SettingsKeys.Defaults.THEME_MODE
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

    /** 主页聊天气泡透明度流（0.2~1.0，1.0 不透明）。 */
    val chatBubbleAlphaFlow: Flow<Double> = dataStore.data.map { prefs ->
        prefs[KEY_CHAT_BUBBLE_ALPHA] ?: SettingsKeys.Defaults.CHAT_BUBBLE_ALPHA
    }

    /** 启动自动检查更新开关流（默认开启）。 */
    val enableAutoUpdateCheckFlow: Flow<Boolean> = dataStore.data.map { prefs ->
        prefs[KEY_ENABLE_AUTO_UPDATE_CHECK] ?: SettingsKeys.Defaults.ENABLE_AUTO_UPDATE_CHECK
    }

    /** 主界面背景壁纸路径流（空串 = 默认纯色）。 */
    val wallpaperPathFlow: Flow<String> = dataStore.data.map { prefs ->
        prefs[KEY_WALLPAPER_PATH] ?: SettingsKeys.Defaults.WALLPAPER_PATH
    }

    /** 主界面背景壁纸模糊强度流（0~1，0 = 不模糊）。 */
    val wallpaperBlurFlow: Flow<Double> = dataStore.data.map { prefs ->
        prefs[KEY_WALLPAPER_BLUR] ?: SettingsKeys.Defaults.WALLPAPER_BLUR
    }

    /** 已看过/已处理的隐私政策版本号流（默认空串 = 未处理）。 */
    val privacyVersionShownFlow: Flow<String> = dataStore.data.map { prefs ->
        prefs[KEY_PRIVACY_VERSION_SHOWN] ?: SettingsKeys.Defaults.PRIVACY_VERSION_SHOWN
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

    // ── 同步 getter（非 Flow 场景使用，如 Client 构造）──
    // 读取内存快照，正常路径无磁盘 IO；快照未就绪时短暂 runBlocking 读一次兜底

    private fun currentPrefs(): Preferences =
        cachedPrefs ?: runBlocking { dataStore.data.first() }.also { cachedPrefs = it }

    fun getApiKey(): String = currentPrefs()[KEY_API_KEY] ?: ""
    fun getApiUrl(): String = currentPrefs()[KEY_API_URL] ?: SettingsKeys.Defaults.API_URL
    fun getModel(): String = currentPrefs()[KEY_MODEL] ?: SettingsKeys.Defaults.MODEL
    fun getTemperature(): Double = currentPrefs()[KEY_TEMPERATURE] ?: SettingsKeys.Defaults.TEMPERATURE
    fun getMaxTokens(): Int = currentPrefs()[KEY_MAX_TOKENS] ?: SettingsKeys.Defaults.MAX_TOKENS
    fun getSystemPrompt(): String = currentPrefs()[KEY_SYSTEM_PROMPT] ?: SettingsKeys.Defaults.SYSTEM_PROMPT
    fun isMemoryEnabled(): Boolean = currentPrefs()[KEY_ENABLE_MEMORY] ?: SettingsKeys.Defaults.ENABLE_MEMORY
    fun isAutoSummaryEnabled(): Boolean = currentPrefs()[KEY_ENABLE_AUTO_SUMMARY] ?: SettingsKeys.Defaults.ENABLE_AUTO_SUMMARY
    fun getSummaryInterval(): Int = currentPrefs()[KEY_SUMMARY_INTERVAL] ?: SettingsKeys.Defaults.SUMMARY_INTERVAL

    /** 主题模式（"system" | "light" | "dark"）。 */
    fun getThemeMode(): String = currentPrefs()[KEY_THEME_MODE] ?: SettingsKeys.Defaults.THEME_MODE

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

    /** 主页聊天气泡透明度（0.2~1.0，1.0 不透明）。 */
    fun getChatBubbleAlpha(): Double = currentPrefs()[KEY_CHAT_BUBBLE_ALPHA] ?: SettingsKeys.Defaults.CHAT_BUBBLE_ALPHA

    /** 是否启用启动自动检查更新（默认开启）。 */
    fun isAutoUpdateCheckEnabled(): Boolean =
        currentPrefs()[KEY_ENABLE_AUTO_UPDATE_CHECK] ?: SettingsKeys.Defaults.ENABLE_AUTO_UPDATE_CHECK

    /** 主界面背景壁纸路径（空串 = 默认纯色）。 */
    fun getWallpaperPath(): String = currentPrefs()[KEY_WALLPAPER_PATH] ?: SettingsKeys.Defaults.WALLPAPER_PATH

    /** 主界面背景壁纸模糊强度（0~1，0 = 不模糊）。 */
    fun getWallpaperBlur(): Double = currentPrefs()[KEY_WALLPAPER_BLUR] ?: SettingsKeys.Defaults.WALLPAPER_BLUR

    /** 已看过/已处理的隐私政策版本号（默认空串 = 未处理）。 */
    fun getPrivacyVersionShown(): String =
        currentPrefs()[KEY_PRIVACY_VERSION_SHOWN] ?: SettingsKeys.Defaults.PRIVACY_VERSION_SHOWN

    /** 是否首次启动（同步读取；默认 true）。 */
    fun isFirstLaunch(): Boolean = currentPrefs()[KEY_FIRST_LAUNCH] ?: true

    /** 识屏总开关（同步读取；默认关——无障碍服务据此决定"读还是不读"）。 */
    fun isScreenRecognitionEnabled(): Boolean =
        currentPrefs()[KEY_SCREEN_RECOGNITION_ENABLED] ?: SettingsKeys.Defaults.SCREEN_RECOGNITION_ENABLED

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

    /** 已走完的引导版本号（0 = 没走过）。 */
    fun getOnboardingTourVersion(): Int =
        currentPrefs()[KEY_ONBOARDING_TOUR_VERSION] ?: SettingsKeys.Defaults.ONBOARDING_TOUR_VERSION

    /** 周期自动触发开关（同步读取；默认关）。 */
    fun isScreenAutoTriggerEnabled(): Boolean =
        currentPrefs()[KEY_SCREEN_AUTO_TRIGGER_ENABLED] ?: SettingsKeys.Defaults.SCREEN_AUTO_TRIGGER_ENABLED

    /** 本地识图子开关（端侧 SmolVLM2 出画面描述；默认关）。 */
    fun isScreenLocalVisionEnabled(): Boolean =
        currentPrefs()[KEY_SCREEN_LOCAL_VISION_ENABLED] ?: SettingsKeys.Defaults.SCREEN_LOCAL_VISION_ENABLED

    // ── 写入方法 ──────────────────────────────────────
    // edit 返回写入后的最新快照，随手更新缓存，保证同步 getter 读己之写

    suspend fun setApiKey(key: String) {
        cachedPrefs = dataStore.edit { prefs -> prefs[KEY_API_KEY] = key }
        Log.d(TAG, "API Key updated")
    }

    suspend fun setApiUrl(url: String) {
        cachedPrefs = dataStore.edit { prefs -> prefs[KEY_API_URL] = url }
        Log.d(TAG, "API URL updated: $url")
    }

    suspend fun setModel(model: String) {
        cachedPrefs = dataStore.edit { prefs -> prefs[KEY_MODEL] = model }
    }

    suspend fun setTemperature(temp: Double) {
        cachedPrefs = dataStore.edit { prefs -> prefs[KEY_TEMPERATURE] = temp }
    }

    suspend fun setMaxTokens(tokens: Int) {
        cachedPrefs = dataStore.edit { prefs -> prefs[KEY_MAX_TOKENS] = tokens }
    }

    suspend fun setEnableMemory(enabled: Boolean) {
        cachedPrefs = dataStore.edit { prefs -> prefs[KEY_ENABLE_MEMORY] = enabled }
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

    suspend fun setThemeMode(mode: String) {
        cachedPrefs = dataStore.edit { prefs -> prefs[KEY_THEME_MODE] = mode }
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

    suspend fun setChatBubbleAlpha(alpha: Double) {
        cachedPrefs = dataStore.edit { prefs -> prefs[KEY_CHAT_BUBBLE_ALPHA] = alpha }
    }

    suspend fun setEnableAutoUpdateCheck(enabled: Boolean) {
        cachedPrefs = dataStore.edit { prefs -> prefs[KEY_ENABLE_AUTO_UPDATE_CHECK] = enabled }
    }

    /** 记录已看过/已处理的隐私政策版本号。 */
    suspend fun setPrivacyVersionShown(version: String) {
        cachedPrefs = dataStore.edit { prefs -> prefs[KEY_PRIVACY_VERSION_SHOWN] = version }
    }

    suspend fun setWallpaperPath(path: String) {
        cachedPrefs = dataStore.edit { prefs -> prefs[KEY_WALLPAPER_PATH] = path }
    }

    suspend fun setWallpaperBlur(blur: Double) {
        cachedPrefs = dataStore.edit { prefs -> prefs[KEY_WALLPAPER_BLUR] = blur }
    }

    suspend fun setScreenRecognitionEnabled(enabled: Boolean) {
        cachedPrefs = dataStore.edit { prefs -> prefs[KEY_SCREEN_RECOGNITION_ENABLED] = enabled }
        Log.i(TAG, "识屏总开关: $enabled")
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

    suspend fun setOnboardingTourVersion(version: Int) {
        cachedPrefs = dataStore.edit { prefs -> prefs[KEY_ONBOARDING_TOUR_VERSION] = version }
    }

    suspend fun setScreenAutoTriggerEnabled(enabled: Boolean) {
        cachedPrefs = dataStore.edit { prefs -> prefs[KEY_SCREEN_AUTO_TRIGGER_ENABLED] = enabled }
    }

    suspend fun setScreenLocalVisionEnabled(enabled: Boolean) {
        cachedPrefs = dataStore.edit { prefs -> prefs[KEY_SCREEN_LOCAL_VISION_ENABLED] = enabled }
    }

    /** 云端识图成功一次：清零累计失败。 */
    suspend fun resetScreenVisionFailCount() {
        if (getScreenVisionFailCount() == SettingsKeys.Defaults.SCREEN_VISION_FAIL_COUNT) return
        cachedPrefs = dataStore.edit { prefs -> prefs.remove(KEY_SCREEN_VISION_FAIL_COUNT) }
    }

    /** 清除所有设置（恢复出厂）。 */
    suspend fun clearAll() {
        cachedPrefs = dataStore.edit { it.clear() }
        Log.i(TAG, "All settings cleared")
    }
}
