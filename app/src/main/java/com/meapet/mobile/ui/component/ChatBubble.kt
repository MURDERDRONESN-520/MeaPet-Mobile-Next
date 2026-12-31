/*
 * Copyright (c) 2026 llz121517
 * Copyright (c) 2026 FlexiAtom
 * Copyright (c) 2026 furina315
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

package com.meapet.mobile.ui.component

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.Image
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.layout.fillMaxSize
import com.meapet.mobile.R
import com.meapet.mobile.avatar.AvatarSpec
import com.meapet.mobile.ui.theme.MD3Motion
import com.meapet.mobile.chat.ChatMessage
import com.meapet.mobile.chat.ChatRole
import com.meapet.mobile.chat.ChatService

/** 气泡宽度上限（dp）。表格类内容需要横向空间，固定 280dp 在大屏上是浪费。 */
private const val MAX_BUBBLE_WIDTH_DP = 460

/** 气泡最多占屏幕宽度的比例。 */
private const val MAX_WIDTH_FRACTION = 0.82f

/** 气泡左右内边距，正文可用宽度需扣掉两侧。 */
private val BUBBLE_HORIZONTAL_PADDING = 16.dp

/**
 * 气泡最大宽度 = min(屏幕宽度 × [MAX_WIDTH_FRACTION], [MAX_BUBBLE_WIDTH_DP])。
 *
 * 原先两处都写死 280dp，与屏幕无关——平板和大屏手机同样只有 280dp。而 Markwon 的
 * 表格按可用宽度均分列宽、没有横向滚动，列一多每列就只剩几十 dp、单元格逐字换行。
 * 取值思路与悬浮窗气泡（OverlayBubbleWindow 的 MAX_BUBBLE_WIDTH_DP / MAX_WIDTH_FRACTION）
 * 保持一致。
 */
@Composable
private fun bubbleMaxWidth(): Dp =
    minOf(MAX_BUBBLE_WIDTH_DP.dp, LocalConfiguration.current.screenWidthDp.dp * MAX_WIDTH_FRACTION)

/**
 * 聊天气泡组件。
 *
 * 根据角色自动选择样式：
 * - 用户消息：靠右 → 蓝色气泡（深色模式变体）
 * - 助手消息：靠左 → 灰色气泡
 * - 系统消息：居中 → 小型提示条
 *
 * @param message 消息
 * @param modifier Modifier
 * @param alpha 气泡整体透明度（0.2~1.0，1.0 不透明），主页聊天列表可调
 * @param onRetry 重试发送失败的那条提问
 * @param onLongPress 长按正文时上报**窗口坐标**（助手正文是 View，会把触摸吃掉，够不到消息行
 *   的长按检测，所以要一路递到这里；用户 2026-11-05 第 2 格）
 * @param avatar 助手头像（文本档 = 一个字素，图片档 = 裁好的方图）；两档由「外观 → 头像」定。
 *   null = 关闭头像开关，不画那颗圆也不占位（设置里的头像配置原样保留）
 */
@Composable
fun ChatBubble(
    message: ChatMessage,
    modifier: Modifier = Modifier,
    alpha: Float = 1f,
    onRetry: () -> Unit = {},
    /** 归档段只读式呈现：失败那句的"重试"会把一个月前的话重新发出去，那不该是个按钮。 */
    archived: Boolean = false,
    onLongPress: (Offset) -> Unit = { },
    avatar: AvatarSpec? = AvatarSpec.Default,
    /** 是否显示思考折叠区（档1 不露，由调用方按 DisplayTier 传）。 */
    showReasoning: Boolean = true,
) {
    when (message.role) {
        // 附件消息（attachment-input，DSH 解耦）：独立气泡——图片缩略 / 文件名，靠右同 user 样式
        ChatRole.user -> when {
            message.attachment != null -> AttachmentBubble(message, modifier, alpha, onRetry, archived)
            message.injected -> InjectedNotice(message, modifier)
            else -> UserBubble(message, modifier, alpha, onRetry, archived)
        }
        // 前情摘要虽然挂在 assistant 角色上（否则不会被发回模型），但它不是模型说的话：
        // 走自己的居中圆角气泡，不占 LLM 那一侧、也不挂那颗"M"头像（用户 2026-11-05 第 8 格）
        ChatRole.assistant -> if (message.summary) SummaryBubble(message, modifier, alpha)
                               else AssistantBubble(message, modifier, alpha, onLongPress, avatar, showReasoning)
        ChatRole.system -> SystemBanner(message, modifier, alpha)
        // tool 消息不展示给用户（getDisplayHistory 已过滤；这里兜底防穷尽性报错）
        ChatRole.tool -> {}
    }
}

