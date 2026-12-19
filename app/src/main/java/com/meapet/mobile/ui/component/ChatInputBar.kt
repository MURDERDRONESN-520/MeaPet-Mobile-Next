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

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.meapet.mobile.R

/** 输入区最多长到几行**文字高**（人 2026-11-05 裁：随内容浮动，封顶 3.5 行）。 */
private const val MAX_INPUT_LINES = 3.5f

/**
 * 底部浮动输入栏组件（药丸 + 文本框）。
 *
 * 发送按钮通过 [sendSlot] 作为文本 Row 的最后一个 child 注入，与文本 CenterVertically
 * ——位置真正绑定（人裁 2026-11-26，取代此前"独立浮层 + 跨层 padding"的错位方案）。
 * 档1 时 [barVisible]=false：药丸与文本透明、只留发送键可见。
 *
 * @param inputText 当前输入文本
 * @param onInputChange 输入变更回调
 * @param onSend 发送回调（键盘 IME「发送」动作仍走这里）
 * @param isLoading 是否正在等待响应
 * @param placeholder 占位文本；null（默认）= 用资源里的出厂占位文案（组合期随语言解析）
 * @param enabled 是否可交互
 * @param modifier Modifier
 */
@Composable
fun ChatInputBar(
    inputText: String,
    onInputChange: (String) -> Unit,
    onSend: () -> Unit,
    isLoading: Boolean = false,
    placeholder: String? = null,
    enabled: Boolean = true,
    modifier: Modifier = Modifier,
    /** 占位文案里的桌宠名；只影响默认占位（placeholder 非空时不用它）。 */
    petName: String = "",
    /**
     * 发送键插槽：作为文本 Row 的最后一个 child，与文本 `CenterVertically`——
     * 两者位置真正绑定（不再靠跨层 padding 对齐）。档1 传实际发送键、药丸背景/文本隐藏。
     */
    sendSlot: @Composable () -> Unit = {},
    /**
     * 语音键插槽：作为文本 Row 的倒数第二个 child（发送键之前），与文本 CenterVertically。
     * 主界面「按住说话」按钮走这里；档1（只留发送键）由消费方传空。
     */
    voiceSlot: @Composable () -> Unit = {},
    /** 药丸背景与输入文本是否可见（档1=false：只留发送键，药丸透明）。 */
    barVisible: Boolean = true,
) {
    // 默认占位文案在组合期解析：默认参数处拿不到 stringResource（非组合期），收窄成 null 再就地解析。
    // 占位里的桌宠名（人 2026-11-14 指认「给 Mea 发个消息」也是桌宠名）与关于页同源。
    val effectivePlaceholder = placeholder
        ?: stringResource(R.string.chat_input_placeholder, petName)
    // 档位切换时药丸背景色平滑淡入淡出（M3 指南 1.6 / 6.2）。
    val barContainerColor by animateColorAsState(
        targetValue = if (barVisible) MaterialTheme.colorScheme.surfaceContainerHigh
                      else Color.Transparent,
        animationSpec = tween(200),
        label = "chatInputBarColor"
    )
    Surface(
        modifier = modifier
            .fillMaxWidth()
            // 下边距收窄（12→6）：给下方紧贴的上下文用量条让位，输入框与彩条间距砍半。
            .padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 6.dp),
        shape = MaterialTheme.shapes.extraLarge,
        tonalElevation = 0.dp,
        // 保持 0：投影会渗过半透明填充，在浅色模式下形成一条亮带
        shadowElevation = 0.dp,
        color = barContainerColor
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 20.dp, end = 8.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // 用 BasicTextField 而非 M3 TextField：后者的装饰盒会画自己的容器和指示线，
            // 容器色按 focused/unfocused/disabled/error 分档，漏一档就在半透明药丸上露底。
            // 垂直内边距 20dp 使 Row 高度与原先 TextField 的 56dp 最小高度相当。
            // 行高按当前 textStyle 现取，别写死 24sp：字号随主题与系统字体缩放变，
            // 封顶高度也就得跟着变，否则 3.5 行会忽多忽少。
            val inputStyle = MaterialTheme.typography.bodyLarge
            val maxTextHeight: Dp = with(LocalDensity.current) {
                inputStyle.lineHeight.toDp() * MAX_INPUT_LINES
            }
            BasicTextField(
                value = inputText,
                // 在途期间也允许输入（人裁 2026-11-26）：只禁发送，发送键在途时被进度圈替换，
                // ViewModel 侧还有 isLoading 门禁；输入框本身不再拦。
                onValueChange = onInputChange,
                modifier = Modifier
                    .weight(1f)
                    .graphicsLayer { alpha = if (barVisible) 1f else 0f },
                enabled = enabled && barVisible,
                // 多行只由**长句自动折行**产生：imeAction 仍是 Send，回车照旧发送，
                // 不把换行符塞进消息正文。
                maxLines = MAX_INPUT_LINES.toInt() + 1,
                textStyle = MaterialTheme.typography.bodyLarge.copy(
                    color = if (enabled) {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
                    }
                ),
                cursorBrush = SolidColor(MaterialTheme.colorScheme.onSurfaceVariant),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                keyboardActions = KeyboardActions(onSend = { if (!isLoading) onSend() }),
                decorationBox = { innerTextField ->
                    // 上下 20dp 的余量原样留着：单行时框子还是原来那个药丸高，
                    // 只有文字真折行才往上顶。heightIn 只夹最大，不夹最小。
                    Box(
                        modifier = Modifier
                            .padding(vertical = 20.dp)
                            .heightIn(max = maxTextHeight),
                        contentAlignment = Alignment.CenterStart
                    ) {
                        if (inputText.isEmpty()) {
                            Text(
                                text = effectivePlaceholder,
                                style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                    .copy(alpha = 0.6f)
                            )
                        }
                        innerTextField()
                    }
                }
            )
            // 语音键（主界面 ASR 按住说话）在发送键之前，与文本同 Row、CenterVertically
            voiceSlot()
            // 发送键作为 Row 最后一个 child，与文本同 Row、CenterVertically——位置真正绑定。
            sendSlot()
        }
    }
}
