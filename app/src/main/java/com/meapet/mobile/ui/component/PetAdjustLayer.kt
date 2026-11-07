package com.meapet.mobile.ui.component

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import com.meapet.mobile.R
import com.meapet.mobile.live2d.Live2dDelegate
import com.meapet.mobile.widget.WidgetCatalog
import com.meapet.mobile.widget.WidgetPlacement
import com.meapet.mobile.widget.hitWidget

/**
 * 主界面的调位界面：两段式 + 多目标持有（用户 2026-11-07 / 2026-11-08 定）。
 *
 * 进界面是**预备态**：拖捏不生效；**长按 Live2D 或某个组件**才持有它——
 * 持有 Live2D 时 T 字浮出作信号（命中框与绘制同一真值），持有组件时它描边高亮。
 * 同一时刻只有一个持有目标；拖拽/捏合的增量按持有目标分发。
 *
 * 右下角按钮行：❎ 永远在（持有=放下提交，没持有=退出主界面）；
 * **垃圾桶只在持有组件时出现**于 ❎ 左侧，点一下立即删除该组件
 * （人 2026-11-08 裁：垃圾桶=确认本身，不走弹窗）。
 *
 * 底部**抽屉**：把手上划展开未添加的组件列表，点选加到默认位并收起
 * （RAM/抽屉式桌面那种，池项 home-screen-widgets 的「抽屉」条目）。
 *
 * 两个按钮都必须用 **Initial-pass 自写点击**（[Modifier.tapOnInitialPass]）：
 * 激活态底层 detectTransformGestures 在 Main pass 消费指针序列，
 * 普通 detectTapGestures 的 tap 会被取消——症状就是叉点不动（步一装机实证两轮）。
 */
