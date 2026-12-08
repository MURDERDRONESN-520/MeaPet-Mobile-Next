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
import androidx.compose.foundation.layout.width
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
import androidx.compose.ui.platform.LocalContext
import com.meapet.mobile.R
import com.meapet.mobile.chat.SlashCommand

/**
 * 最多可见几条命令；超出部分弹层内部滚动（对齐 pi-tui SelectList 的 5 条可见窗）。
 */
private const val PREVIEW_MAX_VISIBLE = 5

/**
 * 斜杠命令预览弹层（参照 dsh-tui / pi-tui SelectList 的两列形态，移动端点按选择）。
 *
 * - 触发：输入以 `/` 开头且尚无空格（判据在 [SlashCommand.isPreviewShown]）；
 * - 过滤：**纯前缀**，不做模糊（第一版人裁）；
 * - 两列：左列命令名、右列灰字 `argumentHint — description`；
 * - 点按一条 → 回填 `/name` 到输入框（后随一个空格，进下一步参数输入）。
 *
 * 弹层出现在输入栏正上方，高度封顶 5 条、超出可滚到全部条目，不至于把输入框顶出屏。
 */
@Composable
fun SlashPreviewPopup(
    input: String,
    onPick: (String) -> Unit,
    /** 弹层底色不透明度（外观页那条滑杆）。装机实测 0.96 会透出底下聊天文字，默认给到 1.0。 */
    backgroundAlpha: Float = 1f,
    modifier: Modifier = Modifier
) {
    val candidates = SlashCommand.previewEntries(input)
    if (candidates.isEmpty()) return
    val context = LocalContext.current

    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .previewSurface(backgroundAlpha)
                // 封顶必须排在 verticalScroll **之前**：写在内侧时视口没被限住，
                // 滚动条根本不会生效（装机实测「7 条只见 5 条且滚不动」的第二个根因）。
                .heightIn(max = (PREVIEW_MAX_VISIBLE * 40).dp)
                .verticalScroll(rememberScrollState())
                .padding(vertical = 4.dp)
        ) {
            // 全部条目都要进 compose：原先 take(5) 让第 6、7 条压根不存在，
            // 「超出可滚动」就成了空话——滚到头也没东西。
            candidates.forEach { entry ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onPick(entry.name) }
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = entry.name,
                        style = MaterialTheme.typography.bodyMedium,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.widthIn(min = 84.dp)
                    )
                    Text(
                        text = buildString {
                            // Entry 只带资源 id（批 E）：帮助文案在展示时解析，跟着 per-app locale 走
                            entry.argumentHintRes?.let {
                                append(context.getString(it))
                                append(" — ")
                            }
                            append(context.getString(entry.descriptionRes))
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .weight(1f)
                            .padding(start = 12.dp)
                    )
                }
            }
        }
    }
}
