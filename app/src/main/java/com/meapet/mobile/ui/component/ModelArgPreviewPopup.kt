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
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.meapet.mobile.chat.SlashCommand
import com.meapet.mobile.settings.ProviderConfig

/**
 * `/model <供应商>/<模型ID>` 参数预览页（model-switching）。
 *
 * 输入 `/model ` 进入参数态时，列出所有完整候选（如 `/model nvidia/google/gemma-3-12b-it`），
 * 按已输入的参数前缀过滤；点选回填完整命令到输入框（用户再发送即切换）。
 *
 * 与无参 `/model` 弹出的 ModelPickerDialog 分工：那是单选直接切换，这是命令参数补全。
 */
@Composable
fun ModelArgPreviewPopup(
    input: String,
    providers: List<ProviderConfig>,
    onPick: (String) -> Unit,
    backgroundAlpha: Float = 1f,
    modifier: Modifier = Modifier,
) {
    val raw = input.trimStart().removePrefix(SlashCommand.MODEL).trimStart()
    // 解析：第一段=provider/model，第二段=可选档位（空格分隔）
    val tokens = raw.split(Regex("\\s+"), limit = 2)
    val modelArg = tokens[0]
    val effortArg = tokens.getOrNull(1)?.trim().orEmpty()
    val isEffortStage = raw.contains(Regex("\\s")) // 输入了空格 = 进入档位阶段

    // 档位全集（pi-ai 标准档；不依赖 catalog，任何模型都能显式指定）
    val effortLevels = listOf("off", "low", "medium", "high", "xhigh", "max", "minimal")

    // 显示文案与回填值分离：档位阶段只显示档位（provider/model 过长会挤掉档位），
    // 但回填仍是完整的 /model <p/m> <档位>，保证命令可直接发送。
    data class Candidate(val label: String, val insert: String)
    val candidates = if (isEffortStage && modelArg.isNotBlank()) {
        effortLevels
            .filter { it.contains(effortArg, ignoreCase = true) }
            .map { Candidate(label = it, insert = "$modelArg $it") }
    } else {
        providers.flatMap { p -> p.models.map { "${p.id}/${it.id}" } }
            .filter { it.contains(modelArg, ignoreCase = true) }
            .map { Candidate(label = it, insert = "$it ") } // 尾空格：选完模型直接进入档位阶段
    }
    if (candidates.isEmpty()) return

    Box(modifier = modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .previewSurface(backgroundAlpha)
                .heightIn(max = (5 * 40).dp)
                .verticalScroll(rememberScrollState())
                .padding(vertical = 4.dp),
        ) {
            candidates.forEach { candidate ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onPick("${SlashCommand.MODEL} ${candidate.insert}") }
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = candidate.label,
                        style = MaterialTheme.typography.bodyMedium,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.widthIn(min = 84.dp),
                    )
                }
            }
        }
    }
}
