/*
 * Copyright 2026 FlexiAtom
 *
 * SPDX-License-Identifier: Apache-2.0
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
*/

package com.meapet.mobile.ui.screen.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.meapet.mobile.R
import com.meapet.mobile.settings.parseClickPoetryKeywords
import com.meapet.mobile.viewmodel.SettingsUiState
import com.meapet.mobile.viewmodel.SettingsViewModel

/**
 * 古诗词小节（甲档：单源 hitokoto）：只有开关。
 *
 * 告知口径（unified-ack-gates，人裁 2026-12-02「设置页开关的拨动不应弹窗，统一到统一知情页」）：
 * 拨开关不弹窗、当场落 enabled；这条出端告知在下次启动的统一知情页出现（文案见 AckGate.POETRY）。
 * 运行时保证：告知没处理过时 [com.meapet.mobile.app.AppContainer.clickPoetryGate] 不发请求——
 * 旧「拨开关当场弹窗并写 acked」作废后，那道运行时判定是唯一保证「先看过告知」的闸。
 *
 * 与检索线分节按人工指令（2026-10-19 22:26「需要单独」）：古诗词、任意关键词各自独立小节。
 */
@Composable
internal fun ClickPoetrySection(
    state: SettingsUiState,
    viewModel: SettingsViewModel,
    darkTheme: Boolean
) {
    SectionTitle(stringResource(R.string.settings_poetry_section))

    SettingsSwitchRow(
        label = stringResource(R.string.settings_poetry_enable),
        checked = state.clickPoetryEnabled,
        darkTheme = darkTheme,
        onCheckedChange = { enabled -> viewModel.updateClickPoetryEnabled(enabled) }
    )
}

/** 任意关键词小节（乙档：Tavily 检索线）：开关 + 关键词表（告知口径同甲档，统一页）。 */
@Composable
internal fun ClickPoetrySearchSection(
    state: SettingsUiState,
    viewModel: SettingsViewModel,
    darkTheme: Boolean
) {
    SectionTitle(stringResource(R.string.settings_poetry_search_section))

    SettingsSwitchRow(
        label = stringResource(R.string.settings_poetry_search_enable),
        checked = state.clickPoetrySearchEnabled,
        darkTheme = darkTheme,
        onCheckedChange = { enabled -> viewModel.updateClickPoetrySearchEnabled(enabled) }
    )

    var keywordsText by remember(state.clickPoetrySearchKeywordsRaw) {
        mutableStateOf(state.clickPoetrySearchKeywordsRaw)
    }
    OutlinedTextField(
        value = keywordsText,
        onValueChange = { keywordsText = it },
        label = { Text(stringResource(R.string.settings_poetry_search_keywords_label)) },
        supportingText = {
            val parsed = parseClickPoetryKeywords(keywordsText)
            Text(
                if (parsed.isEmpty()) stringResource(R.string.settings_poetry_search_keywords_empty)
                else stringResource(
                    R.string.settings_poetry_search_keywords_fmt,
                    parsed.size,
                    parsed.take(4).joinToString(stringResource(R.string.common_list_separator))
                ) + if (parsed.size > 4) "…" else "",
                style = MaterialTheme.typography.bodySmall
            )
        },
        modifier = Modifier
            .fillMaxWidth()
            .saveOnFocusChange {
                viewModel.updateClickPoetrySearchKeywords(keywordsText)
            },
        minLines = 1,
        maxLines = 3
    )
}

/**
 * 零强制告知弹窗（弹窗通用原则，人工裁决 2026-10-19 08:03）：不承载任何决策，
 * 点遮罩、点正文、返回键都能关——关掉不改变已经生效的开关状态。
 */
@Composable
internal fun InfoNoticeDialog(
    title: String,
    text: String,
    onDismiss: () -> Unit
) {
    Dialog(onDismissRequest = onDismiss) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onDismiss),
            shape = MaterialTheme.shapes.large,
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 6.dp
        ) {
            Column(modifier = Modifier.padding(24.dp)) {
                Text(title, style = MaterialTheme.typography.headlineSmall)
                Spacer(Modifier.height(12.dp))
                Text(text, style = MaterialTheme.typography.bodyMedium)
                Spacer(Modifier.height(16.dp))
                Text(
                    stringResource(R.string.settings_dialog_tap_to_close),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}
