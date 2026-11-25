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
 */
internal class SettingsLocalState(initial: SettingsUiState) {
    var apiKey by mutableStateOf(initial.apiKey)
    var apiUrl by mutableStateOf(initial.apiUrl)
    var model by mutableStateOf(initial.model)
    var systemPrompt by mutableStateOf(initial.systemPrompt)
    var temperature by mutableStateOf(initial.temperature.toFloat())
    var maxTokens by mutableStateOf(initial.maxTokens.toFloat())
    /** 上下文窗口那一格用字符串存：数字输入框在滑杆上根本没法表达"128000"这种手填值。 */
    var contextWindow by mutableStateOf(initial.contextWindowTokens.toString())
    var summaryInterval by mutableStateOf(initial.summaryInterval.toFloat())
    var apiKeyVisible by mutableStateOf(false)

    /** 联网搜索 key（本地编辑态；失焦写回）。 */
    var webSearchDeepSeekKey by mutableStateOf("")
    var webSearchAnySearchKey by mutableStateOf("")
    var webSearchDeepSeekKeyVisible by mutableStateOf(false)
    var webSearchAnySearchKeyVisible by mutableStateOf(false)

    /** 云端识图模型名（片 6′ 同构两模型支；空＝未配置）。 */
    var visionModel by mutableStateOf(initial.screenVisionModel)

    /** 离开页面时的兜底保存（值有变化才落盘，见 ViewModel）。 */
    fun persist(viewModel: SettingsViewModel) {
        viewModel.saveApiKey(apiKey)
        viewModel.saveApiUrl(apiUrl)
        viewModel.saveModel(model)
        viewModel.saveSystemPrompt(systemPrompt)
        viewModel.updateScreenVisionModel(visionModel)
        viewModel.saveContextWindowTokens(contextWindow)
        viewModel.saveWebSearchDeepSeekKey(webSearchDeepSeekKey)
        viewModel.saveWebSearchAnySearchKey(webSearchAnySearchKey)
    }
}

@Composable
internal fun rememberSettingsLocalState(
    state: SettingsUiState,
    viewModel: SettingsViewModel
): SettingsLocalState = remember {
    SettingsLocalState(state).apply {
        webSearchDeepSeekKey = viewModel.currentWebSearchDeepSeekKey()
        webSearchAnySearchKey = viewModel.currentWebSearchAnySearchKey()
    }
}

// ═══════════════════════════════════════════════════
//  Section 组件
// ═══════════════════════════════════════════════════
