/*
 * Copyright (c) 2026 MURDERDRONESN-520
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
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.meapet.mobile.R
import com.meapet.mobile.live2d.moc3.Moc3Analyzer
import com.meapet.mobile.live2d.moc3.Moc3Stage
import com.meapet.mobile.live2d.moc3.Moc3ToolController
import com.meapet.mobile.live2d.moc3.Moc3UiState
import com.meapet.mobile.live2d.moc3.Moc3FixGate
import com.meapet.mobile.live2d.moc3.Moc3FixMode
import com.meapet.mobile.ui.component.filePickerHost
import com.meapet.mobile.viewmodel.SettingsViewModel

/**
 * 「扩展 → 模型体检 / 修复」页（moc3tool 的图形化版本）。
 *
 * 流程与 `moc3tool.py` 的一站式向导一一对应：
 * 选文件 → 扫描 → 结论（主犯 / 连带 / 候选）→ 选模式（普通 / 深度）→ 修复 → 校验。
 *
 * 分工：
 * - 文件选择走既有的 [filePickerHost]（点名 DocumentsUI → OPENABLE → 桌面级回落三层链），
 *   与形象导入同一套语义，不另造选择器；
 * - 解析 / 打分 / 修补在 [Moc3ToolController] 的 IO 线程里做，UI 只读 [Moc3UiState]。
 */
