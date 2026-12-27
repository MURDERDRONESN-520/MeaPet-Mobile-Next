/*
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

package com.meapet.mobile.ui.screen.settings

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Done
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProgressIndicatorDefaults
import androidx.compose.material3.RichTooltip
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TooltipAnchorPosition
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.rememberTooltipState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.meapet.mobile.R
import com.meapet.mobile.ui.theme.MD3Motion
import kotlinx.coroutines.launch

// ═══════════════════════════════════════════════════
//  设置页公共件：视觉常量、Slider 规格、基础行/分组组件
// ═══════════════════════════════════════════════════

/** 顶栏半透明背景 alpha。 */
internal const val ALPHA_TOP_BAR = 0.85f

/** 次要/说明文字 alpha。 */
internal const val ALPHA_MUTED_TEXT = 0.6f

/** 更淡文字 alpha（提示/列表说明）。 */
internal const val ALPHA_FAINT_TEXT = 0.7f

/** 卡片/行背景表面变体 alpha。 */
internal const val ALPHA_CARD_BG = 0.3f

/** 模型列表卡片背景 alpha。 */
internal const val ALPHA_CARD_BG_MID = 0.45f

/** 分割线 / 禁用文字 alpha。 */
internal const val ALPHA_DIVIDER = 0.4f

/** 滑杆未激活轨道色（深/浅主题）。 */
internal fun sliderTrackColor(darkTheme: Boolean): Color =
    if (darkTheme) Color(0xFF999999).copy(alpha = ALPHA_CARD_BG)
    else Color.White.copy(alpha = 0.35f)

// ── Slider 规格（范围 + 步进） ────────────────────────

internal val TEMPERATURE_RANGE = 0f..2f
internal const val TEMPERATURE_STEPS = 19
internal val MAX_TOKENS_RANGE = 256f..8192f
internal const val MAX_TOKENS_STEPS = 30
internal val SUMMARY_INTERVAL_RANGE = 3f..30f
internal const val SUMMARY_INTERVAL_STEPS = 26

/**
 * 聊天气泡透明度滑杆：0.2~1.0，1.0 不透明（下限 0.2 保证气泡仍可辨识）。
 */
internal val CHAT_BUBBLE_ALPHA_RANGE = 0.2f..1.0f
internal const val CHAT_BUBBLE_ALPHA_STEPS = 15

/** 斜杠预览弹层不透明度滑杆：0.6~1.0，steps=19 → 每段 0.02。 */
internal val SLASH_PREVIEW_ALPHA_RANGE = 0.6f..1.0f
internal const val SLASH_PREVIEW_ALPHA_STEPS = 19

/** 背景壁纸模糊滑杆：0~1，0 = 不模糊；steps=19 → 均分 20 段，每段恰 0.05。 */
internal val WALLPAPER_BLUR_RANGE = 0f..1f
internal const val WALLPAPER_BLUR_STEPS = 19

/**
 * 壁纸预览盒纵横比（宽 / 高）。竖图源也按此比例 cover 裁剪，避免溢出盒高叠到下方按钮。
 * 2:1 略宽于手机屏宽/盒高（约 2.2:1），视觉舒展。
 */
internal const val PREVIEW_ASPECT_RATIO = 2f

/**
 * 语速滑杆：显示/拖动的是「语速倍率 speed」（0.5=半速慢、2.0=双倍速快），
 * 与内部 `length_scale`（<1 快、>1 慢）互为倒数。steps=14 → 0.5..2.0 间 0.1 步进。
 */
internal val TTS_SPEED_RANGE = 0.5f..2.0f
internal const val TTS_SPEED_STEPS = 14

/**
 * 识屏周期自动档「间隔 x」滑杆：30~600 秒，steps=37 → 每格 15 秒（默认 150 落在格上）。
 * 这只是**参数入口**——真正的周期触发在片 7 接入。
 */
internal val SCREEN_REC_INTERVAL_RANGE = 30f..600f
internal const val SCREEN_REC_INTERVAL_STEPS = 37

/** 识屏周期自动档「随机偏移 P」滑杆：0~30 秒，steps=5 → 每格 5 秒（默认 5 落在格上）。 */
internal val SCREEN_REC_JITTER_RANGE = 0f..30f
internal const val SCREEN_REC_JITTER_STEPS = 5

/**
 * talkNow「主动周期 x」滑杆（self-initiative M2，I1 出厂 30min±5min）：
 * 300~7200 秒，steps=22 → 每格 300 秒（5 分钟～2 小时；默认 1800 落在格上）。
 */
internal val TALK_NOW_INTERVAL_RANGE = 300f..7200f
internal const val TALK_NOW_INTERVAL_STEPS = 22

/** talkNow「周期随机偏移 P」滑杆：0~900 秒，steps=8 → 每格 100 秒（默认 300 落在格上）。 */
internal val TALK_NOW_JITTER_RANGE = 0f..900f
internal const val TALK_NOW_JITTER_STEPS = 8