@Composable
private fun UserBubble(
    message: ChatMessage,
    modifier: Modifier,
    alpha: Float,
    onRetry: () -> Unit,
    archived: Boolean = false,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 4.dp),
        horizontalAlignment = Alignment.End
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End
        ) {
            Box(
                modifier = Modifier
                    .widthIn(max = bubbleMaxWidth())
                    .clip(RoundedCornerShape(16.dp, 4.dp, 16.dp, 16.dp))
                    .background(MaterialTheme.colorScheme.primary.copy(alpha = alpha))
                    .padding(horizontal = 16.dp, vertical = 10.dp)
            ) {
                Text(
                    text = message.content,
                    color = MaterialTheme.colorScheme.onPrimary.copy(alpha = alpha),
                    style = MaterialTheme.typography.bodyMedium,
                    lineHeight = 22.sp
                )
            }
        }

        // 发送失败：话留着、标出来、就地可重试。旧实现是失败即回滚，用户那句话在
        // 重启后凭空消失（2026-11-05 报的最严重那一格），这里就是它的替代品。
        // 归档段例外：标还是标，但"重试"会把一个月前没发出去的那句重新发一遍，
        // 那不是重试，是替用户突然开口。
        if (message.failed && !archived) {
            Row(
                modifier = Modifier.padding(top = 2.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = stringResource(R.string.common_not_delivered),
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.labelSmall
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = stringResource(R.string.settings_retry),
                    color = MaterialTheme.colorScheme.primary,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier
                        .clip(MaterialTheme.shapes.extraSmall)
                        .clickable { onRetry() }
                        .padding(horizontal = 6.dp, vertical = 2.dp)
                )
            }
        }
    }
}

/**
 * 附件消息的独立气泡（attachment-input）。
 *
 * - IMAGE：缩略图气泡（本地解码，上限 220dp；文件已不在 → 回落文件名占位，不留空白块）；
 * - TEXT_DOC：文件名气泡。
 * 靠右同 user 样式——它就是用户发进来的东西。失败标记与重试同 [UserBubble] 口径。
 */
@Composable
private fun AttachmentBubble(
    message: ChatMessage,
    modifier: Modifier,
    alpha: Float,
    onRetry: () -> Unit,
    archived: Boolean = false,
) {
    val ref = requireNotNull(message.attachment)
    val context = androidx.compose.ui.platform.LocalContext.current
    val isImage = ref.kind == com.meapet.mobile.chat.AttachmentKind.IMAGE
    val path = remember(ref.id) {
        if (isImage) com.meapet.mobile.chat.AttachmentStore.resolvePath(context, ref) else null
    }
    val bitmap = rememberAvatarBitmap(path)

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 4.dp),
        horizontalAlignment = Alignment.End
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End
        ) {
            Box(
                modifier = Modifier
                    .widthIn(max = bubbleMaxWidth())
                    .clip(RoundedCornerShape(16.dp, 4.dp, 16.dp, 16.dp))
                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.12f * alpha))
                    .padding(6.dp)
            ) {
                if (bitmap != null) {
                    Image(
                        bitmap = bitmap,
                        contentDescription = ref.fileName,
                        modifier = Modifier
                            .sizeIn(maxWidth = 220.dp, maxHeight = 220.dp)
                            .clip(MaterialTheme.shapes.medium),
                        contentScale = androidx.compose.ui.layout.ContentScale.Fit,
                    )
                } else {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)
                    ) {
                        Icon(
                            imageVector = if (isImage) Icons.Default.Image else Icons.Default.Description,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                            tint = MaterialTheme.colorScheme.primary.copy(alpha = alpha),
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = ref.fileName,
                            color = MaterialTheme.colorScheme.onSurface.copy(alpha = alpha),
                            style = MaterialTheme.typography.bodyMedium,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }

        if (message.failed && !archived) {
            Row(
                modifier = Modifier.padding(top = 2.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = stringResource(R.string.common_not_delivered),
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.labelSmall
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = stringResource(R.string.settings_retry),
                    color = MaterialTheme.colorScheme.primary,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier
                        .clip(MaterialTheme.shapes.extraSmall)
                        .clickable { onRetry() }
                        .padding(horizontal = 6.dp, vertical = 2.dp)
                )
            }
        }
    }
}

