/*
 * Copyright (c) 2026 llz121517
 * Copyright (c) 2026 FlexiAtom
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
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.meapet.mobile.R
import com.meapet.mobile.mcp.McpPhase
import com.meapet.mobile.mcp.McpServerCodec
import com.meapet.mobile.mcp.McpServerConfig
import com.meapet.mobile.mcp.McpServerStatus
import com.meapet.mobile.mcp.McpState
import com.meapet.mobile.viewmodel.McpViewModel

/**
 * MCP 设置页：服务器清单 + 增删改 + 启用开关 + 连接状态。
 *
 * 交互口径：
 * - 保存后立即触发一次刷新（不用等重启）；
 * - token 不回显，编辑时留空 = 保持已存值；要换就覆盖，要删用「清除已保存 token」；
 * - 状态行直接给管理器的真实结果（已连接 N 个工具 / 连接失败原因），不吞错。
 */
@Composable
internal fun McpSection(
    state: McpState,
    viewModel: McpViewModel,
) {
    var editing by remember { mutableStateOf<McpServerConfig?>(null) }
    var showEditor by remember { mutableStateOf(false) }
    var pendingDelete by remember { mutableStateOf<McpServerStatus?>(null) }

    Text(
        text = stringResource(R.string.settings_mcp_intro),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Spacer(Modifier.height(8.dp))

    if (state.servers.isEmpty()) {
        Text(
            text = stringResource(R.string.settings_mcp_empty),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(vertical = 8.dp),
        )
    } else {
        state.servers.forEachIndexed { index, status ->
            McpServerRow(
                status = status,
                onToggle = { viewModel.setEnabled(status.config.id, it) },
                onEdit = { editing = status.config; showEditor = true },
                onDelete = { pendingDelete = status },
            )
            if (index != state.servers.lastIndex) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
            }
        }
    }

    Spacer(Modifier.height(8.dp))
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        OutlinedButton(
            onClick = { editing = null; showEditor = true },
            modifier = Modifier.weight(1f),
        ) {
            Text(stringResource(R.string.settings_mcp_add))
        }
        OutlinedButton(
            onClick = viewModel::refresh,
            enabled = !state.refreshing,
            modifier = Modifier.weight(1f),
        ) {
            if (state.refreshing) {
                CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(6.dp))
            }
            Text(
                if (state.refreshing) stringResource(R.string.settings_mcp_refreshing)
                else stringResource(R.string.settings_mcp_refresh)
            )
        }
    }
    if (state.totalTools > 0) {
        Text(
            text = stringResource(R.string.settings_mcp_total_tools, state.totalTools),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 6.dp),
        )
    }

    if (showEditor) {
        McpEditorDialog(
            initial = editing,
            hasSavedToken = editing?.let { cfg ->
                state.servers.firstOrNull { it.config.id == cfg.id }?.hasToken == true
            } == true,
            newId = viewModel::newServerId,
            onDismiss = { showEditor = false },
            onSave = { config, token ->
                viewModel.saveServer(config, token)
                showEditor = false
            },
            onClearToken = { id ->
                viewModel.clearToken(id)
                showEditor = false
            },
        )
    }

    pendingDelete?.let { target ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text(stringResource(R.string.settings_mcp_confirm_delete_title)) },
            text = {
                Text(stringResource(R.string.settings_mcp_confirm_delete_body, target.config.name))
            },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.deleteServer(target.config.id)
                    pendingDelete = null
                }) { Text(stringResource(R.string.settings_delete)) }
            },
            dismissButton = {
                TextButton(onClick = { pendingDelete = null }) {
                    Text(stringResource(R.string.common_cancel))
                }
            },
        )
    }
}