/** talkNow「每天主动上限」滑杆（I5 人裁「上限要可由用户设置」）：0~10 次，steps=9 → 每格 1 次（默认 3；0 = 不出声）。 */
internal val TALK_NOW_CAP_RANGE = 0f..10f
internal const val TALK_NOW_CAP_STEPS = 9

/** 失焦时保存的扩展（统一 onFocusChanged 样板）。 */
internal fun Modifier.saveOnFocusChange(action: () -> Unit): Modifier =
    onFocusChanged { if (!it.isFocused) action() }

/**
 * 「这一带被阻断」——设置页灰区的唯一真值载体（blocked-when-scroll-blackhole）。
 *
 * 旧做法是在容器上 `pointerInput` 于 Initial 通道吞掉整棵子树的每个事件。那确实让里面点不动，
 * 但被吞掉的不只是点击：**祖先 `verticalScroll` 的 touchSlop 阶段一看到自己的 change 被消费就取消手势**
 * （1.10.4 `DragGestureDetectorKt.awaitTouchSlopOrCancellation` 字节码：`437: invokevirtual isConsumed`
 * → `443: aconst_null`），于是灰区变成「连滚都滚不动」的黑洞——真机报「图像通道展开后无法下拉」。
 * 这里改成把事实传给控件自己：控件 `enabled=false` 时 Compose 撤掉它的手势节点（既不响应也不消费），
 * MOVE 原样留给祖先滚动。
 */
internal val LocalInputsBlocked = compositionLocalOf { false }

/** 灰区变灰 alpha（与旧 `blockedWhen` 同值，视觉不改）。 */
internal const val ALPHA_BLOCKED = 0.4f

/**
 * 灰区容器：只变灰 + 提供 [LocalInputsBlocked]，**不吃任何触摸**。
 *
 * 三条构成要素一条不落（人 2026-11-06 裁「变灰且不可点」）：①视觉变灰 ②里面点不动 ③界面照渲染。
 * 让出的只有「滚动」——那条裁定里从来没有过。
 *
 * [blocked] 只写**这一层自己**的条件；已在灰区里（外层灰区）时自动继续算灰，调用点不必自己
 * 读父级——`Column(blockedWhen(...))` 可以层层套，这里的 OR 就是为了让嵌套和旧写法一样直观。
 */
@Composable
internal fun BlockedRegion(
    blocked: Boolean,
    content: @Composable () -> Unit,
) {
    val effective = blocked || LocalInputsBlocked.current
    CompositionLocalProvider(LocalInputsBlocked provides effective) {
        Column(
            modifier = if (effective) Modifier.fillMaxWidth().alpha(ALPHA_BLOCKED)
            else Modifier.fillMaxWidth()
        ) { content() }
    }
}

/**
 * 带说明气泡的参数标签：文字 + 一个问号图标，点图标弹出 [RichTooltip] 讲解该参数。
 *
 * `isPersistent = true` 且关掉 `enableUserInput`：默认手势是长按/悬停且会超时自行消失，
 * 说明文字来不及读完。改为图标 onClick 主动 `show()`。
 *
 * @param label 参数名与当前值，如 `Temperature: 0.70`
 * @param helpTitle 气泡标题
 * @param helpText 气泡正文
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ParamLabelWithHelp(
    label: String,
    helpTitle: String,
    helpText: String
) {
    val tooltipState = rememberTooltipState(isPersistent = true)
    val scope = rememberCoroutineScope()

    // 气泡是独立 Popup 窗口，不随页面动画走。不在这里吃掉返回，侧滑就会被
    // SettingsScreen 的 BackHandler 抢去翻页，气泡则悬在新页面上再消失。
    BackHandler(enabled = tooltipState.isVisible) { tooltipState.dismiss() }

    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        TooltipBox(
            positionProvider = TooltipDefaults.rememberTooltipPositionProvider(
                TooltipAnchorPosition.Below
            ),
            tooltip = {
                RichTooltip(
                    title = { Text(helpTitle) },
                    action = {
                        TextButton(onClick = { tooltipState.dismiss() }) {
                            Text(stringResource(R.string.common_got_it))
                        }
                    }
                ) {
                    Text(helpText)
                }
            },
            state = tooltipState,
            enableUserInput = false
        ) {
            IconButton(
                onClick = { scope.launch { tooltipState.show() } },
                modifier = Modifier.size(28.dp)
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_help_outline),
                    contentDescription = stringResource(R.string.settings_cd_param_help, helpTitle),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = ALPHA_FAINT_TEXT),
                    modifier = Modifier.size(16.dp)
                )
            }
        }
    }
}

/**
 * 设置卡片：圆角半透明 Surface 容器，可选卡内标题。
 *
 * [title] 渲染为**卡内左上角**的 [SectionTitle]——与「API 配置」等所有小节标题同款
 * 黑灰字（人 2026-11-15 裁：卡外一行主题色大字与全应用风格不统一，废弃）。
 */
