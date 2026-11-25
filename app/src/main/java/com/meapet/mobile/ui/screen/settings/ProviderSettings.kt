package com.meapet.mobile.ui.screen.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.res.stringResource
import com.meapet.mobile.R
import com.meapet.mobile.ui.onboarding.OnboardingTour
import com.meapet.mobile.ui.onboarding.TourStep
import com.meapet.mobile.ui.onboarding.tourHole
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.meapet.mobile.viewmodel.SettingsUiState
import com.meapet.mobile.viewmodel.SettingsViewModel

// ═══════════════════════════════════════════════════
//  提供商：API 接入与模型参数
// ═══════════════════════════════════════════════════

/** API 配置：端点说明 + API Key / 地址输入。 */
@Composable
internal fun ApiConfigSection(
    state: SettingsUiState,
    viewModel: SettingsViewModel,
    local: SettingsLocalState
) {
    SectionTitle(stringResource(R.string.settings_section_api))

    Text(
        stringResource(R.string.settings_api_requires_openai),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = ALPHA_MUTED_TEXT),
        modifier = Modifier.padding(bottom = 8.dp)
    )

    OutlinedTextField(
        value = local.apiKey,
        onValueChange = { local.updateApiKey(it) },
        label = { Text("API Key") },
        placeholder = { Text("sk-...") },
        modifier = Modifier
            .fillMaxWidth()
            .tourHole(TourStep.PROVIDER_KEY)
            .saveOnFocusChange { viewModel.saveApiKey(local.apiKey) },
        singleLine = true,
        visualTransformation = if (local.apiKeyVisible)
            VisualTransformation.None
        else
            PasswordVisualTransformation(),
        trailingIcon = {
            TextButton(
                onClick = { local.apiKeyVisible = !local.apiKeyVisible },
                modifier = Modifier.width(56.dp)
            ) {
                Text(
                    text = if (local.apiKeyVisible) stringResource(R.string.settings_api_hide)
                           else stringResource(R.string.settings_api_show),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary
                )
            }
        },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri)
    )

    Spacer(Modifier.height(8.dp))

    OutlinedTextField(
        value = local.apiUrl,
        onValueChange = { local.updateApiUrl(it) },
        label = { Text(stringResource(R.string.settings_api_url_label)) },
        modifier = Modifier
            .fillMaxWidth()
            .tourHole(TourStep.PROVIDER_URL)
            .saveOnFocusChange { viewModel.saveApiUrl(local.apiUrl) },
        singleLine = true,
        placeholder = { Text("https://api.deepseek.com/v1") }
    )
}

