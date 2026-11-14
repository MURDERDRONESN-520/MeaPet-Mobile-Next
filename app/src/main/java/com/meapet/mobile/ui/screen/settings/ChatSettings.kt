package com.meapet.mobile.ui.screen.settings

import androidx.compose.foundation.layout.Column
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.meapet.mobile.R
import com.meapet.mobile.viewmodel.SettingsUiState
import com.meapet.mobile.viewmodel.SettingsViewModel

// ═══════════════════════════════════════════════════
//  对话：System Prompt 与记忆系统
// ═══════════════════════════════════════════════════

/** System Prompt 编辑区。 */
@Composable
internal fun SystemPromptSection(
    viewModel: SettingsViewModel,
    local: SettingsLocalState,
    state: SettingsUiState
) {
    SectionTitle("System Prompt")

    // 内联二次确认：true=已变「确认恢复？」等待再次点击
    var confirmReset by remember { mutableStateOf(false) }

    Column {
        // 桌宠名（人 2026-11-14 裁配置入口进人设区）：关于页/隐私政策 UI 文案里的专名占位
        var petName by remember(state.petName) { mutableStateOf(state.petName) }
        OutlinedTextField(
            value = petName,
            onValueChange = { petName = it },
            modifier = Modifier
                .fillMaxWidth()
                .saveOnFocusChange {
                    viewModel.savePetName(petName)
                },
            label = { Text(stringResource(R.string.settings_pet_name_label)) },
            supportingText = { Text(stringResource(R.string.settings_pet_name_desc)) },
            singleLine = true
        )

        Spacer(Modifier.height(8.dp))

        OutlinedTextField(
            value = local.systemPrompt,
            onValueChange = { local.systemPrompt = it },
            modifier = Modifier
                .fillMaxWidth()
                .height(120.dp)
                .saveOnFocusChange { viewModel.saveSystemPrompt(local.systemPrompt) },
            maxLines = 6
        )

        Spacer(Modifier.height(8.dp))

        // 恢复默认：首次点击变红字「确认恢复？」，再次点击才执行；失焦/超时自动还原
        // （i18n L4-B：复位 = 删键 = 出厂跟随语言；文本框立即换成**当前语言**的变体）
        OutlinedButton(
            onClick = {
                if (confirmReset) {
                    confirmReset = false
                    // 1. 立即更新本地编辑状态（文本框内容瞬间变化）
                    local.systemPrompt = viewModel.currentFactoryPrompt()
                    // 2. 异步删键 DataStore
                    viewModel.resetSystemPrompt()
                } else {
                    confirmReset = true
                }
            },
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(
                text = if (confirmReset) stringResource(R.string.settings_prompt_reset_confirm)
                       else stringResource(R.string.settings_reset_default),
                color = if (confirmReset) MaterialTheme.colorScheme.error
                        else MaterialTheme.colorScheme.primary
            )
        }
    }

    // 确认状态 3 秒无操作自动还原，避免误留
    LaunchedEffect(confirmReset) {
        if (confirmReset) {
            kotlinx.coroutines.delay(3000)
            confirmReset = false
        }
    }
}


/** 记忆系统：开关 + 摘要轮次滑杆。 */
@Composable
internal fun MemorySection(
    state: SettingsUiState,
    viewModel: SettingsViewModel,
    local: SettingsLocalState,
    darkTheme: Boolean
) {
    SectionTitle(stringResource(R.string.settings_section_memory))

    SettingsSwitchRow(
        label = stringResource(R.string.settings_memory_enable),
        description = stringResource(R.string.settings_memory_enable_desc),
        checked = state.enableMemory,
        darkTheme = darkTheme,
        onCheckedChange = { viewModel.updateEnableMemory(it) }
    )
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
