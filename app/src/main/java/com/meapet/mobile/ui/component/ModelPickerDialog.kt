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
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.meapet.mobile.R
import com.meapet.mobile.settings.ProviderConfig

/** 通用档位集（不依赖 catalog 是否声明档位表——任何模型都可显式指定）。 */
private val MODEL_EFFORTS = listOf("off", "low", "medium", "high", "xhigh", "max", "minimal")

/**
 * /model 的当前模型选择对话框（model-switching）：按 provider 分组列出所有模型，
 * 单选切换当前模型；每个模型项可**展开**选思考档位（通用档位集），点档位即
 * 「选模型 + 档位」一次写镜像（人显式指定了具体模型，数据齐全）。
 *
 * 单开分组列表（不复用扁平 `/` 命令预览列表、不照搬 dsh 终端 overlay）。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ModelPickerDialog(
    providers: List<ProviderConfig>,
    currentModel: String,
    /** 当前生效档位名（用于高亮展开区）。 */
    currentEffort: String? = null,
    onSelect: (providerId: String, modelId: String) -> Unit,
    onSelectEffort: (providerId: String, modelId: String, level: String) -> Unit = { _, _, _ -> },
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.model_picker_title)) },
        text = {
            Column(modifier = Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                providers.forEach { p ->
                    if (p.models.isEmpty()) return@forEach
                    Text(
                        p.displayName.ifBlank { p.id },
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(top = 8.dp, bottom = 4.dp),
                    )
                    p.models.forEach { m ->
                        val expanded = remember { mutableStateOf(false) }
                        Column(modifier = Modifier.fillMaxWidth()) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.fillMaxWidth().clickable { onSelect(p.id, m.id) },
                            ) {
                                RadioButton(selected = m.id == currentModel, onClick = null)
                                Column(Modifier.weight(1f)) {
                                    Text(m.displayName ?: m.id, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    if (m.displayName != null && m.displayName != m.id) {
                                        Text(m.id, style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                }
                                // 展开箭头：点开显示档位子行（点击不触发整行 onSelect）
                                IconButton(onClick = { expanded.value = !expanded.value }) {
                                    Icon(
                                        if (expanded.value) Icons.Filled.KeyboardArrowDown
                                        else Icons.AutoMirrored.Filled.KeyboardArrowRight,
                                        contentDescription = stringResource(R.string.model_picker_effort_expand),
                                    )
                                }
                            }
                            if (expanded.value) {
                                // 整体左移（与模型行左侧对齐），FlowRow 自动换行避免 minimal 溢出屏幕
                                FlowRow(
                                    modifier = Modifier.fillMaxWidth().padding(start = 8.dp, bottom = 4.dp),
                                ) {
                                    MODEL_EFFORTS.forEach { level ->
                                        Text(
                                            text = level,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = if (level == currentEffort) MaterialTheme.colorScheme.primary
                                                else MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier
                                                .padding(end = 12.dp)
                                                .clickable { onSelectEffort(p.id, m.id, level) },
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
                if (providers.all { it.models.isEmpty() }) {
                    Text(stringResource(R.string.model_picker_empty),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.model_picker_close)) } },
    )
}