/** 模型参数：模型名 + 拉取列表 + Temperature / MaxToken 滑杆。 */
@Composable
internal fun ModelParamsSection(
    state: SettingsUiState,
    viewModel: SettingsViewModel,
    local: SettingsLocalState,
    darkTheme: Boolean
) {
    SectionTitle(stringResource(R.string.settings_section_model_params))

    OutlinedTextField(
        value = local.model,
        onValueChange = { local.updateModel(it) },
        label = { Text(stringResource(R.string.settings_model_label)) },
        modifier = Modifier
            .fillMaxWidth()
            .tourHole(TourStep.PROVIDER_MODEL)
            .saveOnFocusChange { viewModel.saveModel(local.model) },
        singleLine = true,
        placeholder = { Text("deepseek-flash") }
    )

    Spacer(Modifier.height(8.dp))

    OutlinedButton(
        onClick = {
            // 先落盘当前编辑中的 Key/URL，再拉列表
            viewModel.saveApiKey(local.apiKey)
            viewModel.saveApiUrl(local.apiUrl)
            viewModel.fetchModels(local.apiKey, local.apiUrl)
        },
        enabled = !state.isLoadingModels,
        modifier = Modifier.fillMaxWidth()
    ) {
        if (state.isLoadingModels) {
            CircularProgressIndicator(
                modifier = Modifier.size(16.dp),
                strokeWidth = 2.dp
            )
            Spacer(Modifier.width(8.dp))
            Text(stringResource(R.string.settings_models_fetching))
        } else {
            Text(stringResource(R.string.settings_models_fetch))
        }
    }

    state.modelsError?.let { err ->
        Spacer(Modifier.height(6.dp))
        Text(
            text = err,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.error,
            modifier = Modifier
                .fillMaxWidth()
                .clickable { viewModel.dismissModelsError() }
        )
    }

    if (state.availableModels.isNotEmpty()) {
        Spacer(Modifier.height(8.dp))
        Text(
            text = stringResource(R.string.settings_models_count_fmt, state.availableModels.size),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = ALPHA_FAINT_TEXT)
        )
        Spacer(Modifier.height(4.dp))
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 240.dp),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = ALPHA_CARD_BG_MID)
            ),
            shape = RoundedCornerShape(12.dp)
        ) {
            LazyColumn(modifier = Modifier.fillMaxWidth()) {
                items(state.availableModels, key = { it }) { modelId ->
                    val selected = modelId == local.model
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                local.updateModel(modelId)
                                viewModel.selectModel(modelId)
                            }
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = modelId,
                            style = MaterialTheme.typography.bodyMedium,
                            color = if (selected)
                                MaterialTheme.colorScheme.primary
                            else
                                MaterialTheme.colorScheme.onSurface,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                            modifier = Modifier.weight(1f)
                        )
                        if (selected) {
                            Icon(
                                imageVector = Icons.Filled.Check,
                                contentDescription = stringResource(R.string.settings_model_selected_cd),
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                    HorizontalDivider(
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = ALPHA_DIVIDER)
                    )
                }
            }
        }
    }

    Spacer(Modifier.height(8.dp))

    ParamLabelWithHelp(
        label = stringResource(R.string.settings_param_temperature_fmt, local.temperature),
        helpTitle = stringResource(R.string.settings_param_temperature_help_title),
        helpText = stringResource(R.string.settings_param_temperature_help)
    )
    Slider(
        value = local.temperature,
        onValueChange = { local.temperature = it },
        onValueChangeFinished = {
            viewModel.updateTemperature(local.temperature.toDouble())
        },
        valueRange = TEMPERATURE_RANGE,
        steps = TEMPERATURE_STEPS,
        modifier = Modifier.fillMaxWidth(),
        colors = SliderDefaults.colors(inactiveTrackColor = sliderTrackColor(darkTheme))
    )

    Spacer(Modifier.height(8.dp))

    Text(
        text = stringResource(R.string.settings_param_max_tokens_fmt, local.maxTokens.toInt()),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
    Slider(
        value = local.maxTokens,
        onValueChange = { local.maxTokens = it },
        onValueChangeFinished = {
            viewModel.updateMaxTokens(local.maxTokens.toInt())
        },
        valueRange = MAX_TOKENS_RANGE,
        steps = MAX_TOKENS_STEPS,
        modifier = Modifier.fillMaxWidth(),
        colors = SliderDefaults.colors(inactiveTrackColor = sliderTrackColor(darkTheme))
    )

    Spacer(Modifier.height(8.dp))

    // 上下文窗口：预算由它算（ContextBudget），不是"留多少历史"。
    // 这格必须明说"调小不删历史"——在这个数过去真的会删东西，用户的直觉是对的，
    // 规格改了就要把话说改，不然人不敢碰这一格。
    OutlinedTextField(
        value = local.contextWindow,
        onValueChange = { local.updateContextWindow(it.filter { c -> c.isDigit() }) },
        label = { Text(stringResource(R.string.settings_context_window_label)) },
        supportingText = {
            Text(
                text = state.contextWindowError
                    ?: stringResource(
                        R.string.settings_context_window_help_fmt,
                        state.contextWindowTokens,
                        local.maxTokens.toInt(),
                    ),
                color = if (state.contextWindowError != null) MaterialTheme.colorScheme.error
                        else MaterialTheme.colorScheme.onSurfaceVariant
            )
        },
        isError = state.contextWindowError != null,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        singleLine = true,
        modifier = Modifier
            .fillMaxWidth()
            .saveOnFocusChange { viewModel.saveContextWindowTokens(local.contextWindow) },
    )
    // 重新检测：后台从端点 /models 探测上下文窗口并刷新缓存（手填值优先，不覆盖）
    TextButton(
        onClick = { viewModel.redetectContextWindow() },
        modifier = Modifier.saveOnFocusChange { }
    ) {
        Text(stringResource(R.string.settings_context_redetect))
    }
}

// ═══════════════════════════════════════════════════
//  联网搜索（llz 83aa64f / 7f96bd2 形状；设置 UI 对齐键）
// ═══════════════════════════════════════════════════

