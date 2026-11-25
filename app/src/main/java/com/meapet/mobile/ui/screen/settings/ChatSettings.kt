package com.meapet.mobile.ui.screen.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
@Composable
internal fun GomokuStyleSection(state: SettingsUiState, viewModel: SettingsViewModel) {
    SectionTitle(stringResource(R.string.settings_gomoku_style_title))
    Text(
        text = stringResource(R.string.settings_gomoku_style_desc),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Spacer(Modifier.height(6.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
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

/** 记事本（原记忆系统）：三档模式 + 摘要轮次滑杆。 */
@Composable
internal fun MemorySection(
    state: SettingsUiState,
    viewModel: SettingsViewModel,
    local: SettingsLocalState,
    darkTheme: Boolean
) {
    SectionTitle(stringResource(R.string.settings_section_memory))
    Text(
        text = stringResource(R.string.settings_memory_mode_desc),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
    Spacer(Modifier.height(6.dp))
    // 三档单选（llz 四档收敛：AUTO/TOOLS 行为相同删 TOOLS，OFF 与旧布尔开关重复）
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        com.meapet.mobile.config.MemoryMode.entries.forEach { mode ->
            FilterChipLike(
                label = stringResource(
                    when (mode) {
                        com.meapet.mobile.config.MemoryMode.AUTO -> R.string.settings_memory_mode_auto
                        com.meapet.mobile.config.MemoryMode.READONLY -> R.string.settings_memory_mode_readonly
                        com.meapet.mobile.config.MemoryMode.OFF -> R.string.settings_memory_mode_off
                    }
                ),
                selected = state.memoryMode == mode,
                enabled = true,
                onClick = { viewModel.updateMemoryMode(mode) }
            )
        }
    }
    Spacer(Modifier.height(8.dp))
    SettingsSwitchRow(
        label = stringResource(R.string.settings_memory_auto_summary),
        description = stringResource(R.string.settings_memory_auto_summary_desc),
        checked = state.enableAutoSummary,
        darkTheme = darkTheme,
        onCheckedChange = { viewModel.updateEnableAutoSummary(it) }
    )

    Spacer(Modifier.height(8.dp))

    Text(
        text = stringResource(
            R.string.settings_memory_interval_fmt, local.summaryInterval.toInt()
        ),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(
            alpha = if (state.enableAutoSummary) 1f else 0.5f
        )
    )
    Slider(
        value = local.summaryInterval,
        onValueChange = { local.summaryInterval = it },
        onValueChangeFinished = {
            viewModel.updateSummaryInterval(local.summaryInterval.toInt())
        },
        valueRange = SUMMARY_INTERVAL_RANGE,
        steps = SUMMARY_INTERVAL_STEPS,
        enabled = state.enableAutoSummary,
        modifier = Modifier.fillMaxWidth(),
        colors = SliderDefaults.colors(
            inactiveTrackColor = sliderTrackColor(darkTheme)
        )
    )
}
