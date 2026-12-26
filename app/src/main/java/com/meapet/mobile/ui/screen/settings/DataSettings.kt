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

import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.meapet.mobile.R
import com.meapet.mobile.backup.BackupCategory
import com.meapet.mobile.backup.BackupExporter
import com.meapet.mobile.backup.BackupService
import com.meapet.mobile.backup.SettingsWhitelist
import com.meapet.mobile.ui.component.filePickerHost
import com.meapet.mobile.storage.FilePickerAccess
import com.meapet.mobile.viewmodel.BackupUiState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.meapet.mobile.viewmodel.BackupViewModel
import com.meapet.mobile.viewmodel.ManagedKind
import com.meapet.mobile.viewmodel.labelRes

/** 短于这个长度只提示、不拦（人工口径：口令由用户定，弱口令的代价由用户承担）。 */
internal const val WEAK_PASSWORD_CHARS = 8

/**
 * 「数据与备份」页：导出（选类别 + 定口令 + SAF 创建文档）与导入（选包 → 校验 → 勾选 → 强制确认）。
 *
 * 两节各做成可展开栏（人工裁决 2026-10-20：满屏信息读不动），且都默认收起
 * （人工裁决 2026-12-05：导出也默认关闭——进页先给一屏紧凑标题行，要看什么再点开），
 * 但导入**校验一出结果就自动展开**：收起着看不见解析清单等于没有反馈。
 * 回执两节共用一格、常驻在折叠块之外，所以任何一侧的回执都不会被折叠藏起来。
 * 数据管理（按种类清除）不在这张卡里——它是并列的另一张卡，见 [DataManagementSection]。
 *
 * 口令只活在本页的局部状态里，不进 ViewModel 的状态格、不落盘；两次输入用于防手滑，
 * 但**不提供任何找回途径**——忘了就是密文打不开，这句话在告知弹窗里写明。
 *
 * 导出侧首次点按会先看到一次「包里有什么」的告知（关掉即继续走系统保存面板，
 * 不额外拦一次路）；导入侧的确认框相反，它是**真闸**——覆盖在用数据必须点名确认。
 */
