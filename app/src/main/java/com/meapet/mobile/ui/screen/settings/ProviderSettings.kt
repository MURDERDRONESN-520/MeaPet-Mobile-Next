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
import androidx.compose.material3.FilterChip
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.meapet.mobile.viewmodel.SettingsUiState
import com.meapet.mobile.viewmodel.SettingsViewModel

// 供应商页已迁至 ProviderPage.kt（multi-provider）；本文件只留联网搜索区。


/**
 * 联网搜索设置区：四档滑条 + 各档专属配置 + 说明。
 *
 * 形状照 llz WebSearchSection：键名与 provider id 一致；key 随主 LLM（留空复用，
 * 不因宿主非 DeepSeek 而把复用判假）；联网工具与记忆模式/总开关相互独立。
 * 2026-12-14：自定义端点从 DeepSeek / AnySearch 两档里独立出来，自成第四档 CUSTOM，
 * 协议、端点、Key 都在这一档里单独填；走纯搜索接口，不需要模型名。
 */
@Composable
internal fun WebSearchSection(
    state: SettingsUiState,
    viewModel: SettingsViewModel,
    local: SettingsLocalState,
    darkTheme: Boolean
) {
    SectionTitle(stringResource(R.string.settings_web_search_title))
    val modes = com.meapet.mobile.config.WebSearchProviderId.entries
    val currentIndex = modes.indexOf(state.webSearchProvider).coerceAtLeast(0)

    // 四档滑条：关联网 / DeepSeek / AnySearch / 自定义，一个控件说清全部。
    Text(
        // labelRes() 是资源 ID，必须先 stringResource 解析成文案再填进格式串——
        // 直接把 Int 塞给 %1$s 会把 R.string.xxx 的数字 ID 显示出来（真机窜出一串 2131…）。
        text = stringResource(
            R.string.settings_web_search_mode_fmt,
            stringResource(state.webSearchProvider.labelRes())
        ),
        style = MaterialTheme.typography.bodyMedium,
    )
    Slider(
        value = currentIndex.toFloat(),
        onValueChange = { value ->
            val index = value.toInt().coerceIn(0, modes.lastIndex)
            viewModel.updateWebSearchProvider(modes[index])
        },
        valueRange = 0f..modes.lastIndex.toFloat(),
        steps = modes.size - 2,
        modifier = Modifier.fillMaxWidth(),
    )
    // 档位说明：每档一段，直接说清能用什么、要什么前提、花不花钱。
    Text(
        text = stringResource(state.webSearchProvider.descRes()),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )

    when (state.webSearchProvider) {
        com.meapet.mobile.config.WebSearchProviderId.ANYSEARCH -> {
            Spacer(Modifier.height(8.dp))
            WebSecretField(
                value = local.webSearchAnySearchKey,
                onValueChange = local::updateAnySearchKey,
                onCommit = { viewModel.saveWebSearchAnySearchKey(local.webSearchAnySearchKey) },
                visible = local.webSearchAnySearchKeyVisible,
                onToggleVisible = {
                    local.webSearchAnySearchKeyVisible = !local.webSearchAnySearchKeyVisible
                },
                label = stringResource(R.string.settings_web_search_anysearch_key),
                hint = stringResource(R.string.settings_web_search_anysearch_key_hint),
            )
        }

        com.meapet.mobile.config.WebSearchProviderId.CUSTOM -> {
            Spacer(Modifier.height(8.dp))
            Text(
                text = stringResource(R.string.settings_web_search_protocol),
                style = MaterialTheme.typography.bodyMedium,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                com.meapet.mobile.config.WebSearchProtocol.entries.forEach { protocol ->
                    FilterChip(
                        selected = state.webSearchCustomProtocol == protocol,
                        onClick = { viewModel.updateWebSearchCustomProtocol(protocol) },
                        label = { Text(stringResource(protocol.labelRes())) },
                    )
                }
            }
            Spacer(Modifier.height(8.dp))
            WebEndpointField(
                value = local.webSearchCustomEndpoint,
                onValueChange = local::updateCustomEndpoint,
                onCommit = { viewModel.saveWebSearchCustomEndpoint(local.webSearchCustomEndpoint) },
            )
            Spacer(Modifier.height(8.dp))
            WebSecretField(
                value = local.webSearchCustomKey,
                onValueChange = local::updateCustomKey,
                onCommit = { viewModel.saveWebSearchCustomKey(local.webSearchCustomKey) },
                visible = local.webSearchCustomKeyVisible,
                onToggleVisible = {
                    local.webSearchCustomKeyVisible = !local.webSearchCustomKeyVisible
                },
                label = stringResource(R.string.settings_web_search_custom_key),
                hint = stringResource(R.string.settings_web_search_custom_key_hint),
            )
        }

        com.meapet.mobile.config.WebSearchProviderId.OFF,
        com.meapet.mobile.config.WebSearchProviderId.DEEPSEEK -> Unit
    }
}

