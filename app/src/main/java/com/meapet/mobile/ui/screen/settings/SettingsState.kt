/*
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

    /** 联网搜索 AnySearch key（本地编辑态；失焦写回）。DeepSeek 改用复用开关、走 UiState。 */
    var webSearchAnySearchKey by mutableStateOf("")
        private set
    var webSearchAnySearchKeyVisible by mutableStateOf(false)

    /** 自定义档 Key（本地编辑态；失焦写回）。端点/模型/协议走 UiState。 */
    var webSearchCustomKey by mutableStateOf("")
        private set
    var webSearchCustomKeyVisible by mutableStateOf(false)

    /** 自定义档端点（本地编辑态；失焦写回）。 */
    var webSearchCustomEndpoint by mutableStateOf(initial.webSearchCustomEndpoint)
        private set

    /** 云端识图模型名（片 6′ 同构两模型支；空＝未配置）。 */
    var visionModel by mutableStateOf(initial.screenVisionModel)
        private set

    /** 用户改过的字段名（只有这些才在 persist 写回、且不被外部变更覆盖）。 */
    private val dirty = mutableSetOf<String>()

    fun markDirty(field: String) { dirty += field }

    /** 进入页面时的初值注入（不置脏：这是从存储读来的，不是用户输入）。 */
    fun initWebSearchKeys(
        anySearchKey: String,
        customKey: String = webSearchCustomKey,
        customEndpoint: String = webSearchCustomEndpoint,
    ) {
        webSearchAnySearchKey = anySearchKey
        webSearchCustomKey = customKey
        webSearchCustomEndpoint = customEndpoint
    }

    object Field {
        const val API_KEY = "api_key"
        const val API_URL = "api_url"
        const val MODEL = "model"
        const val SYSTEM_PROMPT = "system_prompt"
        const val CONTEXT_WINDOW = "context_window"
        const val VISION_MODEL = "vision_model"
        const val ANYSEARCH_KEY = "web_search_anysearch_key"
        const val CUSTOM_KEY = "web_search_custom_key"
        const val CUSTOM_ENDPOINT = "web_search_custom_endpoint"
    }

    // 用户输入统一入口：置脏并改本地值
    fun updateApiKey(value: String) { markDirty(Field.API_KEY); apiKey = value }
    fun updateApiUrl(value: String) { markDirty(Field.API_URL); apiUrl = value }
    fun updateModel(value: String) { markDirty(Field.MODEL); model = value }
    fun updateSystemPrompt(value: String) { markDirty(Field.SYSTEM_PROMPT); systemPrompt = value }
    fun updateContextWindow(value: String) { markDirty(Field.CONTEXT_WINDOW); contextWindow = value }
    fun updateVisionModel(value: String) { markDirty(Field.VISION_MODEL); visionModel = value }
    fun updateAnySearchKey(value: String) { markDirty(Field.ANYSEARCH_KEY); webSearchAnySearchKey = value }
    fun updateCustomKey(value: String) { markDirty(Field.CUSTOM_KEY); webSearchCustomKey = value }
    fun updateCustomEndpoint(value: String) {
        markDirty(Field.CUSTOM_ENDPOINT); webSearchCustomEndpoint = value
    }

    /** 把最新 state 同步进未编辑字段（外部写入如导入时反映到界面）。 */
    fun syncFrom(state: SettingsUiState, anySearchKey: String, customKey: String = webSearchCustomKey) {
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
        if (Field.CUSTOM_KEY !in dirty && webSearchCustomKey != customKey) {
            webSearchCustomKey = customKey
        }
        if (Field.CUSTOM_ENDPOINT !in dirty &&
            webSearchCustomEndpoint != state.webSearchCustomEndpoint
        ) {
            webSearchCustomEndpoint = state.webSearchCustomEndpoint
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
        if (Field.ANYSEARCH_KEY in dirty) viewModel.saveWebSearchAnySearchKey(webSearchAnySearchKey)
        if (Field.CUSTOM_KEY in dirty) viewModel.saveWebSearchCustomKey(webSearchCustomKey)
        if (Field.CUSTOM_ENDPOINT in dirty) {
            viewModel.saveWebSearchCustomEndpoint(webSearchCustomEndpoint)
        }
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
            customKey = viewModel.currentWebSearchCustomKey(),
            customEndpoint = state.webSearchCustomEndpoint,
        )
    }
}

// ═══════════════════════════════════════════════════
//  Section 组件
// ═══════════════════════════════════════════════════
