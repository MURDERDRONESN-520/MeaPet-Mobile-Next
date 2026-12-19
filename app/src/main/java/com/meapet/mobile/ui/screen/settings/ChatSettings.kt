/*
 * Copyright (c) 2026 llz121517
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

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.meapet.mobile.R
import com.meapet.mobile.settings.SettingsKeys
import com.meapet.mobile.viewmodel.SettingsUiState
import com.meapet.mobile.viewmodel.SettingsViewModel

// ═══════════════════════════════════════════════════
//  对话：System Prompt 与记忆系统
// ═══════════════════════════════════════════════════

/**
 * 日记生成开关（unified-ack-gates：AckGate.DIARY 的 enabled 真值）：
 * 出厂开（旧默认档）。关掉 = 日切补记与「现在写日记」都不发请求（已写的日记不动）。
 * 说明行只给状态提示，介绍归统一知情页那条告知（人裁 2026-11-15：介绍不进开关行）。
 */
@Composable
internal fun DiaryGenerationSection(state: SettingsUiState, viewModel: SettingsViewModel, darkTheme: Boolean) {
    SectionTitle(stringResource(R.string.settings_diary_generation_title))
    SettingsSwitchRow(
        label = stringResource(R.string.settings_diary_generation_enable),
        description = stringResource(
            if (state.diaryGenerationEnabled) R.string.settings_diary_generation_on
            else R.string.settings_diary_generation_off
        ),
        checked = state.diaryGenerationEnabled,
        darkTheme = darkTheme,
        onCheckedChange = { enabled -> viewModel.updateDiaryGenerationEnabled(enabled) },
    )
}

/**
 * System Prompt 编辑区。
 *
 * 「恢复默认」立即生效（本地编辑态 + 落盘），随后由设置页的撤销条给一次反悔机会：
 * 撤销条是页面级能力，不属于这个叶子组件。
 */
@Composable
internal fun SystemPromptSection(
    viewModel: SettingsViewModel,
    local: SettingsLocalState
) {
    SectionTitle("System Prompt")

    Column {
        OutlinedTextField(
            value = local.systemPrompt,
            onValueChange = { local.updateSystemPrompt(it) },
            modifier = Modifier
                .fillMaxWidth()
                .height(120.dp)
                .saveOnFocusChange { viewModel.saveSystemPrompt(local.systemPrompt) },
            maxLines = 6
        )

        Spacer(Modifier.height(8.dp))

        // 恢复默认：先改本地编辑态让文本框立刻变化，再异步落盘并开撤销窗口。
        // 快照由 ViewModel 从传入的旧文本取——用户可能改完还没失焦保存，
        // 用 DataStore 里的值当快照会把眼前内容丢掉。
        // i18n L4-B：复位 = 删键 = 出厂跟随语言；文本框立即换成**当前语言**的变体。
        val isDefault = local.systemPrompt == viewModel.currentFactoryPrompt()
        OutlinedButton(
            onClick = {
                val previous = local.systemPrompt
                local.updateSystemPrompt(viewModel.currentFactoryPrompt())
                viewModel.resetSystemPrompt(previous)
            },
            // 已是默认值就置灰：没有可重置的内容（与背景壁纸的「恢复默认」一致）
            enabled = !isDefault,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(
                text = stringResource(R.string.settings_reset_default),
                color = MaterialTheme.colorScheme.primary
            )
        }
    }
}


/**
 * 五子棋棋风（#7）：与提示词同属"Mea 是什么性格"，故此页可改。
 * 只影响引擎评估权重，不改棋规；三档对应冷静稳健 / 均衡 / 激进。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun GomokuStyleSection(state: SettingsUiState, viewModel: SettingsViewModel) {
    SectionTitle(stringResource(R.string.settings_gomoku_style_title))
    Text(
        text = stringResource(R.string.settings_gomoku_style_desc),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Spacer(Modifier.height(6.dp))
    // 用 FlowRow 自动换行：窄屏 / 大字体下三个 FilterChip 不会挤出屏幕或互相覆盖。
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        com.meapet.mobile.game.GomokuStyle.entries.forEach { style ->
            FilterChipLike(
                label = stringResource(when (style) {
                    com.meapet.mobile.game.GomokuStyle.DEFENSIVE -> R.string.game_style_defensive
                    com.meapet.mobile.game.GomokuStyle.BALANCED -> R.string.game_style_balanced
                    com.meapet.mobile.game.GomokuStyle.AGGRESSIVE -> R.string.game_style_aggressive
                }),
                selected = state.gomokuStyle == style,
                enabled = true,
                onClick = { viewModel.setGomokuStyle(style) },
            )
        }
    }
}

