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

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.automirrored.filled.InsertDriveFile
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.meapet.mobile.R
import com.meapet.mobile.storage.FileBrowser
import com.meapet.mobile.storage.FilePickerRoots
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 内置文件选择器（built-in-file-picker）。
 *
 * 存在的前提：SAF 的选择器组件（DocumentsUI）是**厂商可替换**的，vivo 把它换掉并改了语义，
 * 九处入口在那类机器上一起失效。这条路由 `MANAGE_EXTERNAL_STORAGE` + 直接路径 `java.io` 完成，
 * **不拉起任何厂商 UI**——所以本文件里没有任何 `ActivityResultContracts` / SAF intent。
 *
 * 交互语义抄 AOSP DocumentsUI（Apache-2.0，登记见 NOTICE.md）：roots、面包屑、
 * 目录优先的列表、搜索框、排序、单选。实现是 Compose material3 重写，不搬代码。
 *
 * 形态是**独立完整页面**（2026-12-08 真机验收裁决：此前做成弹窗，被要求改为整页）：
 * 全屏不透明、有自己的 TopAppBar 与返回键、列表吃满剩余高度、确认在底栏。
 * 载体仍是 `Dialog` 窗口但 `usePlatformDefaultWidth = false` + 全屏不透明 `Surface`——
 * 它与导航栈无关，九个入口的宿主接线一字不动；系统返回键 = 取消（与 SAF 的「用户取消」同口径）。
 *
 * 两种用法（[FilePickerSpec]）：读侧单选、写侧「选目录 + 文件名」。
 * 出参是 [File]（直接路径），不是 `content://` Uri —— 消费侧由各自的适配层喂进既有管道。
 */
sealed interface FilePickerSpec {
    /** 读侧过滤组，与传给 SAF 的那几组同形。 */
    val mimeGroups: List<String>

    /** 单选——九个入口的 SAF 形状都是 `OpenDocument`（不是 OpenMultipleDocuments），照它对齐。 */
    data class OpenSingle(override val mimeGroups: List<String>) : FilePickerSpec

