package com.meapet.mobile.ui.component

import androidx.compose.foundation.background
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import com.meapet.mobile.live2d.Live2dDelegate

/**
 * 主界面的调位态：拖动形象摆位置。
 *
 * 形状按用户 2026-11-02 定的那三条——进入后输入框与右上角三点**让位**，
 * 只留右下角一个 ❎，**返回键等价于 ❎**（调用方去接）。
 * 于是这里没有"取消"：❎ 就是唯一的提交点，误拖会保留，所以复位另放在设置页里
 * （不依赖形象本身，见 PetFormSettings）。
 *
 * 这一层必须盖在消息列表**之上并消费手势**：藏掉输入框与三点并不等于列表不再吃手势，
 * 那个滚动容器还占满整屏，不消费的话拖一次形象 = 顺带滚一次聊天。
 * 遮罩保持几乎透明，因为摆位要参照的就是气泡与输入框压不压得住形象。
 */
@Composable
fun PetAdjustLayer(
    onDragBy: (dxFraction: Float, dyFraction: Float) -> Unit,
    onExit: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.06f))
            .pointerInput(Unit) {
                var basisLogged = false
                detectDragGestures { change, dragAmount ->
                    // 以 GL surface 尺寸为基准换算，与命中框/投影乘的是同一个数。
                    // 用覆盖层自己的 size 会在两者不等时让框与画面分速——症状就是"不跟手"。
                    val surface = Live2dDelegate.getInstance().surfaceSize() ?: return@detectDragGestures
                    if (!basisLogged) {
                        basisLogged = true
                        android.util.Log.i(
                            "PetAdjust",
                            "拖动基准换算：覆盖层 ${size.width}x${size.height} / GL surface ${surface.first}x${surface.second}" +
                                if (size.width == surface.first && size.height == surface.second) "（一致）" else "（不一致）"
                        )
                    }
                    change.consume()
                    onDragBy(dragAmount.x / surface.first, dragAmount.y / surface.second)
                }
            }
    ) {
        Surface(
            shape = CircleShape,
            color = MaterialTheme.colorScheme.errorContainer,
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .safeDrawingPadding()
                .padding(20.dp)
        ) {
            Text(
                text = "✕",
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.onErrorContainer,
                modifier = Modifier
                    .padding(14.dp)
                    .pointerInput(Unit) {
                        detectTapGestures { onExit() }
                    }
            )
        }
    }
}