@Composable
internal fun DataSection(viewModel: BackupViewModel) {
    val state by viewModel.state.collectAsState()
    val context = LocalContext.current

    var exportPwd by remember { mutableStateOf("") }
    var exportPwdAgain by remember { mutableStateOf("") }
    var importPwd by remember { mutableStateOf("") }
    var showContentNotice by remember { mutableStateOf(false) }
    var showImportConfirm by remember { mutableStateOf(false) }
    /** 告知弹窗关掉的那一下才开系统保存面板（首次按导出不直接跳走）。 */
    var exportAfterNotice by remember { mutableStateOf(false) }
    var exportExpanded by remember { mutableStateOf(false) }
    var importExpanded by remember { mutableStateOf(false) }
    var providerNameInput by remember { mutableStateOf("") }

    val exportFileName = BackupExporter.defaultFileName(BackupService.utcCompactNow())

    // 「有内容 / 还没有东西」是磁盘派生的快照，而这个 VM 活到 Activity 结束——
    // 在别处（外观删形象、关于页清对话）改动过数据后，只有进这一页时才重算一次。
    LaunchedEffect(Unit) { viewModel.refreshAvailability() }

    val useBuiltin = viewModel.useBuiltinFilePicker()

    // 导出/导入各装一条双路宿主（built-in-file-picker）：内置关闭时出口仍是 SAF launcher，
    // 打开时弹仓内选择器；两条出口同形（Uri?），下面 runExport / inspectPackage 一字不改。
    val exportHost = filePickerHost(useBuiltin) { uri ->
        if (uri != null) viewModel.runExport(uri, exportPwd)
        else viewModel.report(context.getString(R.string.settings_data_cancelled_export))
    }
    val importHost = filePickerHost(useBuiltin) { uri ->
        if (uri == null) viewModel.report(context.getString(R.string.settings_data_cancelled_import))
        else viewModel.inspectPackage(uri, importPwd)
    }

    LaunchedEffect(state.stagedName) {
        if (state.stagedName != null) importExpanded = true
    }

    // ── 导出 ────────────────────────────────────────
    CollapsibleSection(
        title = stringResource(R.string.settings_data_export),
        summary = exportSummary(state),
        expanded = exportExpanded,
        onToggle = { exportExpanded = !exportExpanded }
    ) {
        Text(
            stringResource(R.string.settings_data_export_desc),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(bottom = 8.dp)
        )
        Column(Modifier.fillMaxWidth()) {
            BackupCategory.values().forEach { category ->
                CategoryRow(
                    label = stringResource(category.labelRes()),
                    detail = if (category in state.available) stringResource(R.string.settings_data_has_content)
                    else stringResource(R.string.settings_data_no_content),
                    checked = category in state.exportSelection,
                    enabled = !state.busy,
                    onCheckedChange = { on -> viewModel.toggleExport(category, on) }
                )
            }
        }
        OutlinedTextField(
            value = exportPwd,
            onValueChange = { exportPwd = it },
            label = { Text(stringResource(R.string.settings_data_pwd_label)) },
            visualTransformation = PasswordVisualTransformation(),
            singleLine = true,
            supportingText = {
                Text(
                    when {
                        exportPwd.isEmpty() -> stringResource(R.string.settings_data_pwd_empty)
                        exportPwd.length < WEAK_PASSWORD_CHARS ->
                            stringResource(R.string.settings_data_pwd_weak_fmt, WEAK_PASSWORD_CHARS)
                        else -> stringResource(R.string.settings_data_pwd_length_fmt, exportPwd.length)
                    },
                    style = MaterialTheme.typography.bodySmall
                )
            },
            modifier = Modifier.fillMaxWidth()
        )
        OutlinedTextField(
            value = exportPwdAgain,
            onValueChange = { exportPwdAgain = it },
            label = { Text(stringResource(R.string.settings_data_pwd_again_label)) },
            visualTransformation = PasswordVisualTransformation(),
            singleLine = true,
            isError = exportPwdAgain.isNotEmpty() && exportPwdAgain != exportPwd,
            supportingText = {
                if (exportPwdAgain.isNotEmpty() && exportPwdAgain != exportPwd) {
                    Text(stringResource(R.string.settings_data_pwd_mismatch), style = MaterialTheme.typography.bodySmall)
                }
            },
            modifier = Modifier.fillMaxWidth()
        )
        OutlinedButton(
            enabled = !state.busy,
            onClick = {
                when {
                    exportPwd.isEmpty() ->
                        viewModel.report(context.getString(R.string.settings_data_need_pwd))
                    exportPwd != exportPwdAgain ->
                        viewModel.report(context.getString(R.string.settings_data_pwd_mismatch_report))
                    state.exportSelection.isEmpty() ->
                        viewModel.report(context.getString(R.string.settings_data_no_selection))
                    !state.backupNoticeAcked -> {
                        viewModel.acknowledgeBackupNotice()
                        exportAfterNotice = true
                        showContentNotice = true
                    }
                    else -> exportHost.openSave(exportFileName)
                }
            },
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 8.dp)
        ) {
            Text(
                if (state.busy) stringResource(R.string.settings_data_busy)
                else stringResource(R.string.settings_data_export_button)
            )
        }
    }

    // ── 导入 ────────────────────────────────────────
    CollapsibleSection(
        title = stringResource(R.string.settings_data_import),
        summary = importSummary(state),
        expanded = importExpanded,
        onToggle = { importExpanded = !importExpanded }
    ) {
        OutlinedTextField(
            value = importPwd,
            onValueChange = { importPwd = it },
            label = { Text(stringResource(R.string.settings_data_import_pwd_label)) },
            visualTransformation = PasswordVisualTransformation(),
            singleLine = true,
            supportingText = {
                Text(stringResource(R.string.settings_data_import_pwd_hint), style = MaterialTheme.typography.bodySmall)
            },
            modifier = Modifier.fillMaxWidth()
        )
        OutlinedButton(
            enabled = !state.busy,
            onClick = {
                // zip 的 MIME 各家 provider 报法不一，octet-stream 是通用兜底；
                // 真选错了文件也不要紧——解析这一步按 manifest 与路径段拒。
                importHost.open(
                    listOf("application/zip", "application/x-zip-compressed", "application/octet-stream")
                )
            },
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 8.dp)
        ) {
            Text(
                if (state.stagedName == null) stringResource(R.string.settings_data_import_pick)
                else stringResource(R.string.settings_data_import_pick_again)
            )
        }

        if (state.stagedName != null) {
            Text(
                stringResource(
                    R.string.settings_data_exported_at_fmt,
                    state.stagedCreatedAt ?: stringResource(R.string.settings_data_exported_at_missing)
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 12.dp)
            )
            state.stagedRows.forEach { row ->
                CategoryRow(
                    label = stringResource(row.category.labelRes()),
                    detail = stringResource(R.string.settings_data_pkg_size_fmt, formatBytes(row.bytes)),
                    checked = row.category in state.importSelection,
                    enabled = !state.busy,
                    onCheckedChange = { on -> viewModel.toggleImport(row.category, on) }
                )
            }
            OutlinedButton(
                enabled = !state.busy && state.importSelection.isNotEmpty(),
                onClick = {
                    // 口令清空后点导入（人裁 2026-12-07，同日纠正）：提示走 Toast——安卓那个
                    // 不需要权限的提示——并点亮「滚木密码？」彩蛋；**不拦原本的流程**：
                    // 覆盖确认照常弹，zip4j 的 `Password is null or empty` 报错照常进回执。
                    if (importPwd.isEmpty()) {
                        Toast.makeText(context, R.string.backup_import_pwd_blank, Toast.LENGTH_SHORT).show()
                        viewModel.pingImportEgg()
                    }
                    showImportConfirm = true
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp)
            ) {
                // 旗标只在口令仍为空时生效——填回口令按钮即回常规读数；不放回也会 5s 自动落回。
                Text(
                    if (state.importEgg && importPwd.isEmpty())
                        stringResource(R.string.settings_data_import_button_egg)
                    else stringResource(R.string.settings_data_import_button_fmt, state.importSelection.size)
                )
            }
            OutlinedButton(
                enabled = !state.busy,
                onClick = { viewModel.clearStaged() },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 4.dp)
            ) {
                Text(stringResource(R.string.settings_data_discard_pkg))
            }
        }
    }

    // ── 内置文件选择器开关（built-in-file-picker，卡的最后一行）──
    FilePickerModeRow(viewModel)

    // ── 回执（导出导入共用，不随折叠隐藏）────────────
    state.notice?.let { message ->
        Text(
            message,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 16.dp)
                .clickable { viewModel.dismissNotice() }
        )
    }

    if (showContentNotice) {
        InfoNoticeDialog(
            title = stringResource(R.string.settings_data_what_inside_title),
            text = stringResource(R.string.settings_data_what_inside_body, SettingsWhitelist.KEY_COUNT)
        ) {
            showContentNotice = false
            if (exportAfterNotice) {
                exportAfterNotice = false
                exportHost.openSave(exportFileName)
            }
        }
    }

    // 旧包（无 provider 数据）导入前须命名供应商（人裁 2026-11-29）
    if (state.needProviderName) {
        AlertDialog(
            onDismissRequest = { viewModel.cancelProviderName() },
            title = { Text(stringResource(R.string.backup_provider_name_title)) },
            text = {
                Column {
                    Text(stringResource(R.string.backup_provider_name_body))
                    OutlinedTextField(
                        providerNameInput, { providerNameInput = it },
                        label = { Text(stringResource(R.string.backup_provider_name_label)) },
                        singleLine = true, modifier = Modifier.fillMaxWidth(),
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { viewModel.confirmProviderName(providerNameInput) }) {
                    Text(stringResource(R.string.backup_provider_name_ok))
                }
            },
            dismissButton = {
                TextButton(onClick = { viewModel.cancelProviderName() }) {
                    Text(stringResource(R.string.common_cancel))
                }
            },
        )
    }

    if (showImportConfirm) {
        // filter/map 都是 inline，stringResource 可以在 map 的 lambda 里取
        val names = BackupCategory.values()
            .filter { it in state.importSelection }
            .map { stringResource(it.labelRes()) }
            .joinToString(stringResource(R.string.common_list_separator))
        AlertDialog(
            onDismissRequest = { showImportConfirm = false },
            title = { Text(stringResource(R.string.settings_data_confirm_overwrite_title)) },
            text = {
                Text(
                    stringResource(R.string.settings_data_confirm_overwrite_body, names)
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    showImportConfirm = false
                    viewModel.runImport(importPwd)
                }) {
                    Text(stringResource(R.string.settings_data_confirm_overwrite_ok))
                }
            },
            dismissButton = {
                TextButton(onClick = { showImportConfirm = false }) {
                    Text(stringResource(R.string.settings_data_confirm_overwrite_cancel))
                }
            }
        )
    }
    // ── 转换失败弹窗（人裁「失败用户可见行为应是弹窗」）──
    // 行内回执留给"再试一次就好"的失败（口令错、没连网）；数据转不过来的重试无意义，
    // 单独弹窗说清「原件没动、拿备份包导回来」。
    state.conversionFailed?.let { reason ->
        AlertDialog(
            onDismissRequest = { viewModel.dismissConversionFailed() },
            title = { Text(stringResource(R.string.backup_convert_failed_title)) },
            text = {
                Column {
                    Text(stringResource(R.string.backup_convert_failed_body))
                    if (reason.isNotBlank()) {
                        Text(
                            reason,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 8.dp)
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { viewModel.dismissConversionFailed() }) {
                    Text(stringResource(R.string.backup_convert_failed_ok))
                }
            }
        )
    }
}

