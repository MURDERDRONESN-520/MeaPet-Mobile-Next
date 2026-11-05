package com.meapet.mobile.ui.component

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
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
 * 消息级操作的四件外壳：完整菜单、最新一条下面的快捷按键、批量撤回底栏、编辑框。
 *
 * 入口口径按用户 2026-11-05 定的两条走，不自造新手势：
 * - **最新一条气泡下面**只放两个按键：「重新生成」与「复制」；
 * - **统一完整菜单**（复制 / 修改并重发 / 撤回 / 多选）走长按，每条消息都一样。
 *
 * 长按挂在气泡**外圈**：正文里长按仍是系统文字选择（复制 / 全选），那是既有能力，
 * 不能被操作菜单吃掉。于是"正文长按=选择、气泡边缘长按=菜单"这一条要靠真机验一次，
 * 别假设两种长按能同时舒服地落在同一块像素上。
 */

/** 统一完整菜单。`onEdit` 只对用户亲手打的那句给——识屏注入不是用户的话，没有"改它重发"这回事。 */
@Composable
fun MessageActionMenu(
    message: ChatMessage,
    expanded: Boolean,
    onDismiss: () -> Unit,
    onCopy: () -> Unit,
    onEdit: () -> Unit,
    onRecall: () -> Unit,
    onMultiSelect: () -> Unit,
) {
    DropdownMenu(expanded = expanded, onDismissRequest = onDismiss) {
        DropdownMenuItem(
            text = { Text("复制") },
            onClick = { onDismiss(); onCopy() }
        )
        if (message.isUser && !message.injected) {
            DropdownMenuItem(
                text = { Text("修改并重发") },
                onClick = { onDismiss(); onEdit() }
            )
        }
        DropdownMenuItem(
            text = { Text("撤回") },
            onClick = { onDismiss(); onRecall() }
        )
        DropdownMenuItem(
            text = { Text("多选（批量撤回）") },
            onClick = { onDismiss(); onMultiSelect() }
        )
    }
}

/**
 * 最新一条消息下面的两个快捷按键。
 *
 * 做成文字而不是 Button：这一排紧贴气泡，按钮会把视觉重量压到对话正文之上。
 * 最后一条若是发送失败的那句提问，「重新生成」就是"把这句再发一次"——同一件事的
 * 两种说法，不多长第三个按键。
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
        horizontalArrangement = Arrangement.End,
        verticalAlignment = Alignment.CenterVertically
    ) {
        QuickActionText("重新生成", onRegenerate)
        Spacer(modifier = Modifier.width(16.dp))
        QuickActionText("复制", onCopy)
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

/** 批量撤回底栏：多选模式下浮在列表底部。 */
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

/** 修改并重发的编辑框。文本没改动时不给提交——"改"了却没改不该触发一次重发。 */
@Composable
fun EditMessageDialog(
    original: ChatMessage,
    onDismiss: () -> Unit,
    onSubmit: (String) -> Unit,
) {
    var text by remember(original.id) { mutableStateOf(original.content) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("修改并重发") },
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
            ) { Text("重发") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        }
    )
}
