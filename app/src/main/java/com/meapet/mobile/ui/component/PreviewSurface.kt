package com.meapet.mobile.ui.component

import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.dp

/**
 * `/` 命令预览弹层的统一底色：与总结消息同款灰低色（surfaceVariant 低透明），
 * 叠左下→右上的细斜线阴影，区别于聊天界面底色。两处预览共用，调样式只改这里。
 */
@Composable
internal fun Modifier.previewSurface(backgroundAlpha: Float): Modifier {
    val stripeColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.10f * backgroundAlpha)
    return this
        .clip(RoundedCornerShape(16.dp))
        .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f * backgroundAlpha))
        .drawBehind {
            val stroke = 1.dp.toPx()
            val step = 12.dp.toPx()
            var x = -size.height
            while (x < size.width) {
                drawLine(stripeColor, Offset(x, size.height), Offset(x + size.height, 0f), strokeWidth = stroke)
                x += step
            }
        }
}