@Composable
fun PetAdjustLayer(
    armed: Boolean,
    heldWidgetId: String?,
    widgets: List<WidgetPlacement>,
    onArm: () -> Unit,
    onHoldWidget: (String) -> Unit,
    onAddWidget: (String) -> Unit,
    onDragBy: (dxFraction: Float, dyFraction: Float) -> Unit,
    onScaleBy: (factor: Float) -> Unit,
    onDragWidget: (id: String, dxFraction: Float, dyFraction: Float) -> Unit,
    onZoomWidget: (id: String, factor: Float) -> Unit,
    onFork: () -> Unit,
    onRemoveHeld: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val held = armed || heldWidgetId != null
    // 长按命中读最新组件表（抽屉刚加的组件要立刻可抓）；pointerInput 不会自己重读。
    val currentWidgets by rememberUpdatedState(widgets)
    // 持有目标进 key：切换目标时重装检测器，断掉旧手势序列。
    val holdKey = if (armed) "pet" else heldWidgetId ?: "none"
    var drawerOpen by remember { mutableStateOf(false) }

    Box(modifier) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.06f))
                .pointerInput(holdKey) {
                    if (!held) {
                        detectTapGestures(
                            onLongPress = { pos ->
                                // 命中顺序=绘制层级：先组件（后画的在上），后 Live2D。
                                val id = hitWidget(
                                    currentWidgets, pos.x, pos.y,
                                    size.width.toFloat(), size.height.toFloat(), density
                                )
                                if (id != null) {
                                    onHoldWidget(id)
                                } else {
                                    val r = Live2dDelegate.getInstance().hitRect()
                                    if (r != null &&
                                        pos.x >= r.left && pos.x <= r.right &&
                                        pos.y >= r.top && pos.y <= r.bottom
                                    ) onArm()
                                }
                            }
                        )
                    } else {
                        detectTransformGestures { _, pan, zoom, _ ->
                            // 以 GL surface 尺寸为基准换算，与命中框/投影乘的是同一个数。
                            // 用覆盖层自己的 size 会在两者不等时让框与画面分速——症状就是"不跟手"。
                            val surface = Live2dDelegate.getInstance().surfaceSize() ?: return@detectTransformGestures
                            val dx = pan.x / surface.first
                            val dy = pan.y / surface.second
                            val wid = heldWidgetId
                            if (wid != null) {
                                if (pan != Offset.Zero) onDragWidget(wid, dx, dy)
                                if (zoom != 1f) onZoomWidget(wid, zoom)
                            } else {
                                if (pan != Offset.Zero) onDragBy(dx, dy)
                                // 单指时 zoom 恒为 1f，不放过去，免得每帧白推一次摆位。
                                if (zoom != 1f) onScaleBy(zoom)
                            }
                        }
                    }
                }
        )

        if (!held) {
            // 预备态的唯一说明文字：说清下一步怎么走，免得用户以为点了没反应
            Text(
                text = "长按形象或组件开始调节",
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.align(Alignment.Center)
            )
        }

        // ── 底部抽屉：把手上划展开，点选添加；下划或点条目收起 ──
        Column(modifier = Modifier.align(Alignment.BottomCenter)) {
            val available = remember(widgets) {
                WidgetCatalog.ENTRIES.filter { e -> widgets.none { it.id == e.id } }
            }
            AnimatedVisibility(visible = drawerOpen) {
                Surface(
                    shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.95f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(horizontal = 20.dp, vertical = 16.dp)) {
                        Text("添加组件", style = MaterialTheme.typography.labelLarge)
                        if (available.isEmpty()) {
                            Text(
                                "都已摆上",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(top = 8.dp),
                            )
                        } else {
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                                modifier = Modifier.padding(top = 12.dp)
                            ) {
                                for (e in available) {
                                    Surface(
                                        shape = CircleShape,
                                        color = MaterialTheme.colorScheme.surface,
                                        modifier = Modifier.clickable {
                                            onAddWidget(e.id)
                                            drawerOpen = false
                                        }
                                    ) {
                                        Text(
                                            e.label,
                                            style = MaterialTheme.typography.bodyMedium,
                                            modifier = Modifier.padding(horizontal = 20.dp, vertical = 10.dp),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
            // 把手条：通宽 44dp 高的命中区（视觉仍是居中小药丸）。
            // 先前 14dp 小药丸+两个 pointerInput（tap 与拖各自等序列）的结果是
            // "上划唤不出、只能点"（人 2026-11-08 报）——合并成单一手势：
            // 位移过阈判方向（上=开、下=关），没过阈按抬起算点按=切换。
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(44.dp)
                    .pointerInput(Unit) {
                        awaitPointerEventScope {
                            while (true) {
                                val downEvt = awaitPointerEvent(PointerEventPass.Main)
                                val down = downEvt.changes.firstOrNull { it.pressed && !it.previousPressed }
                                    ?: continue
                                var dyTotal = 0f
                                var lastY = down.position.y
                                var decided = false
                                while (true) {
                                    val evt = awaitPointerEvent(PointerEventPass.Main)
                                    val c = evt.changes.firstOrNull { it.id == down.id }
                                    if (c == null || !c.pressed) break
                                    dyTotal += c.position.y - lastY
                                    lastY = c.position.y
                                    if (!decided && kotlin.math.abs(dyTotal) > viewConfiguration.touchSlop * 2) {
                                        decided = true
                                        drawerOpen = dyTotal < 0f
                                    }
                                    c.consume()
                                }
                                if (!decided) drawerOpen = !drawerOpen
                            }
                        }
                    },
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    modifier = Modifier
                        .size(width = 64.dp, height = 14.dp)
                        .background(
                            MaterialTheme.colorScheme.onSurface.copy(alpha = 0.25f),
                            RoundedCornerShape(7.dp),
                        )
                )
            }
        }

        // ── 右下按钮行：垃圾桶（仅持有组件时）+ ❎ ──
        Row(
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .safeDrawingPadding()
                .padding(20.dp),
        ) {
            if (heldWidgetId != null) {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.errorContainer,
                    modifier = Modifier.tapOnInitialPass(onRemoveHeld)
                ) {
                    Image(
                        painter = painterResource(R.drawable.ic_ash_bin),
                        contentDescription = "删除组件",
                        modifier = Modifier
                            .padding(16.dp)
                            .size(22.dp),
                    )
                }
            }
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.errorContainer,
                modifier = Modifier.tapOnInitialPass(onFork)
            ) {
                Text(
                    text = "✕",
                    style = MaterialTheme.typography.headlineSmall,
                    color = MaterialTheme.colorScheme.onErrorContainer,
                    modifier = Modifier.padding(14.dp)
                )
            }
        }
    }
}

/**
 * Initial-pass 自写点击：先于底层一切手势看到事件，slop 内按下抬起即触发。
 *
 * 不能用 detectTapGestures——激活态底层 detectTransformGestures 会消费这一指针序列，
 * 上层 tap 检测见"被消费"即取消（步一装机两轮实证）。
 * 不消费事件本身：放下/删除后底层该收到什么序列还收什么，别造副作用。
 */
private fun Modifier.tapOnInitialPass(onTap: () -> Unit): Modifier = pointerInput(Unit) {
    awaitPointerEventScope {
        while (true) {
            val downEvt = awaitPointerEvent(PointerEventPass.Initial)
            val down = downEvt.changes.firstOrNull { it.pressed && !it.previousPressed }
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
            if (tapped) onTap()
        }
    }
}