/**
 * 识屏注入消息的折叠提示条。
 *
 * 这类消息**进模型上下文**（那正是识屏的意义），但默认不进聊天列表正文——
 * 一屏节点文字动辄几百行，摊在对话里既读不懂也滚不动（用户 2026-11-05 裁：标记并隐藏）。
 * 点一下展开原文；展开后长按走消息行的菜单，要复制就用菜单里的「复制」。
 */
@Composable
private fun InjectedNotice(message: ChatMessage, modifier: Modifier) {
    var expanded by remember { mutableStateOf(false) }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 3.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = if (expanded) stringResource(R.string.chat_injected_collapse) else stringResource(R.string.chat_injected_expand),
            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f),
            style = MaterialTheme.typography.labelSmall,
            modifier = Modifier
                .clip(MaterialTheme.shapes.small)
                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f))
                .clickable { expanded = !expanded }
                .padding(horizontal = 10.dp, vertical = 3.dp)
        )
        if (expanded) {
            Text(
                text = message.content,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f),
                style = MaterialTheme.typography.bodySmall,
                lineHeight = 18.sp,
                maxLines = 12,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 4.dp)
            )
        }
    }
}

/**
 * 前情摘要气泡：居中、整圈圆角、无头像。
 *
 * 摘要虽然存在 assistant 角色上（`buildApiMessages` 会过滤 system，存成 system 等于压了个寂寞），
 * 但它是**应用替对话写的备忘**，不是 Mea 说的话。用助手气泡会让人以为模型主动总结了一遍，
 * 而"修改"那格又会让人以为改的是模型的回复（用户 2026-11-05 第 8 格）。
 */
@Composable
private fun SummaryBubble(message: ChatMessage, modifier: Modifier, alpha: Float) {
    // 默认折叠：摘要是**发给模型的前情**，不是写给人读的一段。人真要看再点开。
    // 历史变成追加式之后摘要会一条条攒在列表里，全展开就把聊天页变成了摘要墙。
    // 展开态按 message.id 记，滚动与重组不该把它打回收起。
    var expanded by remember(message.id) { mutableStateOf(false) }
    // 正文去掉摘要抬头——抬头已经由这格样式本身表达了。
    // 抬头是写入当时的语言（i18n L4-D）：历史里可能有任意语言变体，逐个试
    val body = ChatService.stripSummaryPrefix(message.content)

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp, vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = stringResource(R.string.chat_summary_title),
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f * alpha)
        )
        Spacer(modifier = Modifier.height(4.dp))
        Box(
            modifier = Modifier
                .widthIn(max = bubbleMaxWidth())
                .clip(MaterialTheme.shapes.medium)
                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f * alpha))
                .clickable { expanded = !expanded }
                .padding(horizontal = 14.dp, vertical = 10.dp)
        ) {
            Text(
                text = body,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = alpha),
                style = MaterialTheme.typography.bodySmall,
                lineHeight = 20.sp,
                // 收起时给一行带省略号的预览，而不是整段藏起来——
                // 一句预览就够人判断"这条是不是我要点开的那条"
                maxLines = if (expanded) Int.MAX_VALUE else 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun AssistantBubble(
    message: ChatMessage,
    modifier: Modifier,
    alpha: Float,
    onLongPress: (Offset) -> Unit,
    avatar: AvatarSpec?,
    showReasoning: Boolean = true,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.Start,
        // 头像必须与气泡的尖角同侧：尖角在 topStart，头像原先底部对齐，
        // 于是尖角指向空白、头像飘在下面（用户 2026-11-05 第 9 格）
        verticalAlignment = Alignment.Top
    ) {
        if (avatar != null) {
            AssistantAvatar(avatar = avatar, alpha = alpha)
            Spacer(modifier = Modifier.width(8.dp))
        }

        Column {
            // 思考内容折叠区：默认收起，点展开图标显示；档1 不露（showReasoning=false）。
            // 触发按钮用展开图标（不带文字），底色透明——不抢正文气泡的视觉。
            if (showReasoning && !message.reasoning.isNullOrBlank()) {
                var expanded by remember { mutableStateOf(false) }
                Column(
                    modifier = Modifier
                        .widthIn(max = bubbleMaxWidth())
                        .padding(bottom = 4.dp, start = 4.dp),
                ) {
                    // 统一用指向右的箭头：收起 0°（指右），展开顺时针转 90°（指下）；
                    // 收起时逆时针回 0°——spring 过渡。
                    val rotation by animateFloatAsState(
                        targetValue = if (expanded) 90f else 0f,
                        animationSpec = spring(stiffness = Spring.StiffnessMedium),
                        label = "reasoning_arrow_rotation",
                    )
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                        contentDescription = stringResource(if (expanded) R.string.chat_reasoning_hide
                            else R.string.chat_reasoning_show),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f * alpha),
                        modifier = Modifier
                            .size(20.dp)
                            .graphicsLayer { rotationZ = rotation }
                            .clickable { expanded = !expanded },
                    )
                    // 思考正文展开/收起：垂直伸缩 + 淡入淡出（md3_animations_kotlin_guide 5.3），
                    // 顺滑弹簧统一令牌，不再瞬间弹出。
                    AnimatedVisibility(
                        visible = expanded,
                        enter = expandVertically(animationSpec = MD3Motion.smoothSpring()) + fadeIn(),
                        exit = shrinkVertically(animationSpec = MD3Motion.smoothSpring()) + fadeOut()
                    ) {
                        Text(
                            text = message.reasoning!!,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f * alpha),
                            modifier = Modifier.padding(start = 4.dp, top = 2.dp),
                        )
                    }
                }
            }
            Box(
                modifier = Modifier
                    .widthIn(max = bubbleMaxWidth())
                    .clip(RoundedCornerShape(4.dp, 16.dp, 16.dp, 16.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = alpha))
                    // 左右内边距交给 MarkdownText 施加：横向滚动的表格要能一路滑到气泡
                    // 边缘，若内边距加在这里，表格会在内边距那一段就被裁掉、看起来像被
                    // 气泡边缘遮住一截
                    .padding(vertical = 10.dp)
            ) {
                // 助手消息走 Markdown 渲染（代码块/公式/表格/链接），流式时自动补全未闭合围栏。
                // 正文**不开**原生文字选择：长按归消息行的操作菜单（View 吃掉触摸，所以长按
                // 回调要显式递下去），逐字选字请用菜单里的「复制」弹窗。
                MarkdownText(
                    markdown = message.content,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    alpha = alpha,
                    isStreaming = message.isStreaming,
                    // 扣掉左右内边距后的正文宽度，供宽表格判断是否需要横向滚动
                    availableWidth = bubbleMaxWidth() - BUBBLE_HORIZONTAL_PADDING * 2,
                    horizontalPadding = BUBBLE_HORIZONTAL_PADDING,
                    onLongPress = onLongPress
                )
            }

            // 流式输出指示
            if (message.isStreaming) {
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = stringResource(R.string.chat_typing),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f * alpha),
                    modifier = Modifier.padding(start = 4.dp)
                )
            }
            // 打断尾标（cancel-interrupted-transcript）：半截回复留档，标出它不是完整回答
            if (message.interrupted) {
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = stringResource(R.string.chat_interrupted_suffix),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f * alpha),
                    modifier = Modifier.padding(start = 4.dp)
                )
            }
        }
    }
}