@Composable
private fun McpServerRow(
    status: McpServerStatus,
    onToggle: (Boolean) -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    val config = status.config
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Column(Modifier.weight(1f)) {
            Text(config.name, style = MaterialTheme.typography.bodyLarge)
            Text(
                text = config.url,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = statusText(status),
                style = MaterialTheme.typography.bodySmall,
                color = when (status.phase) {
                    McpPhase.ERROR -> MaterialTheme.colorScheme.error
                    McpPhase.READY -> MaterialTheme.colorScheme.primary
                    else -> MaterialTheme.colorScheme.onSurfaceVariant
                },
            )
            if (status.toolNames.isNotEmpty()) {
                Text(
                    text = stringResource(
                        R.string.settings_mcp_tools_fmt,
                        status.toolNames.take(4).joinToString(" · ") +
                            if (status.toolNames.size > 4) " …" else "",
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = ALPHA_MUTED_TEXT),
                )
            }
            if (status.hasToken) {
                Text(
                    text = stringResource(R.string.settings_mcp_token_saved),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = ALPHA_MUTED_TEXT),
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton(onClick = onEdit) { Text(stringResource(R.string.settings_mcp_edit)) }
                TextButton(onClick = onDelete) { Text(stringResource(R.string.settings_delete)) }
            }
        }
        Switch(
            checked = config.enabled,
            onCheckedChange = onToggle,
            colors = SwitchDefaults.colors(
                checkedThumbColor = MaterialTheme.colorScheme.onPrimary,
                checkedTrackColor = MaterialTheme.colorScheme.primary,
            ),
        )
    }
}

@Composable
private fun statusText(status: McpServerStatus): String = when (status.phase) {
    McpPhase.DISABLED -> stringResource(R.string.settings_mcp_status_disabled)
    McpPhase.CONNECTING -> stringResource(R.string.settings_mcp_status_connecting)
    McpPhase.READY ->
        if (status.toolCount == 0) stringResource(R.string.settings_mcp_no_tools)
        else stringResource(R.string.settings_mcp_status_ready, status.toolCount)
    McpPhase.ERROR ->
        stringResource(R.string.settings_mcp_status_error, status.error.orEmpty().take(200))
}

/**
 * 新增/编辑对话框。
 *
 * `token` 语义：留空 = 保持已存值；填写 = 覆盖；「清除已保存 token」= 删除。
 * 校验放在本地（名称/URL），避免一次坏请求打到网络层。
 */
@Composable
private fun McpEditorDialog(
    initial: McpServerConfig?,
    hasSavedToken: Boolean,
    newId: () -> String,
    onDismiss: () -> Unit,
    onSave: (McpServerConfig, String?) -> Unit,
    onClearToken: (String) -> Unit,
) {
    var name by remember(initial?.id) { mutableStateOf(initial?.name.orEmpty()) }
    var url by remember(initial?.id) { mutableStateOf(initial?.url.orEmpty()) }
    var authHeader by remember(initial?.id) {
        mutableStateOf(initial?.authHeader ?: "Authorization")
    }
    var token by remember(initial?.id) { mutableStateOf("") }
    var enabled by remember(initial?.id) { mutableStateOf(initial?.enabled ?: true) }
    var error by remember(initial?.id) { mutableStateOf<String?>(null) }
    val nameError = stringResource(R.string.settings_mcp_invalid_name)
    val urlError = stringResource(R.string.settings_mcp_invalid_url)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                stringResource(
                    if (initial == null) R.string.settings_mcp_add_title
                    else R.string.settings_mcp_edit_title
                )
            )
        },
        text = {
            Column {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it; error = null },
                    label = { Text(stringResource(R.string.settings_mcp_name)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = url,
                    onValueChange = { url = it; error = null },
                    label = { Text(stringResource(R.string.settings_mcp_url)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = authHeader,
                    onValueChange = { authHeader = it },
                    label = { Text(stringResource(R.string.settings_mcp_auth_header)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = token,
                    onValueChange = { token = it },
                    label = { Text(stringResource(R.string.settings_mcp_token)) },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth(),
                )
                if (hasSavedToken) {
                    Text(
                        text = stringResource(R.string.settings_mcp_token_saved),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        stringResource(R.string.settings_mcp_enabled),
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.weight(1f),
                    )
                    Switch(checked = enabled, onCheckedChange = { enabled = it })
                }
                error?.let {
                    Text(
                        text = it,
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                if (hasSavedToken && initial != null) {
                    TextButton(onClick = { onClearToken(initial.id) }) {
                        Text(stringResource(R.string.settings_mcp_clear_token))
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                when {
                    name.isBlank() -> error = nameError
                    !McpServerCodec.isHttpUrl(url) -> error = urlError
                    else -> {
                        val config = McpServerConfig(
                            id = initial?.id ?: newId(),
                            name = name.trim(),
                            url = url.trim(),
                            enabled = enabled,
                            authHeader = authHeader.trim(),
                        )
                        onSave(config, token.trim().takeIf { it.isNotEmpty() })
                    }
                }
            }) { Text(stringResource(R.string.common_save)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_cancel)) }
        },
    )
}