/**
 * 数据管理卡（data-category-clear）：按种类清本机数据，独立于导出导入那张卡——
 * 清除与备份是相反方向的操作，同卡混排会被读成"导出的一部分"（人工裁决 2026-12-05）。
 *
 * 回执走 [BackupUiState.clearNotice] 专用格：管理与导出导入分卡后，清除的回执必须
 * 长在清除这一节下面，不能串到另一张卡里。确认闸比导入覆盖更不可逆——清除只有
 * 「事先导出」这一条退路，所以文案必须点名种类；SETTINGS 行额外点名"含摆位与全部设置=恢复出厂"。
 */
@Composable
internal fun DataManagementSection(viewModel: BackupViewModel) {
    val state by viewModel.state.collectAsState()
    val managedCounts by viewModel.managedCounts.collectAsState()
    var managementExpanded by remember { mutableStateOf(false) }
    /** 待确认的清除项：确认框是真闸——清除比导入覆盖更不可逆，必须点名种类后确认。 */
    var pendingClear: ManagedKind? by remember { mutableStateOf(null) }

    // 现存量是磁盘派生快照：别处（外观删形象、关于页清对话）改过数据后，进这一页才重算。
    LaunchedEffect(Unit) { viewModel.refreshManagedCounts() }

    CollapsibleSection(
        title = stringResource(R.string.settings_data_management),
        summary = stringResource(R.string.settings_data_management_summary),
        expanded = managementExpanded,
        onToggle = { managementExpanded = !managementExpanded }
    ) {
        ManagedKind.values().forEach { kind ->
            val count = managedCounts[kind]
            val detail = when {
                count == null || count.isEmpty -> stringResource(R.string.settings_data_no_content)
                count.bytes > 0L ->
                    stringResource(R.string.settings_data_mgmt_count_bytes_fmt, count.count, formatBytes(count.bytes))
                else -> stringResource(R.string.settings_data_mgmt_count_fmt, count.count)
            }
            ManagementRow(
                label = stringResource(kind.labelRes()),
                detail = detail,
                enabled = !state.busy && count != null && !count.isEmpty,
                onClear = { pendingClear = kind },
            )
        }
    }

    // ── 回执（数据管理专用，不随折叠隐藏）────────────
    state.clearNotice?.let { message ->
        Text(
            message,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 16.dp)
                .clickable { viewModel.dismissClearNotice() }
        )
    }

    // ── 清除确认闸（data-category-clear）──────────────
    pendingClear?.let { kind ->
        AlertDialog(
            onDismissRequest = { pendingClear = null },
            title = { Text(stringResource(R.string.settings_data_confirm_clear_title)) },
            text = {
                Column {
                    Text(
                        stringResource(
                            R.string.settings_data_confirm_clear_body,
                            stringResource(kind.labelRes()),
                        )
                    )
                    if (kind == ManagedKind.SETTINGS) {
                        Text(
                            stringResource(R.string.settings_data_confirm_clear_settings_extra),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier.padding(top = 8.dp)
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    pendingClear = null
                    viewModel.clearCategory(kind)
                }) {
                    Text(stringResource(R.string.settings_data_confirm_clear_ok))
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingClear = null }) {
                    Text(stringResource(R.string.settings_data_confirm_clear_cancel))
                }
            }
        )
    }
}

