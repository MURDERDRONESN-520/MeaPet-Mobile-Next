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

import androidx.annotation.DrawableRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.meapet.mobile.R
import com.meapet.mobile.chat.ChatMessage

/**
 * 消息级操作的外壳：长按菜单、最新一条下面的快捷按键、多选底栏、复制与编辑弹窗。
 *
 * 入口口径按用户 2026-11-05 的几条裁定走，不自造手势：
 * - 最新一条**助手回复**下面两个按键，**靠左**（不跟着气泡靠右跑）：「重新生成」「复制」；
 *   最后一条还是没回复的提问时这两个按键都不出现——那时"重新生成"根本没有对象。
 * - **长按**是统一完整菜单（复制 / 修改 / 撤回 / 多选），每条一致，
 *   菜单左上角落在**手指**上并按屏幕宽高夹住（锚点算法在 `MessageRow`）。
 *
 * 列表里的正文一律不再挂文字选择：`SelectionContainer` 与 TextView 的
 * `setTextIsSelectable` 都会把长按变成系统选择菜单 + 气泡浮标，和操作菜单抢同一块像素
 * （用户 2026-11-05 第 2 格）。要选字就走菜单里的「复制」——那是一个弹窗，
 * 里面才是可以放心长按选择的地方。
 */

/** 统一完整菜单。修改对 user 与 assistant 都开（回复也能改），识屏注入那条除外。 */
@Composable
fun MessageActionMenu(
    message: ChatMessage,
    expanded: Boolean,
    offset: androidx.compose.ui.unit.DpOffset,
    onDismiss: () -> Unit,
    onCopy: () -> Unit,
    onEdit: () -> Unit,
    onRecall: () -> Unit,
    onMultiSelect: () -> Unit,
    /** 朗读这条消息（属于主界面语音，受剥括号开关控制）。 */
    onReadAloud: () -> Unit,
    /** 归档段不给"撤回"：撤回的语义是撤掉刚说出去的话并连带它的回复，对已经归档的历史不成立。
     *  人已裁归档段只支持修改与多选删除。 */
    showRecall: Boolean = true,
) {
    DropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismiss,
        offset = offset,
    ) {
        DropdownMenuItem(
            text = { Text(stringResource(R.string.common_copy)) },
            onClick = { onDismiss(); onCopy() }
        )
        DropdownMenuItem(
            text = { Text(stringResource(R.string.message_read_aloud)) },
            onClick = { onDismiss(); onReadAloud() }
        )
        if (!message.injected) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.common_edit)) },
                onClick = { onDismiss(); onEdit() }
            )
        }
        if (showRecall) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.common_recall)) },
                onClick = { onDismiss(); onRecall() }
            )
        }
        DropdownMenuItem(
            text = { Text(stringResource(R.string.common_multi_select)) },
            onClick = { onDismiss(); onMultiSelect() }
        )
    }
}

/**
 * 最新一条**助手回复**下面的两个快捷按键。
 *
 * **靠左**：这两个动作是对"整轮对话"做的，不是那条气泡的一部分，
 * 跟着气泡靠右跑会让用户以为它们只属于那一句话（而用户消息靠右、助手消息靠左，
 * 跟随气泡意味着同一对按键每轮换一次位置）。
 *
 * 只在助手回复下面出现：最后一条若是**还没得到回复的提问**（含发送失败那句），
 * 「重新生成」没有对象，「复制」也只复制到用户自己刚打的那句——提问的复制与重试
 * 各有去处（长按菜单、气泡里的「重试」），这里就整排不出现（用户 2026-11-05 第 3 格）。
 *
 * 键面是图标而不是文字（维护者 2026-11-06 提供了两只 SVG）。`contentDescription`
 * 不因为"看不见"就砍掉：那是这枚键唯一的可读名字，读屏与自动化都靠它。
 */
@Composable
fun MessageQuickActions(
    onRegenerate: () -> Unit,
    onCopy: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 2.dp),
        horizontalArrangement = Arrangement.Start,
        verticalAlignment = Alignment.CenterVertically
    ) {
        QuickActionIcon(R.drawable.ic_regenerate, stringResource(R.string.common_regenerate), onRegenerate)
        Spacer(modifier = Modifier.width(12.dp))
        QuickActionIcon(R.drawable.ic_copy, stringResource(R.string.common_copy), onCopy)
    }
}

@Composable
private fun QuickActionIcon(
    @DrawableRes icon: Int,
    description: String,
    onClick: () -> Unit,
) {
    Icon(
        painter = painterResource(icon),
        contentDescription = description,
        tint = MaterialTheme.colorScheme.primary,
        // 图标本体 24dp，四周再让出 6dp 给命中区（纯图标最容易点不中）
        modifier = Modifier
            .clip(MaterialTheme.shapes.small)
            .clickable(onClick = onClick)
            .padding(6.dp)
            .size(24.dp)
    )
}

/** 多选底栏。名字就叫多选，不写"批量撤回"——进入这一态之后撤回只是收尾动作之一。 */
@Composable
fun BatchRecallBar(
    selectedCount: Int,
    onRecall: () -> Unit,
    onCancel: () -> Unit,
) {
    Surface(
        tonalElevation = 3.dp,
        shape = RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = stringResource(R.string.common_selected_count_fmt, selectedCount),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f)
            )
            TextButton(onClick = onCancel) { Text(stringResource(R.string.common_cancel)) }
            Spacer(modifier = Modifier.width(8.dp))
            TextButton(onClick = onRecall, enabled = selectedCount > 0) { Text(stringResource(R.string.common_recall)) }
        }
    }
}

/**
 * 复制：正文在这里才可以放心长按选择。
 *
 * 系统选择菜单与浮标只在这个弹窗里出现——列表里的正文既不挂 `SelectionContainer`，
 * 也不开 TextView 的原生选择，否则长按会先被系统抢去，操作菜单根本弹不出来
 * （用户 2026-11-05 报的第 2 格）。
 */
@Composable
fun CopyDialog(
    message: ChatMessage,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(if (message.isUser) R.string.chat_copy_question_title else R.string.chat_copy_reply_title)) },
        text = {
            Column(
                modifier = Modifier
                    .heightIn(max = 420.dp)
                    .verticalScroll(rememberScrollState())
            ) {
                SelectionContainer {
                    Text(
                        text = message.content,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_close)) } },
    )
}

/** 编辑弹窗：只改文本，**不重发**（用户 2026-11-05 第 6 格）。 */
@Composable
fun EditMessageDialog(
    original: ChatMessage,
    onDismiss: () -> Unit,
    onSubmit: (String) -> Unit,
) {
    var text by remember(original.id) { mutableStateOf(original.content) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(if (original.isUser) R.string.chat_edit_question_title else R.string.chat_edit_reply_title)) },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                minLines = 3,
                modifier = Modifier.fillMaxWidth()
            )
        },
        confirmButton = {
            TextButton(
                onClick = { onSubmit(text) },
                enabled = text.isNotBlank() && text != original.content
            ) { Text(stringResource(R.string.common_save)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_cancel)) }
        }
    )
}
