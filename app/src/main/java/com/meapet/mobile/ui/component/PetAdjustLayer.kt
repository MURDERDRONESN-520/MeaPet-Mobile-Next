package com.meapet.mobile.ui.component

import androidx.compose.foundation.background
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.gestures.detectTransformGestures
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import com.meapet.mobile.live2d.Live2dDelegate

/**
 * 主界面的调位态：拖动形象摆位置，双指捏合改大小。
 *
 * 两段式（用户 2026-11-07 定）：进界面只是**预备态**，手势不生效；
 * **长按 Live2D**（落点在命中框内）才激活，此后拖捏像以前一样。
 * 覆盖层里长按的命中框读的就是 [Live2dDelegate.hitRect]——命中判定用的同一个函数，
 * 这里不另算一份，否则又造出第二个真值。
 *
 * 形状按用户 2026-11-02 定的那三条——进入后输入框与右上角三点**让位**，
 * 只留右下角一个 ❎，**返回键等价于一次 ❎**（调用方去接）。
 * 于是这里没有"取消"：激活态的 ❎ 是提交，预备态的 ❎ 是退出；
 * 误拖会保留，所以复位另放在设置页里（不依赖形象本身，见 PetFormSettings）。
 *
 * 这一层必须盖在消息列表**之上并消费手势**：藏掉输入框与三点并不等于列表不再吃手势，
 * 那个滚动容器还占满整屏，不消费的话拖一次形象 = 顺带滚一次聊天。
 * 遮罩保持几乎透明，因为摆位要参照的就是气泡与输入框压不压得住形象。
 *
 * 缩放只做**倍数**，不做"以捏合质心为锚"：`place()` 与 `clipAffine()` 都把缩放锚在
 * 底边中心（脚不漂），换锚点要两边同时重推；两指中心本身的平移已经能把手挪到位。
 */
@Composable
fun PetAdjustLayer(
    armed: Boolean,
    onArm: () -> Unit,
    onDragBy: (dxFraction: Float, dyFraction: Float) -> Unit,
    onScaleBy: (factor: Float) -> Unit,
    onExit: () -> Unit,
    modifier: Modifier = Modifier,
) {
    // 手势检测只装在这层内底 Box 上，❎/提示文字是它**上面**的兄弟节点——
    // detectTapGestures 是」按下即接管「的形状：装在外容器会把垫在下层的 ❎ 挡死
    // （旧版 detectTransformGestures 只在真拖动时才消费，没这个毛病）。
    Box(modifier) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.06f))
                // 长按激活只在预备态装；激活态换回拖捏。key 换挡会重装检测器，
                // 正好在态切换处断掉旧手势序列，不会把一次长按又当拖动收尾。
                .pointerInput(armed) {
                    if (!armed) {
                        detectTapGestures(
                            onLongPress = { offset ->
                                val r = Live2dDelegate.getInstance().hitRect() ?: return@detectTapGestures
                                if (offset.x >= r.left && offset.x <= r.right &&
                                    offset.y >= r.top && offset.y <= r.bottom
                                ) onArm()
                            }
                        )
                    } else {
                        detectTransformGestures { _, pan, zoom, _ ->
                            // 以 GL surface 尺寸为基准换算，与命中框/投影乘的是同一个数。
                            // 用覆盖层自己的 size 会在两者不等时让框与画面分速——症状就是"不跟手"。
                            val surface = Live2dDelegate.getInstance().surfaceSize() ?: return@detectTransformGestures
                            if (pan != Offset.Zero) {
                                onDragBy(pan.x / surface.first, pan.y / surface.second)
                            }
                            // 单指时 zoom 恒为 1f，不放过去，免得每帧白推一次摆位。
                            if (zoom != 1f) onScaleBy(zoom)
                        }
                    }
                }
        )
        if (!armed) {
            // 预备态的唯一说明文字：这里说清下一步怎么走，免得用户以为点了没反应
            Text(
                text = "长按形象开始调节",
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.align(Alignment.Center)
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
                    // 必须自写 Initial-pass 点击，不能用 detectTapGestures：
                    // 激活态底层的 detectTransformGestures 会消费这一指针序列，
                    // 上层 tap 检测见"被消费"即取消——症状就是激活态 ❎ 点不动。
                    // Initial pass 先于底层手势跑；不能用 awaitEachGesture 包——
                    // 它自己先在 Main pass 吞掉 DOWN，块里再等 Initial 就只剩 UP 了。
                    .pointerInput(Unit) {
                        awaitPointerEventScope {
                            while (true) {
                                val downEvt = awaitPointerEvent(PointerEventPass.Initial)
                                val down = downEvt.changes
                                    .firstOrNull { it.pressed && !it.previousPressed }
                                    ?: continue
                                var tapped = false
                                while (true) {
                                    val evt = awaitPointerEvent(PointerEventPass.Initial)
                                    val c = evt.changes.firstOrNull { it.id == down.id }
                                    if (c == null) break
                                    if (c.isConsumed) break
                                    if (!c.pressed) { tapped = true; break }
                                    val dx = c.position.x - down.position.x
                                    val dy = c.position.y - down.position.y
                                    val slop = viewConfiguration.touchSlop
                                    if (dx * dx + dy * dy > slop * slop) break
                                }
                                if (tapped) onExit()
                            }
                        }
                    }
            )
        }
    }
}