@Composable
private fun exportSummary(state: BackupUiState): String {
    val selected = state.exportSelection.size
    val withContent = state.exportSelection.count { it in state.available }
    return if (selected == 0) stringResource(R.string.settings_data_summary_none)
    else stringResource(R.string.settings_data_summary_selected_fmt, selected, withContent)
}

@Composable
private fun importSummary(state: BackupUiState): String = state.stagedName
    ?.let { stringResource(R.string.settings_data_summary_parsed_fmt, it, state.stagedRows.size) }
    ?: stringResource(R.string.settings_data_summary_no_pkg)

/** 类别显示名走资源：备份 VM 的回执串在发消息侧用 labelName() 解析默认档。 */
private fun BackupCategory.labelRes(): Int = when (this) {
    BackupCategory.SETTINGS -> R.string.backup_cat_settings
    BackupCategory.CREDENTIALS -> R.string.backup_cat_credentials
    BackupCategory.MEMORY -> R.string.backup_cat_memory
    BackupCategory.KNOWLEDGE -> R.string.backup_cat_knowledge
    BackupCategory.NOTES -> R.string.backup_cat_notes
    BackupCategory.CHAT -> R.string.backup_cat_chat
    BackupCategory.WALLPAPER -> R.string.backup_cat_wallpaper
    BackupCategory.PET_FORM -> R.string.backup_cat_pet_form
    BackupCategory.AVATAR -> R.string.backup_cat_avatar
    BackupCategory.ATTACHMENTS -> R.string.backup_cat_attachments
    BackupCategory.MUSIC -> R.string.backup_cat_music
    BackupCategory.LOCAL_STATE -> R.string.backup_cat_local_state
}