    /** 写侧：只浏览目录，文件名由输入框给（对应原 `CreateDocument`）。 */
    data class Save(val suggestedName: String, val extension: String) : FilePickerSpec {
        override val mimeGroups: List<String> get() = emptyList()
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BuiltinFilePickerPage(
    spec: FilePickerSpec,
    /** 单选/写侧给 1 个元素。 */
    onConfirm: (List<File>) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val saveMode = spec is FilePickerSpec.Save

    val roots = remember {
        FilePickerRoots.forContext(context).ifEmpty {
            listOf(
                FilePickerRoots.Root(
                    dir = FilePickerRoots.fallbackRoot(),
                    label = FilePickerRoots.PRIMARY_LABEL,
                    removable = false,
                )
            )
        }
    }
    var currentDir by remember { mutableStateOf(roots.first().dir) }
    var sortBy by remember { mutableStateOf(FileBrowser.SortBy.NAME) }
    var query by remember { mutableStateOf("") }
    var showHidden by remember { mutableStateOf(false) }
    /** 单选：持有绝对路径；跨目录来回走不丢选择（DocumentsUI 同口径）。 */
    var selectedPath by remember { mutableStateOf<String?>(null) }
    var saveName by remember {
        mutableStateOf((spec as? FilePickerSpec.Save)?.suggestedName.orEmpty())
    }
    var entries by remember { mutableStateOf<List<FileBrowser.Entry>>(emptyList()) }

    LaunchedEffect(currentDir, sortBy, showHidden, spec) {
        entries = withContext(Dispatchers.IO) {
            // 写侧只导航、不选文件：把文件从清单里滤掉比灰掉它们更不容易误读
            if (saveMode) FileBrowser.listDir(currentDir, emptyList(), sortBy, showHidden)
                .filter { it.isDirectory }
            else FileBrowser.listDir(currentDir, spec.mimeGroups, sortBy, showHidden)
        }
    }

    val shown = FileBrowser.filterQuery(entries, query)
    val volumeRoot = roots.firstOrNull { currentDir.absolutePath.startsWith(it.dir.absolutePath) }
        ?: roots.first()
    val crumbs = FileBrowser.breadcrumbs(currentDir, volumeRoot.dir)
    val canUp = FileBrowser.parentOf(currentDir, volumeRoot.dir) != null
    val saveTarget = if (spec is FilePickerSpec.Save) FileBrowser.saveTarget(currentDir, saveName, spec.extension) else null

    Dialog(
        onDismissRequest = onDismiss,
        // 整页形态的载体（对齐仓内其它整页的 edge-to-edge 口径）：
        // usePlatformDefaultWidth=false 去掉弹窗卡片的宽度约束；decorFitsSystemWindows=false
        // 让窗口画到状态栏/导航栏底下（铺满整块屏幕，而不是被系统内缩一圈）。
        // 顶栏贴状态栏、底栏自己吃导航栏 inset。默认那层弹窗遮罩被下面的不透明全屏 Surface 整个盖住。
        // 系统返回键走 onDismissRequest = 取消。
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
        ),
    ) {
        Surface(
            modifier = Modifier
                .fillMaxSize()
                .imePadding(),
            color = MaterialTheme.colorScheme.background,
        ) {
            Scaffold(
                topBar = {
                    TopAppBar(
                        title = {
                            Text(
                                stringResource(if (saveMode) R.string.file_picker_title_save else R.string.file_picker_title_open),
                            )
                        },
                        navigationIcon = {
                            IconButton(onClick = onDismiss) {
                                Icon(
                                    Icons.AutoMirrored.Filled.ArrowBack,
                                    contentDescription = stringResource(R.string.settings_cd_back),
                                )
                            }
                        },
                        actions = {
                            IconButton(
                                enabled = canUp,
                                onClick = {
                                    FileBrowser.parentOf(currentDir, volumeRoot.dir)?.let { currentDir = it }
                                },
                            ) {
                                Icon(Icons.Default.ArrowUpward, contentDescription = stringResource(R.string.file_picker_up))
                            }
                        },
                    )
                },
                bottomBar = {
                    Column(modifier = Modifier.navigationBarsPadding()) {
                        HorizontalDivider()
                        if (saveMode) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 8.dp),
                            ) {
                                OutlinedTextField(
                                    value = saveName,
                                    onValueChange = { saveName = it },
                                    label = { Text(stringResource(R.string.file_picker_name_label)) },
                                    singleLine = true,
                                    modifier = Modifier.weight(1f),
                                )
                                Spacer(Modifier.widthIn(min = 12.dp))
                                Button(
                                    enabled = saveTarget != null,
                                    onClick = { saveTarget?.let { onConfirm(listOf(it)) } },
                                ) {
                                    Text(stringResource(R.string.file_picker_save))
                                }
                            }
                        } else {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 8.dp),
                            ) {
                                selectedPath?.let { path ->
                                    Text(
                                        stringResource(R.string.file_picker_selected_fmt, File(path).name),
                                        style = MaterialTheme.typography.bodyMedium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f),
                                    )
                                } ?: Spacer(Modifier.weight(1f))
                                Button(
                                    enabled = selectedPath != null,
                                    onClick = { selectedPath?.let { onConfirm(listOf(File(it))) } },
                                ) {
                                    Text(stringResource(R.string.file_picker_confirm))
                                }
                            }
                        }
                    }
                },
            ) { padding ->
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(padding),
                ) {
                    // 面包屑（DocumentsUI 的 NavigationViewManager）：点整行走回该卷根
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 4.dp),
                    ) {
                        Text(
                            crumbs.joinToString(" / "),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { currentDir = volumeRoot.dir },
                        )
                    }
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp),
                    ) {
                        // roots：DocumentsUI 的侧栏抽屉在本页同样压成一行 chips（语义不变）
                        roots.forEach { root ->
                            FilterChip(
                                selected = root.dir.absolutePath.trimEnd('/') == currentDir.absolutePath.trimEnd('/'),
                                onClick = { currentDir = root.dir },
                                label = { Text(root.label, maxLines = 1) },
                            )
                        }
                    }
                    OutlinedTextField(
                        value = query,
                        onValueChange = { query = it },
                        label = { Text(stringResource(R.string.file_picker_search)) },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                    )
                    if (!saveMode) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp),
                        ) {
                            FileBrowser.SortBy.values().forEach { s ->
                                FilterChip(
                                    selected = sortBy == s,
                                    onClick = { sortBy = s },
                                    label = {
                                        Text(
                                            stringResource(
                                                when (s) {
                                                    FileBrowser.SortBy.NAME -> R.string.file_picker_sort_name
                                                    FileBrowser.SortBy.SIZE -> R.string.file_picker_sort_size
                                                    FileBrowser.SortBy.DATE -> R.string.file_picker_sort_date
                                                }
                                            )
                                        )
                                    },
                                )
                            }
                            FilterChip(
                                selected = showHidden,
                                onClick = { showHidden = !showHidden },
                                label = { Text(stringResource(R.string.file_picker_show_hidden)) },
                            )
                        }
                    }
                    if (shown.isEmpty()) {
                        Text(
                            stringResource(R.string.file_picker_empty),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                        )
                    } else {
                        LazyColumn(
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f),
                        ) {
                            items(shown, key = { it.file.absolutePath }) { entry ->
                                val isSelected = entry.file.absolutePath == selectedPath
                                // 目录恒可点：它是导航手段，不是候选项。写侧清单里只有目录，
                                // 若这里也按「非目录才可点」处置，内置导出就永远只能落在初始根、进不去任何目录。
                                val clickable = entry.isDirectory || !saveMode
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable(enabled = clickable) {
                                            if (entry.isDirectory) currentDir = entry.file
                                            else selectedPath = entry.file.absolutePath
                                        }
                                        .padding(horizontal = 16.dp, vertical = 8.dp),
                                ) {
                                    if (!entry.isDirectory) {
                                        RadioButton(selected = isSelected, onClick = null)
                                    } else {
                                        Box(modifier = Modifier.widthIn(min = 40.dp))
                                    }
                                    Icon(
                                        if (entry.isDirectory) Icons.Default.Folder else Icons.AutoMirrored.Filled.InsertDriveFile,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                    Column(modifier = Modifier.padding(start = 8.dp)) {
                                        Text(entry.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        if (!entry.isDirectory) {
                                            Text(
                                                formatPickerBytes(entry.size),
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** 列表行的体积读数（与「数据与备份」页同口径，不引它那份私有实现）。 */
private fun formatPickerBytes(bytes: Long): String = when {
    bytes >= 1024 * 1024 -> "${bytes / 1024 / 1024} MiB"
    bytes >= 1024 -> "${bytes / 1024} KiB"
    else -> "$bytes B"
}