/** 自定义 API 端点输入框：只填基础地址，服务路径由 provider 拼接。 */
@Composable
private fun WebEndpointField(
    value: String,
    onValueChange: (String) -> Unit,
    onCommit: () -> Unit,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(stringResource(R.string.settings_web_search_endpoint)) },
        placeholder = { Text(stringResource(R.string.settings_web_search_endpoint_hint)) },
        modifier = Modifier
            .fillMaxWidth()
            .saveOnFocusChange(onCommit),
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
    )
}

/** 带显隐切换的密钥输入框（AnySearch key 与自定义档 key 共用）。 */
@Composable
private fun WebSecretField(
    value: String,
    onValueChange: (String) -> Unit,
    onCommit: () -> Unit,
    visible: Boolean,
    onToggleVisible: () -> Unit,
    label: String,
    hint: String,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label) },
        placeholder = { Text(hint) },
        modifier = Modifier
            .fillMaxWidth()
            .saveOnFocusChange(onCommit),
        singleLine = true,
        visualTransformation = if (visible) VisualTransformation.None
        else PasswordVisualTransformation(),
        trailingIcon = {
            TextButton(onClick = onToggleVisible) {
                Text(
                    stringResource(
                        if (visible) R.string.settings_web_search_hide
                        else R.string.settings_web_search_show
                    )
                )
            }
        },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password)
    )
}

/** 档位短名与说明走资源，三语言同步。 */
private fun com.meapet.mobile.config.WebSearchProviderId.labelRes(): Int = when (this) {
    com.meapet.mobile.config.WebSearchProviderId.OFF -> R.string.settings_web_search_mode_off
    com.meapet.mobile.config.WebSearchProviderId.DEEPSEEK -> R.string.settings_web_search_provider_deepseek
    com.meapet.mobile.config.WebSearchProviderId.ANYSEARCH -> R.string.settings_web_search_provider_anysearch
    com.meapet.mobile.config.WebSearchProviderId.CUSTOM -> R.string.settings_web_search_provider_custom
}

private fun com.meapet.mobile.config.WebSearchProviderId.descRes(): Int = when (this) {
    com.meapet.mobile.config.WebSearchProviderId.OFF -> R.string.settings_web_search_desc_off
    com.meapet.mobile.config.WebSearchProviderId.DEEPSEEK -> R.string.settings_web_search_desc_deepseek
    com.meapet.mobile.config.WebSearchProviderId.ANYSEARCH -> R.string.settings_web_search_desc_anysearch
    com.meapet.mobile.config.WebSearchProviderId.CUSTOM -> R.string.settings_web_search_desc_custom
}

private fun com.meapet.mobile.config.WebSearchProtocol.labelRes(): Int = when (this) {
    com.meapet.mobile.config.WebSearchProtocol.OPENAI -> R.string.settings_web_search_protocol_openai
    com.meapet.mobile.config.WebSearchProtocol.ANTHROPIC -> R.string.settings_web_search_protocol_anthropic
}