/**
 * 联网搜索设置区：开关 + provider 三选 + 两个可选 key + 说明。
 *
 * 形状照 llz WebSearchSection：键名与 provider id 一致；key 随主 LLM（留空复用，
 * 不因宿主非 DeepSeek 而把复用判假）；联网工具与记忆模式/总开关相互独立。
 */
@Composable
internal fun WebSearchSection(
    state: SettingsUiState,
    viewModel: SettingsViewModel,
    local: SettingsLocalState,
    darkTheme: Boolean
) {
    SectionTitle(stringResource(R.string.settings_web_search_title))
    SettingsSwitchRow(
        label = stringResource(R.string.settings_web_search_enable),
        description = stringResource(R.string.settings_web_search_enable_desc),
        checked = state.webSearchEnabled,
        darkTheme = darkTheme,
        onCheckedChange = viewModel::updateWebSearchEnabled
    )

    SettingsExpandableContent(visible = state.webSearchEnabled) {
        Column {
            ParamLabelWithHelp(
                label = stringResource(R.string.settings_web_search_provider),
                helpTitle = stringResource(R.string.settings_web_search_provider_help_title),
                helpText = stringResource(R.string.settings_web_search_provider_help)
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                com.meapet.mobile.config.WebSearchProviderId.entries.forEach { provider ->
                    FilterChipLike(
                        label = when (provider) {
                            com.meapet.mobile.config.WebSearchProviderId.AUTO ->
                                stringResource(R.string.settings_web_search_provider_auto)
                            com.meapet.mobile.config.WebSearchProviderId.DEEPSEEK ->
                                stringResource(R.string.settings_web_search_provider_deepseek)
                            com.meapet.mobile.config.WebSearchProviderId.ANYSEARCH ->
                                stringResource(R.string.settings_web_search_provider_anysearch)
                        },
                        selected = state.webSearchProvider == provider,
                        enabled = true,
                        onClick = { viewModel.updateWebSearchProvider(provider) }
                    )
                }
            }

            if (state.webSearchProvider != com.meapet.mobile.config.WebSearchProviderId.ANYSEARCH) {
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = local.webSearchDeepSeekKey,
                    onValueChange = { local.updateDeepSeekKey(it) },
                    label = { Text(stringResource(R.string.settings_web_search_deepseek_key)) },
                    placeholder = { Text(stringResource(R.string.settings_web_search_deepseek_key_hint)) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .saveOnFocusChange { viewModel.saveWebSearchDeepSeekKey(local.webSearchDeepSeekKey) },
                    singleLine = true,
                    visualTransformation = if (local.webSearchDeepSeekKeyVisible)
                        VisualTransformation.None else PasswordVisualTransformation(),
                    trailingIcon = {
                        TextButton(onClick = {
                            local.webSearchDeepSeekKeyVisible = !local.webSearchDeepSeekKeyVisible
                        }) {
                            Text(
                                if (local.webSearchDeepSeekKeyVisible)
                                    stringResource(R.string.settings_web_search_hide)
                                else stringResource(R.string.settings_web_search_show)
                            )
                        }
                    },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password)
                )
            }

            if (state.webSearchProvider != com.meapet.mobile.config.WebSearchProviderId.DEEPSEEK) {
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = local.webSearchAnySearchKey,
                    onValueChange = { local.updateAnySearchKey(it) },
                    label = { Text(stringResource(R.string.settings_web_search_anysearch_key)) },
                    placeholder = { Text(stringResource(R.string.settings_web_search_anysearch_key_hint)) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .saveOnFocusChange { viewModel.saveWebSearchAnySearchKey(local.webSearchAnySearchKey) },
                    singleLine = true,
                    visualTransformation = if (local.webSearchAnySearchKeyVisible)
                        VisualTransformation.None else PasswordVisualTransformation(),
                    trailingIcon = {
                        TextButton(onClick = {
                            local.webSearchAnySearchKeyVisible = !local.webSearchAnySearchKeyVisible
                        }) {
                            Text(
                                if (local.webSearchAnySearchKeyVisible)
                                    stringResource(R.string.settings_web_search_hide)
                                else stringResource(R.string.settings_web_search_show)
                            )
                        }
                    },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password)
                )
            }
        }
    }

    Spacer(Modifier.height(8.dp))
    Text(
        text = stringResource(R.string.settings_web_search_footnote),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
}