@Composable
internal fun SettingsCard(
    title: String? = null,
    content: @Composable () -> Unit
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 12.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        contentColor = MaterialTheme.colorScheme.onSurface,
        shape = MaterialTheme.shapes.large,
        tonalElevation = 0.dp,
        border = BorderStroke(
            width = 1.dp,
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = ALPHA_DIVIDER)
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp)
        ) {
            if (title != null) SectionTitle(title)
            content()
        }
    }
}

/** 设置子项统一沿垂直方向展开、收起（llz 联网搜索区同款）。弹簧统一到 MD3 动效令牌。 */
@Composable
internal fun SettingsExpandableContent(visible: Boolean, content: @Composable () -> Unit) {
    AnimatedVisibility(
        visible = visible,
        enter = expandVertically(animationSpec = MD3Motion.smoothSpring()) + fadeIn(),
        exit = shrinkVertically(animationSpec = MD3Motion.smoothSpring()) + fadeOut()
    ) {
        content()
    }
}

@Composable
internal fun SectionTitle(title: String) {
    Text(
        text = title,
        style = MaterialTheme.typography.titleSmall,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(vertical = 8.dp)
    )
}

@Composable
internal fun SettingsSwitchRow(
    label: String,
    /** 说明行。默认空 = 不画。只能是**简短的状态提示**（现值、缺什么才给，
     *  如「需先在 DLC 页导入本地识屏包」）；介绍一律不给（人 2026-11-15 裁：
     *  「允许后本应用才能经…」这类是介绍不是提示，介绍归新手引导）。 */
    description: String = "",
    checked: Boolean,
    darkTheme: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    enabled: Boolean = true,
    /** 整行的手势/装饰挂点（如 DLC 装载行的长按进多选）。默认无。 */
    modifier: Modifier = Modifier,
    /** label 文本右侧的自定义挂件（如翻译装载行的「目标语言」选择按钮）。默认无。 */
    labelTrailing: (@Composable () -> Unit)? = null,
) {
    // 拨得动 = 自身前置条件 ∧ 不在灰区。文字压暗只看 [enabled]（自身前置）——
    // 灰区那一层由 BlockedRegion 整片 alpha 表达，这里再压一次会叠成看不清（同 BlockedRegion 的取舍）。
    val switchEnabled = enabled && !LocalInputsBlocked.current
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        // 右侧留 12dp 安全距离：长文案折行后不会贴上 Switch。
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(end = 12.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    label,
                    style = MaterialTheme.typography.bodyLarge,
                    color = if (enabled) MaterialTheme.colorScheme.onSurface
                            else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.4f)
                )
                if (labelTrailing != null) {
                    androidx.compose.foundation.layout.Box(Modifier.padding(start = 8.dp)) {
                        labelTrailing()
                    }
                }
            }
            if (description.isNotBlank()) {
                Text(
                    description,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (enabled) MaterialTheme.colorScheme.onSurfaceVariant
                            else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f)
                )
            }
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            enabled = switchEnabled,
            thumbContent = if (checked) {
                {
                    Icon(
                        imageVector = Icons.Rounded.Check,
                        contentDescription = null,
                        modifier = Modifier.size(SwitchDefaults.IconSize)
                    )
                }
            } else {
                null
            }
        )
    }
}

/** 轻量进度条（包一层避免引入额外 import 差异）。进度变化经 animateFloatAsState 平滑过渡（指南 3.1）。 */
@Composable
internal fun LinearProgressLike(progress: Float) {
    val animatedProgress by animateFloatAsState(
        targetValue = progress.coerceIn(0f, 1f),
        animationSpec = ProgressIndicatorDefaults.ProgressAnimationSpec,
        label = "linearProgress"
    )
    LinearProgressIndicator(
        progress = { animatedProgress },
        modifier = Modifier
            .fillMaxWidth()
            .height(6.dp)
            .clip(CircleShape),
        color = MaterialTheme.colorScheme.primary,
        trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
        strokeCap = StrokeCap.Round
    )
}

/** 轻量选择片（Material 3 FilterChip，选中态带对勾图标）。 */
@Composable
internal fun FilterChipLike(
    label: String,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit
) {
    FilterChip(
        selected = selected,
        onClick = onClick,
        enabled = enabled,
        label = { Text(label) },
        leadingIcon = if (selected) {
            {
                Icon(
                    imageVector = Icons.Rounded.Done,
                    contentDescription = null,
                    modifier = Modifier.size(FilterChipDefaults.IconSize)
                )
            }
        } else {
            null
        },
        shape = MaterialTheme.shapes.medium
    )
}
