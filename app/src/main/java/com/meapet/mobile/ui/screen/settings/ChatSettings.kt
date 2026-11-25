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
 * 联网搜索开关（llz 83aa64f / 7f96bd2 形状）。
 *
 * 独立一格，默认关；只决定 ChatService 是否挂 web 工具，不碰记忆模式或任何其他服务。
 * provider / key 的具体配置留后续（本批只落开关与服务端搜索底座）。
 */
@Composable
internal fun WebSearchSection(state: SettingsUiState, viewModel: SettingsViewModel, darkTheme: Boolean) {
    SettingsSwitchRow(
        label = stringResource(R.string.settings_web_search_enable),
        description = stringResource(R.string.settings_web_search_enable_desc),
        checked = state.webSearchEnabled,
        darkTheme = darkTheme,
        onCheckedChange = { viewModel.updateWebSearchEnabled(it) }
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
            onValueChange = { local.systemPrompt = it },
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
                local.systemPrompt = viewModel.currentFactoryPrompt()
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
