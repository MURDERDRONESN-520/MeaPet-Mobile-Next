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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.unit.dp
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
    SectionTitle("点击概率")

    Text(
        "开关开启后，每次单击仍按此概率（0–100）决定是否实际取诗；0 = 从不，100 = 每次。",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
    Spacer(Modifier.height(8.dp))

    // 本地编辑文本，失焦时解析落盘（与提供商页输入框同形状）
    var text by remember(state.clickPoetryProbability) {
        mutableStateOf(state.clickPoetryProbability.toString())
    }
    OutlinedTextField(
        value = text,
        onValueChange = { input ->
            // 只放行数字，最多 3 位
            if (input.all { it.isDigit() } && input.length <= 3) text = input
        },
        label = { Text("概率（%）") },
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
        "检索线概率（关键词检索生效时参与掷签）：两线各自掷签、检索优先；" +
            "0 = 从不，100 = 每次。默认 100，与随机线概率互不影响。",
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
        label = { Text("检索线概率（%）") },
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
            Text("显示触摸 T 字", style = MaterialTheme.typography.bodyLarge)
            Text(
                "把主界面的命中框与分区线画出来：红框 = 点得到才算点到的区域，" +
                    "绿线 = 上半身的分界与左右下半的分界，交点恒为矩形中心（随形象一起走，不可单独摆）。" +
                    "画的就是判定用的那一份几何，所以框和角色对不上就是真对不上。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Switch(
            checked = state.showTapZones,
            onCheckedChange = { viewModel.updateShowTapZones(it) }
        )
    }

    Spacer(Modifier.height(16.dp))
    SectionTitle("新手引导")
    var openCountReset by remember { mutableStateOf(false) }
    Text(
        "引导按「第几次打开」分流：第 1 次自动从头播，第 2 次起先全屏问要不要继续。" +
            "清成 0 之后下一次打开就按第一次走，不用重装。" +
            "只清次数、不动进度段——已经走完过整段的人光清次数不会重播；" +
            "本次会话也不受影响（次数在进程启动时就定了），要重启才见效。",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
    Spacer(Modifier.height(8.dp))
    OutlinedButton(onClick = { viewModel.resetOnboardingOpenCount(); openCountReset = true }) {
        Text("重置打开次数为 0")
    }
    if (openCountReset) {
        Spacer(Modifier.height(4.dp))
        Text(
            "已置 0（当前进度段没动）。重启应用后按第一次打开走。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.primary
        )
    }
}