/**
 * 助手头像圆点（人 2026-11-06 裁的两档）。
 *
 * 图片档存的是**裁好的正方形 PNG**，圆由这里的容器裁——文件本身不带圆角，
 * 裁剪界面里那圈遮罩只是预览。图没解出来（首次解码在 IO 线程、文件被删、坏图）
 * 一律回落成文本档，不留一颗空圆：空圆会被读成"头像坏了"，而字母永远画得出来。
 */
@Composable
private fun AssistantAvatar(avatar: AvatarSpec, alpha: Float) {
    val letter = (avatar as? AvatarSpec.Letter)?.text?.trim()?.takeIf { it.isNotEmpty() } ?: "M"
    val image = (avatar as? AvatarSpec.Image)?.path.let { rememberAvatarBitmap(it) }

    Box(
        modifier = Modifier
            .size(28.dp)
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = alpha)),
        contentAlignment = Alignment.Center
    ) {
        if (image != null) {
            Image(
                bitmap = image,
                contentDescription = stringResource(R.string.settings_nav_avatar),
                modifier = Modifier.fillMaxSize()
            )
        } else {
            Text(
                text = letter,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = alpha)
            )
        }
    }
}

@Composable
private fun SystemBanner(
    message: ChatMessage,
    modifier: Modifier,
    alpha: Float
) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 32.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .clip(MaterialTheme.shapes.medium)
                .background(MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.6f * alpha))
                .padding(horizontal = 12.dp, vertical = 6.dp)
        ) {
            Text(
                text = message.content,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onTertiaryContainer.copy(alpha = alpha)
            )
        }
    }
}
