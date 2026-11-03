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
    /** 当前是 Live2D 形象：摆位暂时只接了 PNG，拖动不会让画面动，得说清楚。 */
    placementNotApplied: Boolean = false,
) {
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.06f))
            .pointerInput(Unit) {
                detectDragGestures { change, dragAmount ->
                    if (size.width <= 0 || size.height <= 0) return@detectDragGestures
                    change.consume()
                    // 报的是**屏幕比例**增量，与持久化的量纲一致
                    onDragBy(dragAmount.x / size.width, dragAmount.y / size.height)
                }
            }
    ) {
        if (placementNotApplied) {
            Text(
                text = "这套形象是 Live2D，摆位还没接到它的投影上——拖动会改命中框，画面暂时不动。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .safeDrawingPadding()
                    .padding(16.dp)
            )
        }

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
