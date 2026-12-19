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

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.meapet.mobile.R
import com.meapet.mobile.ui.component.filePickerHost
import com.meapet.mobile.live2d.PetFormStore
import com.meapet.mobile.viewmodel.SettingsUiState
import com.meapet.mobile.viewmodel.SettingsViewModel

/**
 * 形象卡（立绘线）：用户自行导入 Live2D 模型包 / 静态 PNG。
 *
 * 这里是"导入模型包"那一半；PNG 导入与渲染随后一片接上。
 * 画质档只影响**之后的导入**，且不能高于默认上限（用户 2026-10-31 裁）。
 */
@Composable
internal fun PetFormSection(state: SettingsUiState, viewModel: SettingsViewModel) {
    // 两个导入入口合并成一个（用户 2026-11-04）：选文件那一步本来就该由系统挑，
    // 而不是先让用户替系统回答"这是图片还是模型包"。
    // 分派不再看扩展名——类型判定改由 VM 侧按内容嗅探
    // （com.meapet.mobile.live2d.PetImportInspector）：被微信存成 .bin 的模型包与
    // 恰好叫 xxx.zip 的图片都能判对，UI 只负责把 Uri 交出去。
    val pickForm = filePickerHost(viewModel.useBuiltinFilePicker()) { uri ->
        if (uri != null) viewModel.importPetForm(uri)
    }

    Text(
        stringResource(R.string.settings_petform_desc),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(bottom = 8.dp)
    )

    // ── 当前 + 已导入清单 ──
    PetFormRow(
        title = stringResource(R.string.settings_petform_builtin),
        subtitle = stringResource(R.string.settings_petform_builtin_sub),
        selected = state.petForm.isBlank(),
        onClick = { viewModel.selectPetForm("") },
        onDelete = null,
    )
    state.petForms.forEach { form ->
        // 前缀只在这一处决定：选中态与点击必须同一个键，否则会出现"点上了但圈不亮"
        val formKey = (if (form.type == "png") "png:" else "live2d:") + form.id
        val typePrefix = if (form.type == "png") stringResource(R.string.settings_petform_prefix_png)
        else stringResource(R.string.settings_petform_prefix_live2d)
        // 派生出来的那套不再给「去水印」：派生的派生要不要允许属未决（提案 §7 第 6 格），先不给入口
        val washable = form.type == "live2d" && form.derivedFrom == null
        // 副标题里写的是源形象的名字而不是 id：id 长得像 live2d-1734052800000，
        // 用户在列表里认不出那是哪一套。源已被删掉时退回 id（至少能看出"来自一个已不在的形象"）。
        val sourceLabel = form.derivedFrom?.let { srcId ->
            state.petForms.firstOrNull { it.id == srcId }?.displayName ?: srcId
        }
        PetFormRow(
            title = form.displayName,
            subtitle = typePrefix +
                (if (sourceLabel != null)
                    stringResource(R.string.settings_petform_wash_from_fmt, sourceLabel) + " · "
                else "") +
                readableSize(form.bytes),
            selected = state.petForm == formKey,
            onClick = { viewModel.selectPetForm(formKey) },
            onDelete = { viewModel.deletePetForm(form.id) },
            onWash = if (washable && !state.petWashBusy) { { viewModel.washPetForm(form.id) } } else null,
        )
    }

    Spacer(Modifier.height(8.dp))
    OutlinedButton(
        // 过滤放宽到 */*：类型判定已由内容嗅探负责（见 com.meapet.mobile.live2d.PetImportInspector），
        // 按 MIME 过滤等于让提供方的猜测决定用户能不能看到自己的文件——同一个 zip 在不同 ROM 上会分别报
        // application/zip / application/x-zip-compressed / application/octet-stream 甚至空，
        // 被微信存成 .bin 的模型包则根本不在 image/* 与 application/zip 两档里。
        // 选错也不会导错：分派之前先识别，识别不出就给一句明话。
        onClick = { pickForm.open(PICK_MIMES) },
        enabled = !state.petImportBusy && !state.petWashBusy,
        modifier = Modifier.fillMaxWidth()
    ) {
        Text(
            if (state.petImportBusy) stringResource(R.string.settings_petform_importing)
            else stringResource(R.string.settings_petform_import)
        )
    }

    // 复位放在设置页、不放在调位态里：调位态只有 ❎（用户 2026-11-02 定的形态），
    // 而形象一旦被拖出可视区，屏幕上就没有任何把手了——这条是不依赖形象的退路。
    Spacer(Modifier.height(4.dp))
    OutlinedButton(
        onClick = { viewModel.resetPetPlacement() },
        modifier = Modifier.fillMaxWidth()
    ) { Text(stringResource(R.string.settings_petform_reset_placement)) }
    if (state.petImportBusy || state.petWashBusy) {
        Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
            Text(
                if (state.petWashBusy) stringResource(R.string.petform_wash_busy)
                else stringResource(R.string.settings_petform_unzipping),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
    state.petImportMessage?.let { msg ->
        Text(
            text = msg,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 8.dp)
        )
    }
    // 加载失败不静默：现在屏幕上跑的是内置，而选中的还是那套形象，得说清是谁顶了谁
    state.petFormLoadFailure?.let { why ->
        Text(
            text = why,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.error,
            modifier = Modifier.padding(top = 8.dp)
        )
    }

    // ── 画质档（默认保守，双向可改）──
    Spacer(Modifier.height(12.dp))
    SectionTitle(stringResource(R.string.settings_petform_quality))
    Column(Modifier.selectableGroup()) {
        listOf(
            PetFormStore.ORIGINAL_EDGE to stringResource(R.string.settings_petform_quality_original),
            512 to "512 px",
            1024 to "1024 px",
            PetFormStore.DEFAULT_MAX_EDGE to
                stringResource(R.string.settings_petform_quality_default_fmt, PetFormStore.DEFAULT_MAX_EDGE)
        ).forEach { (edge, label) ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .selectable(
                        selected = state.petTextureMaxEdge == edge,
                        onClick = { viewModel.updatePetTextureMaxEdge(edge) },
                        role = Role.RadioButton,
                    )
                    .padding(vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                RadioButton(
                    selected = state.petTextureMaxEdge == edge,
                    onClick = null,
                )
                Text(
                    text = label,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(start = 8.dp)
                )
            }
        }
    }
}

private fun readableSize(bytes: Long): String =
    if (bytes >= 1024 * 1024) "${bytes / 1024 / 1024} MB" else "${(bytes / 1024).coerceAtLeast(1)} KB"

/**
 * 形象导入入口的 MIME 组：放宽成「星号斜杠星号」。
 *
 * 类型判定已改由内容嗅探（[com.meapet.mobile.live2d.PetImportInspector]）负责，选择器再按 MIME
 * 过滤就等于让提供方的猜测决定用户能不能看到自己的文件：同一个 zip 在不同 ROM 上会分别报
 * `application/zip`、`application/x-zip-compressed`、`application/octet-stream` 甚至空；
 * 被微信/QQ 存成 `.bin` 或无扩展名的模型包则两档都不在。内置选择器侧的 `extensionsFor`
 * 认这组为「不按扩展名卡」，两侧同口径。
 */
internal val PICK_MIMES = listOf("*/*")

@Composable
private fun PetFormRow(
    title: String,
    subtitle: String,
    selected: Boolean,
    onClick: () -> Unit,
    onDelete: (() -> Unit)?,
    onWash: (() -> Unit)? = null,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        RadioButton(selected = selected, onClick = null)
        Column(Modifier.weight(1f).padding(start = 8.dp)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(
                subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        // 「去水印」与删除同在这一行（人裁 2026-12-13：入口好放——产出就是列表里多一行，
        // 不需要在"修/不修"之间做状态切换）。两个都是 TextButton，不用图标所以不给 contentDescription。
        if (onWash != null) {
            TextButton(onClick = onWash) { Text(stringResource(R.string.settings_petform_wash_action)) }
        }
        if (onDelete != null) {
            TextButton(onClick = onDelete) { Text(stringResource(R.string.settings_delete)) }
        }
    }
}
