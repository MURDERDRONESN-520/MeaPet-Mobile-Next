package com.meapet.mobile.ui.component

import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import com.meapet.mobile.chat.ChatMessage

/**
 * 一条消息在列表里的行：气泡 + 最新一条下面的快捷按键 + 长按的完整菜单 + 多选勾选框。
 *
 * 手势口径（用户 2026-11-05 定，主流做法两条都用，不自造第三种）：
 * - 最新一条气泡**下面**只有「重新生成」「复制」两个按键；
 * - **长按**开统一完整菜单（复制 / 修改并重发 / 撤回 / 多选），每条一致。
 *
 * 长按挂在整行、但**不吞点击**：这里用 `detectTapGestures` 而不是一枚 `clickable`——
 * 聊天列表背后就是立绘，主界面"点立绘取诗 / 分区语音"那条旁路不能被气泡吃掉。
 * 多选模式下点击才用于勾选（此时立绘那侧本来也不该响应）。
 */
@Composable
fun MessageRow(
    message: ChatMessage,
    isLast: Boolean,
    bubbleAlpha: Float,
    selecting: Boolean,
    checked: Boolean,
    onToggleCheck: () -> Unit,
    onRegenerate: () -> Unit,
    onRetry: () -> Unit,
    onRecall: () -> Unit,
    onEdit: () -> Unit,
    onEnterSelecting: () -> Unit,
) {
    var menuExpanded by remember { mutableStateOf(false) }
    val clipboard = LocalClipboardManager.current

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .pointerInput(selecting) {
                detectTapGestures(
                    onTap = { if (selecting) onToggleCheck() },
                    onLongPress = { menuExpanded = true }
                )
            }
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (selecting) {
                Checkbox(checked = checked, onCheckedChange = { onToggleCheck() })
            }

            Column(modifier = Modifier.weight(1f)) {
                ChatBubble(message = message, alpha = bubbleAlpha, onRetry = onRetry)

                if (isLast && !selecting && !message.injected) {
                    MessageQuickActions(
                        onRegenerate = onRegenerate,
                        onCopy = { clipboard.setText(AnnotatedString(message.content)) }
                    )
                }
            }
        }

        MessageActionMenu(
            message = message,
            expanded = menuExpanded,
            onDismiss = { menuExpanded = false },
            onCopy = { clipboard.setText(AnnotatedString(message.content)) },
            onEdit = onEdit,
            onRecall = onRecall,
            onMultiSelect = {
                onEnterSelecting()
                onToggleCheck()
            }
        )
    }
}
