/*
 * Copyright (c) 2026 FlexiAtom
 * Copyright (c) 2026 furina315
 * Copyright (c) 2026 MuXue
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

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.meapet.mobile.R

/**
 * 对话流内的错误卡片，取代原先的错误 Snackbar。
 *
 * 落在最后一条消息之后随对话滚动，用户能看清是哪一轮失败，也不会因 Snackbar
 * 自动消失而错过重试。错误是瞬态 UI 状态，不进 ChatMessage、不写会话历史。
 *
 * @param message 错误文案，多行完整展示不截断
 * @param onDismiss 关闭（右上角）
 * @param onRetry 重试上一条消息（右下角）
 * @param alpha 气泡透明度，跟随「外观 → 气泡透明度」设置
 */
@Composable
fun ErrorBubble(
    message: String,
    onDismiss: () -> Unit,
    onRetry: (() -> Unit)?,
    alpha: Float = 1f,
    modifier: Modifier = Modifier
) {
    // 一键导出日志：与关于页同款（人裁 2026-12-04），用户报错时可直接把日志发给开发者
    val logExport = rememberLogExport()
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 4.dp),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.errorContainer.copy(alpha = alpha)
    ) {
        Column(
            modifier = Modifier.padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp)
        ) {
            // 标题行：图标 + 标题 + 右上角关闭
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    painter = painterResource(R.drawable.ic_error),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onErrorContainer.copy(alpha = alpha),
                    modifier = Modifier.size(18.dp)
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = stringResource(R.string.common_send_failed),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onErrorContainer.copy(alpha = alpha),
                    modifier = Modifier.weight(1f)
                )
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier.size(32.dp)
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_close),
                        contentDescription = stringResource(R.string.common_close),
                        tint = MaterialTheme.colorScheme.onErrorContainer.copy(alpha = alpha),
                        modifier = Modifier.size(18.dp)
                    )
                }
            }

            // 错误正文：多行完整展示，不设 maxLines
            Text(
                text = message,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onErrorContainer.copy(alpha = alpha),
                lineHeight = 20.sp,
                modifier = Modifier.padding(end = 8.dp)
            )

            Spacer(Modifier.height(4.dp))

            // 底部：导出日志（把现场交给开发者）+ 重试
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                TextButton(
                    onClick = logExport.export,
                    enabled = !logExport.exporting,
                ) {
                    Text(
                        text = stringResource(
                            if (logExport.exporting) R.string.settings_privacy_exporting_log
                            else R.string.settings_privacy_export_log
                        ),
                        color = MaterialTheme.colorScheme.onErrorContainer.copy(alpha = alpha),
                        fontWeight = FontWeight.SemiBold
                    )
                }
                if (onRetry != null) {
                    TextButton(onClick = onRetry) {
                        Icon(
                            painter = painterResource(R.drawable.ic_refresh),
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onErrorContainer.copy(alpha = alpha),
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(
                            text = stringResource(R.string.settings_retry),
                            color = MaterialTheme.colorScheme.onErrorContainer.copy(alpha = alpha),
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }
        }
    }
}
