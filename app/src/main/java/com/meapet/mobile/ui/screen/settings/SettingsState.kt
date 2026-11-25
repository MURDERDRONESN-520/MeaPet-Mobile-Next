package com.meapet.mobile.ui.screen.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.viewmodel.compose.viewModel
import com.meapet.mobile.viewmodel.SettingsUiState
import com.meapet.mobile.viewmodel.SettingsViewModel

// ═══════════════════════════════════════════════════
//  设置页本地编辑状态
// ═══════════════════════════════════════════════════

/**
 * 本地编辑状态 holder。
 *
 * 进入页面时从 [SettingsUiState] 取一次初值，之后独立于 state（失焦才写回），
 * 避免 DataStore 流更新把用户正在编辑的内容覆盖掉。
 *
 * ## 外部变更与「脏字段」（llz 2faf81d 同类修复）
 * 备份导入会在页面背后把设置整批替换；本地副本还是旧值，离开页面时 `onDispose` 兜底
 * 保存会把旧值写回去，等于导入没生效（API Key 尤其明显）。
 * 因此每个可编辑字段记录「用户改过没」的脏标记：
 * - dirty：保持用户输入，不被外部变更覆盖；
 * - clean：跟随最新 state 同步，外部写入（导入）能反映到界面；
 * persist 只写回 dirty 字段，不拿未编辑的旧副本盖掉刚导入的新值。
 */
internal class SettingsLocalState(initial: SettingsUiState) {
    var apiKey by mutableStateOf(initial.apiKey)
        private set
    var apiUrl by mutableStateOf(initial.apiUrl)
        private set
    var model by mutableStateOf(initial.model)
        private set
    var systemPrompt by mutableStateOf(initial.systemPrompt)
        private set
    var temperature by mutableStateOf(initial.temperature.toFloat())
    var maxTokens by mutableStateOf(initial.maxTokens.toFloat())
    /** 上下文窗口那一格用字符串存：数字输入框在滑杆上根本没法表达"128000"这种手填值。 */
    var contextWindow by mutableStateOf(initial.contextWindowTokens.toString())
        private set
    var summaryInterval by mutableStateOf(initial.summaryInterval.toFloat())
    var apiKeyVisible by mutableStateOf(false)

    /** 联网搜索 key（本地编辑态；失焦写回）。 */
    var webSearchDeepSeekKey by mutableStateOf("")
        private set
    var webSearchAnySearchKey by mutableStateOf("")
        private set
    var webSearchDeepSeekKeyVisible by mutableStateOf(false)
    var webSearchAnySearchKeyVisible by mutableStateOf(false)

    /** 云端识图模型名（片 6′ 同构两模型支；空＝未配置）。 */
    var visionModel by mutableStateOf(initial.screenVisionModel)
        private set

    /** 用户改过的字段名（只有这些才在 persist 写回、且不被外部变更覆盖）。 */
    private val dirty = mutableSetOf<String>()

    fun markDirty(field: String) { dirty += field }

    /** 进入页面时的初值注入（不置脏：这是从存储读来的，不是用户输入）。 */
    fun initWebSearchKeys(anySearchKey: String, deepSeekKey: String) {
        webSearchAnySearchKey = anySearchKey
        webSearchDeepSeekKey = deepSeekKey
    }

    object Field {
        const val API_KEY = "api_key"
        const val API_URL = "api_url"
        const val MODEL = "model"
        const val SYSTEM_PROMPT = "system_prompt"
        const val CONTEXT_WINDOW = "context_window"
        const val VISION_MODEL = "vision_model"
        const val ANYSEARCH_KEY = "web_search_anysearch_key"
        const val DEEPSEEK_KEY = "web_search_deepseek_key"
    }

    // 用户输入统一入口：置脏并改本地值
    fun updateApiKey(value: String) { markDirty(Field.API_KEY); apiKey = value }
    fun updateApiUrl(value: String) { markDirty(Field.API_URL); apiUrl = value }
    fun updateModel(value: String) { markDirty(Field.MODEL); model = value }
    fun updateSystemPrompt(value: String) { markDirty(Field.SYSTEM_PROMPT); systemPrompt = value }
    fun updateContextWindow(value: String) { markDirty(Field.CONTEXT_WINDOW); contextWindow = value }
    fun updateVisionModel(value: String) { markDirty(Field.VISION_MODEL); visionModel = value }
    fun updateAnySearchKey(value: String) { markDirty(Field.ANYSEARCH_KEY); webSearchAnySearchKey = value }
    fun updateDeepSeekKey(value: String) { markDirty(Field.DEEPSEEK_KEY); webSearchDeepSeekKey = value }

    /** 把最新 state 同步进未编辑字段（外部写入如导入时反映到界面）。 */
    fun syncFrom(state: SettingsUiState, anySearchKey: String, deepSeekKey: String) {
        if (Field.API_KEY !in dirty && apiKey != state.apiKey) apiKey = state.apiKey
        if (Field.API_URL !in dirty && apiUrl != state.apiUrl) apiUrl = state.apiUrl
        if (Field.MODEL !in dirty && model != state.model) model = state.model
        if (Field.SYSTEM_PROMPT !in dirty && systemPrompt != state.systemPrompt) {
            systemPrompt = state.systemPrompt
        }
        if (Field.CONTEXT_WINDOW !in dirty) {
            val latest = state.contextWindowTokens.toString()
            if (contextWindow != latest) contextWindow = latest
        }
        if (Field.VISION_MODEL !in dirty && visionModel != state.screenVisionModel) {
            visionModel = state.screenVisionModel
        }
        if (Field.ANYSEARCH_KEY !in dirty && webSearchAnySearchKey != anySearchKey) {
            webSearchAnySearchKey = anySearchKey
        }
        if (Field.DEEPSEEK_KEY !in dirty && webSearchDeepSeekKey != deepSeekKey) {
            webSearchDeepSeekKey = deepSeekKey
        }
    }

    /** 离开页面时的兜底保存：只写回用户改过的字段，不覆盖刚导入的新值。 */
    fun persist(viewModel: SettingsViewModel) {
        if (Field.API_KEY in dirty) viewModel.saveApiKey(apiKey)
        if (Field.API_URL in dirty) viewModel.saveApiUrl(apiUrl)
        if (Field.MODEL in dirty) viewModel.saveModel(model)
        if (Field.SYSTEM_PROMPT in dirty) viewModel.saveSystemPrompt(systemPrompt)
        if (Field.VISION_MODEL in dirty) viewModel.updateScreenVisionModel(visionModel)
        if (Field.CONTEXT_WINDOW in dirty) viewModel.saveContextWindowTokens(contextWindow)
        if (Field.DEEPSEEK_KEY in dirty) viewModel.saveWebSearchDeepSeekKey(webSearchDeepSeekKey)
        if (Field.ANYSEARCH_KEY in dirty) viewModel.saveWebSearchAnySearchKey(webSearchAnySearchKey)
    }
}

@Composable
internal fun rememberSettingsLocalState(
    state: SettingsUiState,
    viewModel: SettingsViewModel
): SettingsLocalState = remember {
    SettingsLocalState(state).apply {
        initWebSearchKeys(
            anySearchKey = viewModel.currentWebSearchAnySearchKey(),
            deepSeekKey = viewModel.currentWebSearchDeepSeekKey()
        )
    }
}

// ═══════════════════════════════════════════════════
//  Section 组件
// ═══════════════════════════════════════════════════