/** 可展开栏的标题行：标题 + 当前状态摘要 + 展开箭头（收起时也读得懂这一节现在是什么情形）。 */
@Composable
internal fun CollapsibleSection(
    title: String,
    summary: String,
    expanded: Boolean,
    onToggle: () -> Unit,
    content: @Composable () -> Unit
) {
    Column(Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(enabled = !LocalInputsBlocked.current) { onToggle() }
                .padding(vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    summary,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = ALPHA_MUTED_TEXT)
                )
            }
            Icon(
                painter = painterResource(R.drawable.ic_chevron_right),
                contentDescription = if (expanded) stringResource(R.string.settings_data_cd_collapse_fmt, title)
                else stringResource(R.string.settings_data_cd_expand_fmt, title),
                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = ALPHA_FAINT_TEXT),
                modifier = Modifier
                    .size(20.dp)
                    .rotate(if (expanded) 90f else 0f)
            )
        }
        AnimatedVisibility(
            visible = expanded,
            enter = expandVertically() + fadeIn(),
            exit = shrinkVertically() + fadeOut()
        ) {
            Column(Modifier.fillMaxWidth()) { content() }
        }
    }
}

/**
 * 类别勾选行：不用 Switch——这是"多选"而不是"开/关"，
 * 且导出页的四行里有一行本机没有东西，Switch 灰着读起来像坏掉的设置项。
 */
@Composable
private fun CategoryRow(
    label: String,
    detail: String,
    checked: Boolean,
    enabled: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = enabled) { onCheckedChange(!checked) }
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                label,
                style = MaterialTheme.typography.bodyLarge,
                color = if (enabled) MaterialTheme.colorScheme.onSurface
                else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.4f)
            )
            Text(
                detail,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = ALPHA_MUTED_TEXT)
            )
        }
        Checkbox(checked = checked, onCheckedChange = onCheckedChange, enabled = enabled)
    }
}

/**
 * 数据管理行（data-category-clear）：种类名 + 现存量 + 清除按钮。
 * 没有东西的行按钮灰置——清一个本来就没有的东西只会得到一个没意义的回执。
 * 按钮本身不直接清除，清除必须先过 [pendingClear] 那道确认闸（页内持有）。
 */
@Composable
private fun ManagementRow(
    label: String,
    detail: String,
    enabled: Boolean,
    onClear: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                label,
                style = MaterialTheme.typography.bodyLarge,
                color = if (enabled) MaterialTheme.colorScheme.onSurface
                else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.4f)
            )
            Text(
                detail,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = ALPHA_MUTED_TEXT)
            )
        }
        TextButton(onClick = onClear, enabled = enabled) {
            Text(stringResource(R.string.settings_data_mgmt_clear_button))
        }
    }
}

