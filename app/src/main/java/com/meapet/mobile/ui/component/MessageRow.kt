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
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import com.meapet.mobile.avatar.AvatarSpec
import com.meapet.mobile.chat.ChatMessage

/** 长按菜单的宽度估计（dp）——用来把菜单夹回屏幕内，不追求精确。 */
private const val MENU_WIDTH_ESTIMATE_DP = 200

/** 菜单一项的高度估计（dp）：手指靠近屏幕下沿时按它把菜单整体上提。 */
private const val MENU_ITEM_HEIGHT_DP = 48

/**
 * 一条消息在列表里的行：气泡 + 最新一条回复下面的快捷按键 + 长按菜单 + 多选勾选框。
 *
 * 手势口径（用户 2026-11-05 定，主流做法两条都用，不自造第三种）：
 * - 最新一条**助手回复**下面只有「重新生成」「复制」两个按键，**靠左**；
 *   最后一条是还没得到回复的提问时整排不出现（「重新生成」没有对象）。
 * - **长按**开统一完整菜单（复制 / 修改 / 撤回 / 多选），每条一致，
 *   菜单左上角落在**手指**上（用户 2026-11-06 回执；先前锚在"气泡左下角"）。
 *
 * 锚点要自己算：`DropdownMenu` 的 offset 相对锚点节点（这里就是整行，宽度 = 屏幕宽）的
 * 左上角，什么都不算菜单就恒在屏幕左沿——上一版量的是那层 `weight(1f)` 的包裹 Column，
 * 它横向撑满，差值恒为 0，症状正是"菜单不在手指附近"。现在直接记长按落点：
 * Compose 侧的 `detectTapGestures` 给的就是行内局部坐标；助手正文是 `TextView`，
 * 它吃掉触摸、只能给窗口坐标，于是先减掉 Compose 根视图在窗口里的位置换成根坐标，
 * 再减掉行自己的位置——两路最后都归到"行内局部坐标"这一个口径。
 * 再按屏幕宽/高各夹一次——菜单不能因为手指靠右缘或下沿就跑出屏幕。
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
    onReadAloud: (ChatMessage) -> Unit,
    avatar: AvatarSpec? = AvatarSpec.Default,
    /** 是否显示助手思考折叠区（档1 不露，由 ChatScreen 按 DisplayTier 传）。 */
    showReasoning: Boolean = true,
    /**
     * 这条来自归档片。人已裁归档段**只支持修改与多选删除**，所以这里关掉其余入口：
     * 重生成/重试会把陈年句子重新发给模型，撤回会连带撤掉一条并不存在的"下一句"。
     * 修改与多选删除照常——它们已经能落到片上（`ChatService.recall` / `replaceContent`）。
     */
    archived: Boolean = false,
    /** 列表项动效挂点（ChatScreen 传 `Modifier.animateItem(...)`：增删/重排的进出与位移）。 */
    modifier: Modifier = Modifier,
    /**
     * 「内容下界」在根坐标里的 y（底部控件堆上沿，px）。长按菜单下缘不得越过它——
     * 菜单永远保持在输入框上方、不伸进输入区（用户要求 2027-01）。
     * <=0（首帧未量到）时退回整屏高夹取（旧口径）。
     */
    contentBottomLimitPx: Float = 0f,
) {
    var menuExpanded by remember { mutableStateOf(false) }
    var copyOpen by remember { mutableStateOf(false) }

    // 长按落点（行内局部坐标，px）与行在 Compose 根里的位置
    var pressLocal by remember { mutableStateOf(Offset.Zero) }
    var rowOrigin by remember { mutableStateOf(Offset.Zero) }
    val composeView = LocalView.current

    val density = LocalDensity.current
    val configuration = LocalConfiguration.current
    val screenWidthPx = with(density) { configuration.screenWidthDp.dp.toPx() }
    val screenHeightPx = with(density) { configuration.screenHeightDp.dp.toPx() }
    val menuWidthPx = with(density) { MENU_WIDTH_ESTIMATE_DP.dp.toPx() }
    // 识屏注入那条没有「修改」这一项
    val menuHeightPx = with(density) {
        (MENU_ITEM_HEIGHT_DP.dp * if (message.injected) 3 else 4).toPx()
    }

    // 左上角贴手指；再按屏幕宽高各夹一次，靠近右缘与下沿时菜单留在屏内。
    // 另按「内容下界」（控件堆上沿，根坐标）夹一次：菜单本体不得伸进输入框区域
    // （用户要求 2027-01：弹窗永远保持在输入框上方）。pressLocal 是行内局部坐标，
    // 换算到根坐标 = rowOrigin + pressLocal；夹完再减回去，保持「相对锚点行」口径。
    val menuLimitRoot = if (contentBottomLimitPx > 0f) contentBottomLimitPx else screenHeightPx
    val menuOffsetPx = Offset(
        x = pressLocal.x.coerceAtMost(screenWidthPx - menuWidthPx).coerceAtLeast(0f),
        y = ((pressLocal.y + rowOrigin.y).coerceAtMost(menuLimitRoot - menuHeightPx))
            .coerceAtLeast(rowOrigin.y) - rowOrigin.y
    )
    val menuOffset = with(density) {
        DpOffset(menuOffsetPx.x.toDp(), menuOffsetPx.y.toDp())
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .onGloballyPositioned { coords -> rowOrigin = coords.positionInRoot() }
            .pointerInput(selecting) {
                detectTapGestures(
                    onTap = { if (selecting) onToggleCheck() },
                    onLongPress = { pos ->
                        pressLocal = pos
                        menuExpanded = true
                    }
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
                ChatBubble(
                    message = message,
                    alpha = bubbleAlpha,
                    onRetry = onRetry,
                    archived = archived,
                    avatar = avatar,
                    showReasoning = showReasoning,
                    // 助手正文是 View：它给的是窗口坐标，先换成根坐标再减去行的位置
                    onLongPress = { windowPos ->
                        val viewInWindow = IntArray(2)
                        composeView.getLocationInWindow(viewInWindow)
                        pressLocal = Offset(
                            x = windowPos.x - viewInWindow[0] - rowOrigin.x,
                            y = windowPos.y - viewInWindow[1] - rowOrigin.y
                        )
                        menuExpanded = true
                    }
                )

                // 这两个键是对"刚得到的这句回复"做的：最后一条还是提问时没有对象，
                // 摘要与流式中的那半句也不该被重新生成（用户 2026-11-05 第 3 格）
                if (isLast && !selecting && !archived && message.isAssistant && !message.summary &&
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
            showRecall = !archived,
            onReadAloud = { onReadAloud(message) },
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
