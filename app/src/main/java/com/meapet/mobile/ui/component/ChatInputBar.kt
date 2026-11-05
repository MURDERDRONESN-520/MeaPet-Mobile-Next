package com.meapet.mobile.ui.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.meapet.mobile.R

/** 输入区最多长到几行**文字高**（人 2026-11-05 裁：随内容浮动，封顶 3.5 行）。 */
private const val MAX_INPUT_LINES = 3.5f

/**
 * 底部浮动输入栏组件。
 *
 * 从 ChatScreen 中提取的独立组件，支持 loading 状态和发送回调。
 *
 * @param inputText 当前输入文本
 * @param onInputChange 输入变更回调
 * @param onSend 发送回调
 * @param isLoading 是否正在等待响应
 * @param placeholder 占位文本
 * @param enabled 是否可交互
 * @param modifier Modifier
 */
@Composable
fun ChatInputBar(
    inputText: String,
    onInputChange: (String) -> Unit,
    onSend: () -> Unit,
    isLoading: Boolean = false,
    placeholder: String = "给 Mea 发个消息...",
    enabled: Boolean = true,
    modifier: Modifier = Modifier,
    /** 输入框在 root 坐标系里的位置（引导遮罩用）。 */
    onInputBounds: (androidx.compose.ui.geometry.Rect) -> Unit = {},
    /** 发送按钮在 root 坐标系里的位置（引导遮罩用）。 */
    onSendBounds: (androidx.compose.ui.geometry.Rect) -> Unit = {},
) {
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        shape = RoundedCornerShape(28.dp),
        tonalElevation = 8.dp,
        // 保持 0：投影会渗过半透明填充，在浅色模式下形成一条亮带
        shadowElevation = 0.dp,
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.85f)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 20.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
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
                onValueChange = { if (!isLoading) onInputChange(it) },
                modifier = Modifier
                    .weight(1f)
                    .onGloballyPositioned { onInputBounds(it.boundsInRoot()) },
                enabled = enabled,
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
                                text = placeholder,
                                style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                    .copy(alpha = 0.6f)
                            )
                        }
                        innerTextField()
                    }
                }
            )

            Spacer(modifier = Modifier.size(8.dp))

            if (isLoading) {
                CircularProgressIndicator(
                    modifier = Modifier.size(40.dp),
                    strokeWidth = 3.dp,
                    color = MaterialTheme.colorScheme.primary
                )
            } else {
                IconButton(
                    onClick = onSend,
                    modifier = Modifier.onGloballyPositioned { onSendBounds(it.boundsInRoot()) },
                    enabled = enabled && inputText.isNotBlank(),
                    colors = IconButtonDefaults.iconButtonColors(
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary,
                        disabledContainerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.4f),
                        disabledContentColor = MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.4f)
                    )
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_send),
                        contentDescription = "发送",
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        }
    }
}
