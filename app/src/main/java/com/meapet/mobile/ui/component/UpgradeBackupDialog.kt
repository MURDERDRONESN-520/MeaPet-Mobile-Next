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

package com.meapet.mobile.ui.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.meapet.mobile.R
import com.meapet.mobile.backup.BackupExporter
import com.meapet.mobile.backup.BackupService
import com.meapet.mobile.ui.screen.settings.WEAK_PASSWORD_CHARS
import com.meapet.mobile.viewmodel.BackupViewModel

/**
 * 覆盖升级的备份门（data-forward-conversion-module 人裁 2026-11-23）：
 * **版本升级后的首次开启**，转换动手前必须先导出一份完整备份包——
 * 转换前「原件在手」的保证由这次导出取得，与导入路径「包即原件」是同一个保证。
 *
 * 强制告知不可绕过（点遮罩、返回键不放行；同款形态见 [com.meapet.mobile.ui.UnifiedAckPage]——
 * 它已接管旧的知识库首用告知与首启更新确认），
 * 表单照「数据与备份」页的导出栏（同一套口令文案与校验、同一支 [BackupViewModel.runExport]，
 * 全类别默认全选不在此处收窄）。导出成功由 [BackupViewModel] 的确定信号
 * （`exportSucceeded`）驱动 [onExported]，外部观察者不对回执文本做匹配。
 *
 * 两个选项都是确定性选择、都盖章（记录已升级，不再重问）：
 * 「导出备份并继续」先导出原件；「不导出，接受风险」明确知情后不备份继续转换。
 * 导出不是强制的——风险由用户按明确提示自行承担。与告知弹窗的差别在它管的是数据安全，不是知情同意。
 */
@Composable
fun UpgradeBackupDialog(
    viewModel: BackupViewModel,
    onExported: () -> Unit,
    onSkipWithRisk: () -> Unit,
) {
    val state by viewModel.state.collectAsState()
    val context = LocalContext.current

    var pwd by remember { mutableStateOf("") }
    var pwdAgain by remember { mutableStateOf("") }
    val exportFileName = BackupExporter.defaultFileName(BackupService.utcCompactNow())

    val exportHost = filePickerHost(
        useBuiltin = viewModel.useBuiltinFilePicker(),
    ) { uri ->
        if (uri != null) viewModel.runExport(uri, pwd)
        else viewModel.report(context.getString(R.string.settings_data_cancelled_export))
    }

    LaunchedEffect(state.exportSucceeded) {
        if (state.exportSucceeded) onExported()
    }

    com.meapet.mobile.ui.InitPageScaffold(
            title = stringResource(R.string.upgrade_backup_title),
            body = {
                Text(
                    text = stringResource(R.string.upgrade_backup_body),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(16.dp))
                OutlinedTextField(
                    value = pwd,
                    onValueChange = { pwd = it },
                    label = { Text(stringResource(R.string.settings_data_pwd_label)) },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    supportingText = {
                        Text(
                            when {
                                pwd.isEmpty() -> stringResource(R.string.settings_data_pwd_empty)
                                pwd.length < WEAK_PASSWORD_CHARS ->
                                    stringResource(R.string.settings_data_pwd_weak_fmt, WEAK_PASSWORD_CHARS)
                                else -> stringResource(R.string.settings_data_pwd_length_fmt, pwd.length)
                            },
                            style = MaterialTheme.typography.bodySmall
                        )
                    },
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = pwdAgain,
                    onValueChange = { pwdAgain = it },
                    label = { Text(stringResource(R.string.settings_data_pwd_again_label)) },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    isError = pwdAgain.isNotEmpty() && pwdAgain != pwd,
                    supportingText = {
                        if (pwdAgain.isNotEmpty() && pwdAgain != pwd) {
                            Text(stringResource(R.string.settings_data_pwd_mismatch), style = MaterialTheme.typography.bodySmall)
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                )
                state.notice?.let { message ->
                    Text(
                        message,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.fillMaxWidth().padding(top = 8.dp)
                    )
                }
            },
            actions = {
                OutlinedButton(
                    enabled = !state.busy,
                    onClick = {
                        when {
                            pwd.isEmpty() -> viewModel.report(context.getString(R.string.settings_data_need_pwd))
                            pwd != pwdAgain -> viewModel.report(context.getString(R.string.settings_data_pwd_mismatch_report))
                            else -> exportHost.openSave(exportFileName)
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(if (state.busy) stringResource(R.string.settings_data_busy)
                         else stringResource(R.string.upgrade_backup_confirm))
                }
                Spacer(Modifier.height(8.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(enabled = !state.busy, onClick = onSkipWithRisk) {
                        Text(stringResource(R.string.upgrade_backup_dismiss))
                    }
                }
            },
        mandatory = false, // 两个选项都是确定性选择（导出 / 接受风险），不强制导出
    )
}