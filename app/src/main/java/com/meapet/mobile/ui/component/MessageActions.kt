package com.meapet.mobile.ui.component

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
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
import androidx.compose.ui.unit.dp
import com.meapet.mobile.chat.ChatMessage

/**
 * 消息级操作的外壳：长按菜单、最新一条下面的快捷按键、多选底栏、自由复制与编辑弹窗。
 *
 * 入口口径按用户 2026-11-05 的两条裁定走，不自造手势：
 * - 最新一条气泡**下面**两个按键，**靠左**（不跟着气泡靠右跑）：「重新生成」「自由复制」；
 * - **长按**是统一完整菜单（自由复制 / 修改 / 撤回 / 多选），每条一致，
 *   菜单左上角落在**气泡左下角**附近，且不超出屏幕。
 *
 * 正文里的 `SelectionContainer` 已经摘掉：它会把长按变成系统选择菜单 + 气泡浮标，
 * 与操作菜单抢同一块像素。想慢慢选字，用菜单里的「自由复制」——那是一个弹窗，
 * 里面才是可以放心长按选择的地方。
 */

/** 统一完整菜单。修改对 user 与 assistant 都开（回复也能改），识屏注入那条除外。 */
@Composable
fun MessageActionMenu(
    message: ChatMessage,
    expanded: Boolean,
    offset: androidx.compose.ui.unit.DpOffset,
    onDismiss: () -> Unit,
    onFreeCopy: () -> Unit,
    onEdit: () -> Unit,
    onRecall: () -> Unit,
    onMultiSelect: () -> Unit,
) {
    DropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismiss,
        offset = offset,
    ) {
        DropdownMenuItem(
            text = { Text("自由复制") },
            onClick = { onDismiss(); onFreeCopy() }
        )
        if (!message.injected) {
            DropdownMenuItem(
                text = { Text("修改") },
                onClick = { onDismiss(); onEdit() }
            )
        }
        DropdownMenuItem(
            text = { Text("撤回") },
            onClick = { onDismiss(); onRecall() }
        )
        DropdownMenuItem(
            text = { Text("多选") },
            onClick = { onDismiss(); onMultiSelect() }
        )
    }
}

/**
 * 最新一条消息下面的两个快捷按键。
 *
 * **靠左**：这两个动作是对"整轮对话"做的，不是那条气泡的一部分，
 * 跟着气泡靠右跑会让用户以为它们只属于那一句话（而用户消息靠右、助手消息靠左，
 * 跟随气泡意味着同一对按键每轮换一次位置）。
 * 最新一条若是发送失败的那句提问，「重新生成」就是把这句重发一次——同一件事的两种说法，
 * 不多长第三个按键。
 */
@Composable
fun MessageQuickActions(
    onRegenerate: () -> Unit,
    onFreeCopy: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 2.dp),
        horizontalArrangement = Arrangement.Start,
        verticalAlignment = Alignment.CenterVertically
    ) {
        QuickActionText("重新生成", onRegenerate)
        Spacer(modifier = Modifier.width(16.dp))
        QuickActionText("自由复制", onFreeCopy)
    }
}

@Composable
private fun QuickActionText(label: String, onClick: () -> Unit) {
    Text(
        text = label,
        color = MaterialTheme.colorScheme.primary,
        style = MaterialTheme.typography.labelMedium,
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 4.dp)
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
                text = "已选 $selectedCount 条",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f)
            )
            TextButton(onClick = onCancel) { Text("取消") }
            Spacer(modifier = Modifier.width(8.dp))
            TextButton(onClick = onRecall, enabled = selectedCount > 0) { Text("撤回") }
        }
    }
}

/**
 * 自由复制：正文在这里才可以放心长按选择。
 *
 * 系统选择菜单与浮标只在这个弹窗里出现——列表里的正文不再挂 `SelectionContainer`，
 * 否则长按会先被系统抢去，操作菜单根本弹不出来（用户 2026-11-05 报的第 2 格）。
 */
@Composable
fun FreeCopyDialog(
    message: ChatMessage,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (message.isUser) "复制这条提问" else "复制这条回复") },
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
        confirmButton = { TextButton(onClick = onDismiss) { Text("关闭") } },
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
        title = { Text(if (original.isUser) "修改这条提问" else "修改这条回复") },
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
            ) { Text("保存") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        }
    )
}