private fun formatBytes(bytes: Long): String = when {
    bytes >= 1024 * 1024 -> "${bytes / 1024 / 1024} MiB"
    bytes >= 1024 -> "${bytes / 1024} KiB"
    else -> "$bytes B"
}

/**
 * 内置文件选择器开关行（built-in-file-picker，人裁 2026-12-07）。
 *
 * 为什么长在这张卡的最后一行：这条开关只改「选文件走哪条路」，与导出/导入是同一件事的两端，
 * 放在主操作之后，不掺进导出导入那两节里。
 *
 * 三态文案（说明行现值，不是介绍）：
 * - 开关关：走 SAF（默认，一字未改）；
 * - 开关开 + 本机 API 不够（< 30）：说清这条路在这台机器上不存在，功能仍走 SAF；
 * - 开关开 + 权限未授予：给「去开启」入口——`MANAGE_EXTERNAL_STORAGE` 只能在系统设置页由用户手动开，
 *   运行时对话框给不了；
 * - 开关开 + 已授予：说明行走内置。
 *
 * 授权态每次现读 + 从系统设置回来时刷新（ON_RESUME）：用户在设置里开了权限不需要重启本页就该看见。
 */
@Composable
private fun FilePickerModeRow(viewModel: BackupViewModel) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val state by viewModel.state.collectAsState()
    var hasAccess by remember { mutableStateOf(FilePickerAccess.hasAllFilesAccess()) }
    var apiSupported by remember { mutableStateOf(FilePickerAccess.supported()) }
    var requesting by remember { mutableStateOf(false) }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) hasAccess = FilePickerAccess.hasAllFilesAccess()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    /** 申请这条权限：先经 Shizuku 主动补（同本仓其它宽权限的口径），补不上才跳系统设置页。 */
    fun requestAllFilesAccess() {
        if (requesting) return
        requesting = true
        scope.launch {
            val result = try {
                withContext(Dispatchers.IO) {
                    com.meapet.mobile.shizuku.ShizukuAutoGrant.ensure(
                        context, com.meapet.mobile.shizuku.ManagedPermission.MANAGE_EXTERNAL_STORAGE
                    )
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                com.meapet.mobile.shizuku.ShizukuAutoGrant.Result.FAILED
            }
            hasAccess = FilePickerAccess.hasAllFilesAccess()
            if (!hasAccess) {
                // Shizuku 不可用 / ROM 拦住了 appops → 回落用户手动开。
                // 这条权限的 prot 是 signature|appop|preinstalled：运行时对话框申请不了，
                // `pm grant` 也会被系统拒（实测），所以这里只有「跳设置」这一条非 Shizuku 出路。
                val pkg = context.packageName
                runCatching { context.startActivity(FilePickerAccess.allFilesAccessIntent(pkg)) }
                    .onFailure { runCatching { context.startActivity(FilePickerAccess.appDetailsIntent(pkg)) } }
            }
            requesting = false
        }
    }

    val descRes = when {
        !state.builtinFilePickerEnabled -> R.string.settings_file_picker_desc_saf
        !apiSupported -> R.string.settings_file_picker_desc_api_unsupported
        !hasAccess -> R.string.settings_file_picker_desc_need_permission
        else -> R.string.settings_file_picker_desc_builtin
    }

    SettingsSwitchRow(
        label = stringResource(R.string.settings_file_picker_switch),
        description = stringResource(descRes),
        checked = state.builtinFilePickerEnabled,
        darkTheme = isSystemInDarkTheme(),
        onCheckedChange = { on ->
            viewModel.setBuiltinFilePickerEnabled(on)
            // 勾选即申请（人裁 2026-12-08：要的是请求权限，不是跳转设置）。
            // 开开关时 Shizuku 通就直接拿到权限、页面自己刷新；不通才跳设置页由用户手动开。
            if (on && FilePickerAccess.supported() && !FilePickerAccess.hasAllFilesAccess()) requestAllFilesAccess()
        },
    )
    if (state.builtinFilePickerEnabled && apiSupported && !hasAccess) {
        TextButton(enabled = !requesting, onClick = { requestAllFilesAccess() }) {
            Text(
                stringResource(
                    if (requesting) R.string.settings_file_picker_requesting_permission
                    else R.string.settings_file_picker_open_permission
                )
            )
        }
    }
}
