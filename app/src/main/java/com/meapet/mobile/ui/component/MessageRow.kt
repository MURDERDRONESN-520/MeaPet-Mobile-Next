package com.meapet.mobile.ui.component

import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Checkbox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import com.meapet.mobile.chat.ChatMessage
import kotlin.math.roundToInt

/** 长按菜单的宽度估计（dp）——用来把菜单夹回屏幕内，不追求精确。 */
private const val MENU_WIDTH_ESTIMATE_DP = 200

/**
 * 一条消息在列表里的行：气泡 + 最新一条回复下面的快捷按键 + 长按菜单 + 多选勾选框。
 *
 * 手势口径（用户 2026-11-05 定，主流做法两条都用，不自造第三种）：
 * - 最新一条**助手回复**下面只有「重新生成」「复制」两个按键，**靠左**；
 *   最后一条是还没得到回复的提问时整排不出现（「重新生成」没有对象）。
 * - **长按**开统一完整菜单（复制 / 修改 / 撤回 / 多选），每条一致，
 *   菜单左上角落在**气泡左下角**附近。
 *
 * 菜单锚点要自己算：`DropdownMenu` 默认贴在锚点（整行，宽度 = 屏幕宽）的左上角，
 * 于是菜单会跑到屏幕左边、离气泡很远。这里把行内量到的气泡左边界与底边换算成 offset，
 * 再按屏幕宽度夹一次——菜单不能因为气泡靠右就溢出屏幕右缘。
 *
 * 点击只在多选模式里用于勾选；非多选模式下这里用 `detectTapGestures` 而不是一枚
 * `clickable`：聊天列表背后就是立绘，"点立绘取诗 / 分区语音"那条旁路不能被气泡吃掉。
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
    onEdit: (ChatMessage) -> Unit,
    onEnterSelecting: () -> Unit,
) {
    var menuExpanded by remember { mutableStateOf(false) }
    var copyOpen by remember { mutableStateOf(false) }

    // 行与气泡在根坐标系里的位置（像素）。菜单要贴在气泡左下角，就得自己把这两个数换算成 offset。
    var rowOrigin by remember { mutableStateOf(Offset.Zero) }
    var bubbleOrigin by remember { mutableStateOf(Offset.Zero) }
    var bubbleHeightPx by remember { mutableStateOf(0f) }

    val density = LocalDensity.current
    val screenWidthPx = with(density) { LocalConfiguration.current.screenWidthDp.dp.toPx() }
    val menuWidthPx = with(density) { MENU_WIDTH_ESTIMATE_DP.dp.toPx() }

    // 左上角贴气泡左下角；再按屏幕宽度夹一次，气泡靠右时菜单不能溢出右缘
    val menuOffsetPx = androidx.compose.ui.geometry.Offset(
        x = (bubbleOrigin.x - rowOrigin.x)
            .coerceAtMost((screenWidthPx - menuWidthPx - rowOrigin.x).coerceAtLeast(0f)),
        y = (bubbleOrigin.y + bubbleHeightPx - rowOrigin.y).coerceAtLeast(0f)
    )
    val menuOffset = with(density) {
        DpOffset(menuOffsetPx.x.toDp(), menuOffsetPx.y.toDp())
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .onGloballyPositioned { rowOrigin = it.positionInRoot() }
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

            Column(
                modifier = Modifier
                    .weight(1f)
                    .onGloballyPositioned { coords ->
                        bubbleOrigin = coords.positionInRoot()
                        bubbleHeightPx = coords.size.height.toFloat()
                    }
            ) {
                ChatBubble(
                    message = message,
                    alpha = bubbleAlpha,
                    onRetry = onRetry,
                    onLongPress = { menuExpanded = true }
                )

                // 这两个键是对"刚得到的这句回复"做的：最后一条还是提问时没有对象，
                // 摘要与流式中的那半句也不该被重新生成（用户 2026-11-05 第 3 格）
                if (isLast && !selecting && message.isAssistant && !message.summary &&
                    !message.isStreaming
                ) {
                    MessageQuickActions(
                        onRegenerate = onRegenerate,
                        onCopy = { copyOpen = true }
                    )
                }
            }
        }

        MessageActionMenu(
            message = message,
            expanded = menuExpanded,
            offset = menuOffset,
            onDismiss = { menuExpanded = false },
            onCopy = { copyOpen = true },
            onEdit = { onEdit(message) },
            onRecall = onRecall,
            onMultiSelect = {
                onEnterSelecting()
                onToggleCheck()
            }
        )

        if (copyOpen) {
            CopyDialog(message = message, onDismiss = { copyOpen = false })
        }
    }
}
