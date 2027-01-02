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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.unit.dp
import com.meapet.mobile.R
import com.meapet.mobile.viewmodel.SettingsUiState
import com.meapet.mobile.viewmodel.SettingsViewModel

// ═══════════════════════════════════════════════════
//  开发者选项：实验性调节项（关于页连点 5 下版本号解锁）
// ═══════════════════════════════════════════════════

/**
 * 开发者选项页：随机线/检索线两格独立概率。
 *
 * 概率是取诗开关之上的第二道闸：开关关 = 整条链不跑；开关开且概率 < 100 =
 * 每次单击按概率掷骰决定是否真的出网取诗。默认 100，行为与无此格时完全一致。
 * 两线各自掷签、检索优先——共享单一概率曾把随机线实际命中率挤成 0（2026-10-18 修复）。
 */
@Composable
internal fun DeveloperSection(
    state: SettingsUiState,
    viewModel: SettingsViewModel
) {
    SectionTitle(stringResource(R.string.settings_dev_click_probability))

    Text(
        stringResource(R.string.settings_dev_probability_desc),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
    Spacer(Modifier.height(8.dp))

    // 本地编辑文本，失焦时解析落盘（与供应商页输入框同形状）
    var text by remember(state.clickPoetryProbability) {
        mutableStateOf(state.clickPoetryProbability.toString())
    }
    OutlinedTextField(
        value = text,
        onValueChange = { input ->
            // 只放行数字，最多 3 位
            if (input.all { it.isDigit() } && input.length <= 3) text = input
        },
        label = { Text(stringResource(R.string.settings_dev_probability_label)) },
        modifier = Modifier
            .fillMaxWidth()
            .saveOnFocusChange {
                val parsed = text.toIntOrNull()
                if (parsed != null) {
                    val clamped = parsed.coerceIn(0, 100)
                    viewModel.updateClickPoetryProbability(clamped)
                    text = clamped.toString()
                } else {
                    text = state.clickPoetryProbability.toString()
                }
            },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)
    )

    Spacer(Modifier.height(16.dp))

    Text(
        stringResource(R.string.settings_dev_search_probability_desc),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
    Spacer(Modifier.height(8.dp))

    var searchText by remember(state.clickPoetrySearchProbability) {
        mutableStateOf(state.clickPoetrySearchProbability.toString())
    }
    OutlinedTextField(
        value = searchText,
        onValueChange = { input ->
            if (input.all { it.isDigit() } && input.length <= 3) searchText = input
        },
        label = { Text(stringResource(R.string.settings_dev_search_probability_label)) },
        modifier = Modifier
            .fillMaxWidth()
            .saveOnFocusChange {
                val parsed = searchText.toIntOrNull()
                if (parsed != null) {
                    val clamped = parsed.coerceIn(0, 100)
                    viewModel.updateClickPoetrySearchProbability(clamped)
                    searchText = clamped.toString()
                } else {
                    searchText = state.clickPoetrySearchProbability.toString()
                }
            },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)
    )

    Spacer(Modifier.height(16.dp))
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(stringResource(R.string.settings_dev_show_tap_zones), style = MaterialTheme.typography.bodyLarge)
            Text(
                stringResource(R.string.settings_dev_show_tap_zones_desc),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Switch(
            checked = state.showTapZones,
            onCheckedChange = { viewModel.updateShowTapZones(it) }
        )
    }

    // 开发者选项：清当日开场白守卫（adb 在 HyperOS 上写不进 app 私有 DataStore——
    // runas_app 域只读、无 su、Shizuku server 未运行，故补 App 内入口以复跑反证 3 路由格）。
    Spacer(Modifier.height(16.dp))
    Text(
        stringResource(R.string.settings_dev_reset_opening_guard),
        style = MaterialTheme.typography.bodyLarge
    )
    Text(
        stringResource(R.string.settings_dev_reset_opening_guard_desc),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
    Spacer(Modifier.height(8.dp))
    OutlinedButton(
        onClick = { viewModel.resetOpeningLastDate() },
        modifier = Modifier.fillMaxWidth()
    ) { Text(stringResource(R.string.settings_dev_reset_opening_guard)) }

    // Debug 专用：故意抛异常验证崩溃捕获链路（crash-stack-trace-activity §2 反证实验）。
    // 主线程抛，验证 CrashHandler 拦得住 + 拉起只读页 + 不循环崩。release 不显示。
    if (com.meapet.mobile.BuildConfig.DEBUG) {
        Spacer(Modifier.height(16.dp))
        OutlinedButton(
            onClick = { throw RuntimeException("CrashHandler 测试崩溃（开发者选项触发）") },
            modifier = Modifier.fillMaxWidth()
        ) { Text("触发测试崩溃（Debug）") }
    }

}
