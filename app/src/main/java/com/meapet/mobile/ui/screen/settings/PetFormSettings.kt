package com.meapet.mobile.ui.screen.settings

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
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
    val pickZip = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri -> uri?.let { viewModel.importPetLive2d(it) } }
    val pickImage = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri -> uri?.let { viewModel.importPetPng(it) } }

    Text(
        "形象：内置 Live2D 或你导入的模型。导入的模型只在本机使用，不会上传。",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(bottom = 8.dp)
    )

    // ── 当前 + 已导入清单 ──
    PetFormRow(
        title = "内置形象",
        subtitle = "随应用分发",
        selected = state.petForm.isBlank(),
        onClick = { viewModel.selectPetForm("") },
        onDelete = null,
    )
    state.petForms.forEach { form ->
        // 前缀只在这一处决定：选中态与点击必须同一个键，否则会出现"点上了但圈不亮"
        val formKey = (if (form.type == "png") "png:" else "live2d:") + form.id
        PetFormRow(
            title = form.displayName,
            subtitle = (if (form.type == "png") "图片 · " else "Live2D · ") + readableSize(form.bytes),
            selected = state.petForm == formKey,
            onClick = { viewModel.selectPetForm(formKey) },
            onDelete = { viewModel.deletePetForm(form.id) },
        )
    }

    Spacer(Modifier.height(8.dp))
    Row(Modifier.fillMaxWidth()) {
        OutlinedButton(
            onClick = { pickImage.launch(arrayOf("image/*")) },
            enabled = !state.petImportBusy,
            modifier = Modifier.weight(1f)
        ) { Text("导入图片（PNG）") }
        Spacer(Modifier.size(8.dp))
        OutlinedButton(
            onClick = { pickZip.launch(arrayOf("application/zip", "application/octet-stream")) },
            enabled = !state.petImportBusy,
            modifier = Modifier.weight(1f)
        ) { Text(if (state.petImportBusy) "导入中…" else "导入模型（zip）") }
    }

    // 复位放在设置页、不放在调位态里：调位态只有 ❎（用户 2026-11-02 定的形态），
    // 而形象一旦被拖出可视区，屏幕上就没有任何把手了——这条是不依赖形象的退路。
    Spacer(Modifier.height(4.dp))
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        TextButton(onClick = { viewModel.resetPetPlacement() }) { Text("复位位置与大小") }
        Text(
            "把位置与大小退回默认，并连持久化一起清掉（只改显示不改存储等于没复位）。位置与大小都是全局一份，所有形象共用。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 8.dp)
        )
    }
    if (state.petImportBusy) {
        Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
            Text(
                "  解压并降采样纹理中，包很大时需要一会儿",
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
    SectionTitle("纹理画质档")
    Text(
        "导入时把纹理等比缩到这个单边上限。选「原画质」则不降，只被这台机器的单张纹理上限夹住" +
            "——超过那个尺寸不是变糊而是直接上传失败，属于格式问题不是画质问题。" +
            "档位在导入那一刻生效，而且会原地覆盖纹理文件：**换档要重新导入一次才见效**。",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(bottom = 4.dp)
    )
    Column(Modifier.selectableGroup()) {
        listOf(
            PetFormStore.ORIGINAL_EDGE to "原画质（不降，显存代价最大）",
            512 to "512 px",
            1024 to "1024 px",
            PetFormStore.DEFAULT_MAX_EDGE to "${PetFormStore.DEFAULT_MAX_EDGE} px（默认）"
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

@Composable
private fun PetFormRow(
    title: String,
    subtitle: String,
    selected: Boolean,
    onClick: () -> Unit,
    onDelete: (() -> Unit)?,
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
        if (onDelete != null) {
            TextButton(onClick = onDelete) { Text("删除") }
        }
    }
}