@Composable
internal fun Moc3ToolSection(
    state: Moc3UiState,
    viewModel: SettingsViewModel,
    onPick: (android.net.Uri?) -> Unit,
    onSelectMode: (Moc3FixMode) -> Unit,
    onApply: () -> Unit,
    onReset: () -> Unit,
    onRefresh: () -> Unit,
) {
    // 选 .moc3：MIME 用 */*，因为不同 ROM 对这扩展名给的类型五花八门
    // （octet-stream / 空 / application/x-moc3 都有），按 MIME 过滤会让用户看不到文件。
    val picker = filePickerHost(viewModel.useBuiltinFilePicker()) { uri -> onPick(uri) }
    var confirmDeep by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxWidth()) {

        // ── 1. 选文件 ──
        SectionTitle(stringResource(R.string.moc3_section_file))
        Text(
            stringResource(R.string.moc3_intro),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(bottom = 8.dp)
        )
        OutlinedButton(
            onClick = { picker.open(listOf("*/*")) },
            enabled = state.stage != Moc3Stage.ANALYZING && state.stage != Moc3Stage.FIXING,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(stringResource(R.string.moc3_pick))
        }
        if (state.fileName.isNotBlank()) {
            Text(
                text = stringResource(R.string.moc3_picked_fmt, state.fileName, readableSize(state.fileSize)),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 8.dp)
            )
        }

        // ── 2. 进度 ──
        if (state.stage == Moc3Stage.ANALYZING || state.stage == Moc3Stage.FIXING) {
            Row(
                Modifier.padding(top = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                Text(
                    state.message.orEmpty(),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 8.dp)
                )
            }
        }

        // ── 3. 扫描结论 ──
        state.report?.let { report ->
            Spacer(Modifier.height(12.dp))
            SectionTitle(stringResource(R.string.moc3_section_report))
            InfoRow(stringResource(R.string.moc3_row_scale), stringResource(
                R.string.moc3_scale_fmt, report.meshCount, report.partCount,
                report.deformerCount, report.textureCount, report.parameterCount
            ))
            InfoRow(stringResource(R.string.moc3_row_canvas), stringResource(
                R.string.moc3_canvas_fmt, report.canvasW.toInt(), report.canvasH.toInt()
            ))
            InfoRow(
                stringResource(R.string.moc3_row_result),
                if (report.isClean) stringResource(R.string.moc3_clean)
                else stringResource(
                    R.string.moc3_counts_fmt,
                    report.primary.size, report.linked.size, report.candidates.size
                )
            )
            if (report.alreadyHidden.isNotEmpty()) {
                InfoRow(
                    stringResource(R.string.moc3_row_hidden),
                    stringResource(R.string.moc3_hidden_fmt, report.alreadyHidden.size)
                )
            }

            // 命中明细（主犯 / 连带 / 候选各列前若干条）
            val detail = report.primary + report.linked + report.candidates
            if (detail.isNotEmpty()) {
                Spacer(Modifier.height(8.dp))
                detail.take(8).forEach { finding ->
                    Text(
                        text = stringResource(
                            R.string.moc3_finding_fmt,
                            finding.index, finding.id.ifBlank { "ArtMesh" }, finding.score,
                            finding.reasons.joinToString("、")
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = if (finding.tier == Moc3Analyzer.Tier.PRIMARY)
                            MaterialTheme.colorScheme.error
                        else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 4.dp)
                    )
                }
                if (detail.size > 8) {
                    Text(
                        stringResource(R.string.moc3_more_fmt, detail.size - 8),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 4.dp)
                    )
                }
            }
        }

        // ── 4. 模式选择（a / b 两张交互卡片）──
        if (state.report != null && !state.report.isClean) {
            Spacer(Modifier.height(12.dp))
            SectionTitle(stringResource(R.string.moc3_section_mode))
            Column(Modifier.selectableGroup()) {
                val normalCount = state.report.normalTargets.size
                val deepCount = state.report.deepTargets.size
                ModeCard(
                    selected = state.mode == Moc3FixMode.NORMAL,
                    title = stringResource(R.string.moc3_mode_normal),
                    desc = stringResource(R.string.moc3_mode_normal_desc, normalCount),
                    onClick = { onSelectMode(Moc3FixMode.NORMAL) },
                )
                ModeCard(
                    selected = state.mode == Moc3FixMode.DEEP,
                    title = stringResource(R.string.moc3_mode_deep),
                    desc = stringResource(R.string.moc3_mode_deep_desc, deepCount),
                    warn = stringResource(R.string.moc3_mode_deep_warn),
                    onClick = { confirmDeep = true; onSelectMode(Moc3FixMode.DEEP) },
                )
            }
            if (state.mode == Moc3FixMode.DEEP && confirmDeep) {
                Text(
                    stringResource(R.string.moc3_deep_confirm),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(top = 6.dp)
                )
            }

            // 清除闸（上限 8，与脚本 --max-hide 同口径）：超了就直接拒，不给"确认后可清"的口子
            val refused = state.gate is Moc3FixGate.Decision.Refused
            if (refused) {
                Text(
                    stringResource(
                        R.string.moc3_gate_refused_fmt,
                        (state.gate as Moc3FixGate.Decision.Refused).targets,
                        Moc3FixGate.MAX_HIDE,
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(top = 8.dp)
                )
            }

            Spacer(Modifier.height(8.dp))
            OutlinedButton(
                onClick = onApply,
                enabled = !refused && state.stage != Moc3Stage.FIXING && state.stage != Moc3Stage.ANALYZING,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(stringResource(R.string.moc3_apply))
            }
        }

        // ── 5. 结果 ──
        state.patch?.let { patch ->
            Spacer(Modifier.height(12.dp))
            SectionTitle(stringResource(R.string.moc3_section_done))
            InfoRow(stringResource(R.string.moc3_row_changed), patch.changedSlots.toString())
            InfoRow(
                stringResource(R.string.moc3_row_verify),
                if (patch.verified) stringResource(R.string.moc3_verify_ok)
                else stringResource(R.string.moc3_verify_failed)
            )
            InfoRow(
                stringResource(R.string.moc3_row_size),
                if (patch.sameSize) stringResource(R.string.moc3_size_same)
                else stringResource(R.string.moc3_size_diff)
            )
            if (state.backupPath.isNotBlank()) {
                Text(
                    text = stringResource(R.string.moc3_backup_fmt, state.backupPath),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 6.dp)
                )
            }
            Text(
                text = if (patch.verified) stringResource(R.string.moc3_replaced_note)
                       else stringResource(R.string.moc3_not_replaced_note),
                style = MaterialTheme.typography.bodySmall,
                color = if (patch.verified) MaterialTheme.colorScheme.onSurfaceVariant
                        else MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(top = 6.dp)
            )
            Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = onRefresh, modifier = Modifier.weight(1f)) {
                    Text(stringResource(R.string.moc3_rescan))
                }
                OutlinedButton(onClick = onReset, modifier = Modifier.weight(1f)) {
                    Text(stringResource(R.string.moc3_another))
                }
            }
        }

        // ── 6. 失败 ──
        state.failure?.let { why ->
            Text(
                text = why,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(top = 8.dp)
            )
        }

        // ── 7. 一句风险说明（与脚本的"风险提示"对齐）──
        Spacer(Modifier.height(12.dp))
        Text(
            stringResource(R.string.moc3_risk_note),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

/** 单选卡片：标题 + 说明 +（可选）风险提示行。 */
@Composable
private fun ModeCard(
    selected: Boolean,
    title: String,
    desc: String,
    warn: String? = null,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .selectable(selected = selected, onClick = onClick, role = Role.RadioButton)
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.Top
    ) {
        RadioButton(selected = selected, onClick = null)
        Column(Modifier.padding(start = 8.dp)) {
            Text(title, style = MaterialTheme.typography.bodyMedium)
            Text(
                desc,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (warn != null) {
                Text(
                    warn,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error
                )
            }
        }
    }
}

/** 报告里的一行「标签 → 值」。 */
@Composable
private fun InfoRow(label: String, value: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
        Text(
            label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(end = 8.dp)
        )
        Text(value, style = MaterialTheme.typography.bodySmall)
    }
}

private fun readableSize(bytes: Long): String = when {
    bytes <= 0L -> "—"
    bytes >= 1024 * 1024 -> "${bytes / 1024 / 1024} MB"
    else -> "${(bytes / 1024).coerceAtLeast(1)} KB"
}
