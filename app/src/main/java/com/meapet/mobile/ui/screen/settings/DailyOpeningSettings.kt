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

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.meapet.mobile.R
import com.meapet.mobile.viewmodel.SettingsUiState
import com.meapet.mobile.viewmodel.SettingsViewModel

/**
 * 每日开场白开关（daily-opening-story，AckGate.DAILY_OPENING 的 enabled 真值）：
 * 出厂开（人裁 2026-12-03）。关掉 = 当天不聚合素材、不发请求、不弹开场白。
 * 说明行只给状态提示，介绍归统一知情页那条告知（人 2026-11-15 裁：介绍不进开关行）；
 * 拨开关不弹窗（人裁 2026-12-02「设置页开关的拨动不应弹窗，统一到统一知情页」）。
 */
@Composable
internal fun DailyOpeningSection(state: SettingsUiState, viewModel: SettingsViewModel, darkTheme: Boolean) {
    SectionTitle(stringResource(R.string.settings_daily_opening_title))
    SettingsSwitchRow(
        label = stringResource(R.string.settings_daily_opening_enable),
        description = stringResource(
            if (state.dailyOpeningEnabled) R.string.settings_daily_opening_on
            else R.string.settings_daily_opening_off
        ),
        checked = state.dailyOpeningEnabled,
        darkTheme = darkTheme,
        onCheckedChange = { enabled -> viewModel.updateDailyOpeningEnabled(enabled) },
    )
}

/**
 * 开场白订阅资讯源（RSS）列表：输入框 + 「添加订阅」按钮 + 逐行删除。
 *
 * 增删都经 ViewModel 整串覆写存储（换行分隔单 String，URL 的 query 可含逗号，
 * 故 UI 侧按行增删、不碰分隔符）。校验（http(s):// 前缀、重复）也在 ViewModel，
 * 拒绝原因回写 state.dailyOpeningRssErrorRes，这里画在按钮下方。
 */
@Composable
internal fun RssFeedsSection(state: SettingsUiState, viewModel: SettingsViewModel) {
    SectionTitle(stringResource(R.string.settings_daily_opening_rss_title))
    Text(
        text = stringResource(R.string.settings_daily_opening_rss_hint),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Spacer(Modifier.height(8.dp))

    val feeds = viewModel.currentRssFeedUrls()
    if (feeds.isEmpty()) {
        Text(
            text = stringResource(R.string.settings_daily_opening_rss_empty),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
                .copy(alpha = ALPHA_FAINT_TEXT),
        )
    } else {
        feeds.forEach { url ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = url,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier
                        .weight(1f)
                        .padding(vertical = 6.dp),
                )
                IconButton(onClick = { viewModel.removeRssFeedUrl(url) }) {
                    Icon(
                        imageVector = Icons.Filled.Delete,
                        contentDescription = stringResource(R.string.common_delete),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                            .copy(alpha = ALPHA_MUTED_TEXT),
                    )
                }
            }
        }
    }

    Spacer(Modifier.height(8.dp))

    // 本地编辑态：添加成功才清空输入框；被校验拒掉时留着内容让用户改
    var draft by remember { mutableStateOf("") }
    Column {
        OutlinedTextField(
            value = draft,
            onValueChange = { draft = it },
            label = { Text(stringResource(R.string.settings_daily_opening_rss_add)) },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
        )
        Spacer(Modifier.height(8.dp))
        OutlinedButton(
            onClick = {
                if (viewModel.addRssFeedUrl(draft)) draft = ""
            },
            enabled = draft.isNotBlank(),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(
                text = stringResource(R.string.settings_daily_opening_rss_add),
                color = MaterialTheme.colorScheme.primary,
            )
        }
        // 校验拒绝原因（ViewModel 一次性文案，离开本页时清掉，同更新检查回执）
        if (state.dailyOpeningRssErrorRes != 0) {
            Spacer(Modifier.height(6.dp))
            Text(
                text = stringResource(state.dailyOpeningRssErrorRes),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        }
    }
}
