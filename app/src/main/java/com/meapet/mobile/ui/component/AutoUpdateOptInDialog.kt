package com.meapet.mobile.ui.component

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.meapet.mobile.R
import com.meapet.mobile.ui.InitPageScaffold

/**
 * 「是否启用检查更新」初始化全屏页（initialization-fullscreen-pages）。
 *
 * 首次启动时展示一次，独占屏幕（不是 Dialog）。由 MainActivity 顶层根据状态切换渲染，
 * 此时主界面不渲染。
 * - 「开启」→ 启动时自动检查更新并提示新版本。
 * - 「不开启」→ 不自动检查；仍可在「关于」页手动检测。
 * 选择结果写入 enable_auto_update_check。
 */
@Composable
fun AutoUpdateOptInDialog(
    onEnable: () -> Unit,
    onDisable: () -> Unit
) {
    InitPageScaffold(
        title = stringResource(R.string.auto_update_opt_in_title),
        body = {
            Text(
                text = stringResource(R.string.auto_update_opt_in_body),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        },
        actions = {
            Row(modifier = Modifier.fillMaxWidth()) {
                Spacer(Modifier.weight(1f))
                TextButton(onClick = onDisable) {
                    Text(stringResource(R.string.auto_update_opt_in_disable))
                }
                Spacer(Modifier.width(8.dp))
                TextButton(onClick = onEnable) {
                    Text(stringResource(R.string.auto_update_opt_in_enable))
                }
            }
        },
    )
}
