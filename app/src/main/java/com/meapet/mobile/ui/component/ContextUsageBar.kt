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

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.meapet.mobile.R
import com.meapet.mobile.chat.ContextUsage

/**
 * 聊天页输入框下侧的上下文用量横条（参照 DSH TUI 的分段进度条）：
 * 一条连续色块按内容类型分段着色——系统提示词(紫) / 对话消息(绿) / 工具结果(青) / 本轮注入(蓝)，
 * 左侧图例（宽屏全名、窄屏 sys/msg/tool/inj 短名），右侧整体读数 `total/window xx%`。
 *
 * 常驻占位：没发过请求时 usage=null，也占住这段高度把输入框与发送键一起上调，否则数据一来
 * 输入栏会突然跳一下。无数据显示空条 + "—" 读数。
 * 占比以**模型窗口**为分母（不是压缩阈值），阈值只画一根刻度线——"还剩多少"是读数，压缩线是另一件事。
 */
@Composable
fun ContextUsageBar(
    usage: ContextUsage?,
    modifier: Modifier = Modifier,
    /**
     * 幽灵占位：档1（纯净档）传 true——只占住和正常态完全相同的高度，但不画任何内容。
     * 这样档1→档2 切换时底部输入区高度不变，发送键不会上跳（人裁 2026-11-26）。
     * 高度由同一套布局自然决定，不靠硬编码 dp（字体缩放也一致）。
     */
    ghost: Boolean = false,
) {
    val colors = SegmentColors()
    val u = usage ?: ContextUsage() // 空占位：四段皆 0、window=0，下面按 window=0 分支画空条
    val window = u.window.coerceAtLeast(1) // 仅 Canvas 分母用；真实 window=0 时不画任何段
    val total = if (u.window > 0) u.total.coerceAtMost(u.window) else 0
    // 分段用 scaled：真实 usage 在场时四段按本地占比缩放到真实总量（和为 total），
    // 否则原样估算值。图例与彩条同源，不会"段和 ≠ 读数"。
    val scaled = u.scaled
    val parts = listOf(
        LegendPart(colors.system, scaled[0], R.string.context_usage_sys, R.string.context_usage_legend_sys),
        LegendPart(colors.messages, scaled[1], R.string.context_usage_msg, R.string.context_usage_legend_msg),
        LegendPart(colors.tools, scaled[2], R.string.context_usage_tool, R.string.context_usage_legend_tool),
        LegendPart(colors.injection, scaled[3], R.string.context_usage_inj, R.string.context_usage_legend_inj),
    )
    val compact = LocalConfiguration.current.screenWidthDp < 400

    // ghost：整层透明但布局照旧——高度与正常态逐像素一致，发送键位置不随档位跳。
    Column(modifier = modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 2.dp)
        .graphicsLayer { alpha = if (ghost) 0f else 1f }) {
        // 顺序（从上到下）：容量条 → 图例文字 + 百分比。条紧贴输入框下沿，读数是它的注脚。
        Canvas(Modifier.fillMaxWidth().height(6.dp)) {
            val w = size.width
            var x = 0f
            for (part in parts) {
                if (part.tokens <= 0) continue
                val segW = w * (part.tokens.toFloat() / window)
                drawRect(color = part.color, topLeft = Offset(x, 0f), size = Size(segW, size.height))
                x += segW
            }
            if (x < w) {
                drawRect(
                    color = Color.Gray.copy(alpha = 0.18f),
                    topLeft = Offset(x, 0f),
                    size = Size(w - x, size.height),
                )
            }
            if (u.window > 0 && u.threshold > 0) {
                val tx = w * (u.threshold.toFloat() / u.window).coerceIn(0f, 1f)
                drawLine(
                    color = Color.White.copy(alpha = 0.85f),
                    start = Offset(tx, 0f), end = Offset(tx, size.height),
                    strokeWidth = 1.5f,
                )
            }
        }
        Spacer(Modifier.height(3.dp))
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                if (usage == null) {
                    Text(
                        text = stringResource(R.string.context_usage_placeholder),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                        maxLines = 1,
                    )
                } else {
                    parts.forEachIndexed { index, part ->
                        if (part.tokens <= 0) return@forEachIndexed
                        if (index > 0) Spacer(Modifier.width(8.dp))
                        Box(Modifier.size(7.dp).background(part.color, CircleShape))
                        Spacer(Modifier.width(3.dp))
                        Text(
                            text = "${stringResource(if (compact) part.shortRes else part.fullRes)} ${formatK(part.tokens)}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                        )
                    }
                }
            }
            Spacer(Modifier.width(8.dp))
            Text(
                text = if (usage == null || u.window <= 0) "—"
                else "${formatK(total)}/${formatK(u.window)} ${(u.ratio * 100).toInt()}%",
                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                color = if (u.ratio > 0.9f) MaterialTheme.colorScheme.error
                else MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
            )
        }
    }
}

private data class LegendPart(val color: Color, val tokens: Int, val shortRes: Int, val fullRes: Int)

private class SegmentColors {
    val system = Color(0xFF9575CD)     // 紫：系统提示词
    val messages = Color(0xFF66BB6A)   // 绿：对话消息（含摘要）
    val tools = Color(0xFF26C6DA)      // 青：工具结果
    val injection = Color(0xFF42A5F5)  // 蓝：本轮注入
}

/** 1.2k / 900 这种紧凑读数，不用 String.format 免得 locale 把小数点换成逗号。 */
private fun formatK(tokens: Int): String = when {
    tokens >= 1000 -> {
        val tenths = tokens / 100
        if (tenths >= 100) "${tokens / 1000}k" else "${tenths / 10}.${tenths % 10}k"
    }
    else -> "$tokens"
}
