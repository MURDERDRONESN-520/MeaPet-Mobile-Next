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
 * 占比以**模型窗口**为分母（不是压缩阈值），阈值只在条上画一根刻度线——
 * "还剩多少"是直接读数，压缩线是另一件事，不混在一个数字里。
 */
@Composable
fun ContextUsageBar(
    usage: ContextUsage?,
    modifier: Modifier = Modifier,
) {
    if (usage == null || usage.window <= 0) return
    val colors = SegmentColors()
    val total = usage.total.coerceAtMost(usage.window)
    val parts = listOf(
        LegendPart(colors.system, usage.system, R.string.context_usage_sys, R.string.context_usage_legend_sys),
        LegendPart(colors.messages, usage.messages, R.string.context_usage_msg, R.string.context_usage_legend_msg),
        LegendPart(colors.tools, usage.tools, R.string.context_usage_tool, R.string.context_usage_legend_tool),
        LegendPart(colors.injection, usage.injection, R.string.context_usage_inj, R.string.context_usage_legend_inj),
    )
    // 窄屏（<400dp）用短名，宽屏用全名——同一份数据两种文案，不另存状态
    val compact = LocalConfiguration.current.screenWidthDp < 400

    Column(modifier = modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 2.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.weight(1f),
            ) {
                parts.forEachIndexed { index, part ->
                    if (part.tokens <= 0) return@forEachIndexed
                    if (index > 0) Spacer(Modifier.width(8.dp))
                    Box(
                        Modifier.size(7.dp).background(part.color, CircleShape)
                    )
                    Spacer(Modifier.width(3.dp))
                    Text(
                        text = "${stringResource(if (compact) part.shortRes else part.fullRes)} ${formatK(part.tokens)}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                    )
                }
            }
            Spacer(Modifier.width(8.dp))
            Text(
                text = "${formatK(total)}/${formatK(usage.window)} ${(usage.ratio * 100).toInt()}%",
                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                color = if (usage.ratio > 0.9f) MaterialTheme.colorScheme.error
                else MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
            )
        }
        Spacer(Modifier.height(3.dp))
        Canvas(Modifier.fillMaxWidth().height(6.dp)) {
            val w = size.width
            var x = 0f
            for (part in parts) {
                if (part.tokens <= 0) continue
                val segW = w * (part.tokens.toFloat() / usage.window)
                drawRect(color = part.color, topLeft = Offset(x, 0f), size = Size(segW, size.height))
                x += segW
            }
            // 剩余空间：极淡底，表示还有多少没用
            if (x < w) {
                drawRect(
                    color = Color.Gray.copy(alpha = 0.18f),
                    topLeft = Offset(x, 0f),
                    size = Size(w - x, size.height),
                )
            }
            // 压缩阈值刻度（取到才画）
            if (usage.threshold > 0) {
                val tx = w * (usage.threshold.toFloat() / usage.window).coerceIn(0f, 1f)
                drawLine(
                    color = Color.White.copy(alpha = 0.85f),
                    start = Offset(tx, 0f), end = Offset(tx, size.height),
                    strokeWidth = 1.5f,
                )
            }
        }
    }
}

private data class LegendPart(val color: Color, val tokens: Int, val shortRes: Int, val fullRes: Int)

private class SegmentColors {
    val system = Color(0xFF9575CD)    // 紫：系统提示词
    val messages = Color(0xFF66BB6A)  // 绿：对话消息（含摘要）
    val tools = Color(0xFF26C6DA)     // 青：工具结果
    val injection = Color(0xFF42A5F5) // 蓝：本轮注入
}

/** 1.2k / 900 这种紧凑读数，不用 String.format 免得 locale 把小数点换成逗号。 */
private fun formatK(tokens: Int): String = when {
    tokens >= 1000 -> {
        val tenths = (tokens / 100) // 0.1k 的整数部分
        if (tenths >= 100) "${tokens / 1000}k"
        else "${tenths / 10}.${tenths % 10}k"
    }
    else -> "$tokens"
}
