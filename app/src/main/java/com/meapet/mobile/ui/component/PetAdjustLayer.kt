package com.meapet.mobile.ui.component

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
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
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.meapet.mobile.R
import com.meapet.mobile.live2d.Live2dDelegate
import com.meapet.mobile.widget.WidgetContent
import com.meapet.mobile.widget.WidgetPlacement
import com.meapet.mobile.widget.hitWidget
import com.meapet.mobile.widget.previewScaleFor
import com.meapet.mobile.widget.shelfRows
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.abs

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
 * **全屏货架抽屉**（人 2026-11-08 改全屏；人裁 2026-11-09 改革为货架）：预备态**任意位置上划**唤出
 * （灰条已砍，原位只留 ic_up 视觉提示）；抽屉盖满全屏、**竖向可滚**，
 * 内容按类目成**行**（时钟/日历/天气/小游戏/地点），**每行横排且横向可滚、一行只占一行高度**；
 * 内容到顶后**竖向主导的下划**才收起（横滑行的垂直抖动分量不许误杀行内横滚——只收 y 分量）。
 * 变体在行里**原形态展示**（与画布共用 WidgetContent，预览只按槽高缩放、命中盒不缩），
 * **长按拿起**=加到手指处+持有+收起，同一根手指由根层 Initial-pass 接力拖拽（无缝，不抬指）；
 * 点按空出，为后续个性化铺路。持有态上划仍归拖拽，不唤抽屉。
 *
 * 两个按钮都必须用 **Initial-pass 自写点击**（[Modifier.tapOnInitialPass]）：
 * 激活态底层 detectTransformGestures 在 Main pass 消费指针序列，
 * 普通 detectTapGestures 的 tap 会被取消——症状就是叉点不动（步一装机实证两轮）。
 */
@Composable
fun PetAdjustLayer(
    armed: Boolean,
    heldWidgetKey: String?,
    widgets: List<WidgetPlacement>,
    firstChatDate: Long,
    regionLabel: String? = null,
    weather: com.meapet.mobile.weather.WeatherSnapshot? = null,
    onArm: () -> Unit,
    onHoldWidget: (String) -> Unit,
    onAddWidget: (key: String, x: Float, y: Float) -> Unit,
    onDragBy: (dxFraction: Float, dyFraction: Float) -> Unit,
    onScaleBy: (factor: Float) -> Unit,
    onDragWidget: (key: String, dxFraction: Float, dyFraction: Float) -> Unit,
    onZoomWidget: (key: String, factor: Float) -> Unit,
    onFork: () -> Unit,
    onRemoveHeld: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val held = armed || heldWidgetKey != null
    // 长按命中读最新组件表（抽屉刚加的组件要立刻可抓）；pointerInput 不会自己重读。
    val currentWidgets by rememberUpdatedState(widgets)
    // 持有目标进 key：切换目标时重装检测器，断掉旧手势序列。
    val holdKey = if (armed) "pet" else heldWidgetKey ?: "none"
    var drawerOpen by remember { mutableStateOf(false) }
    // 拿起接力：抽屉长按命中后，同一根手指的后续位移由根层接力成拖拽（无缝，不抬指）。
    // 值=指针 id + 上一帧位置（根层本地坐标）；null=无接力。
    val pickup = remember { mutableStateOf<Pair<Long, Offset>?>(null) }
    var rootBounds by remember { mutableStateOf(Rect.Zero) }
    val currentHeldWidget by rememberUpdatedState(heldWidgetKey)
    val currentOnDragWidget by rememberUpdatedState(onDragWidget)

    // 抽屉开着时返回键先收抽屉；内层 BackHandler 优先于 ChatScreen 的调位分流。
    BackHandler(enabled = drawerOpen) { drawerOpen = false }

    Box(
        modifier
            .onGloballyPositioned { rootBounds = it.boundsInRoot() }
            .pointerInput(Unit) {
                // Initial pass 先于抽屉滚动与按钮看到事件：接力期间消费该指针，
                // 退场动画里的抽屉抢不走这根手指，抬起也不会误触叉。
                awaitPointerEventScope {
                    while (true) {
                        val evt = awaitPointerEvent(PointerEventPass.Initial)
                        val p = pickup.value ?: continue
                        val c = evt.changes.firstOrNull { it.id.value == p.first } ?: continue
                        if (!c.pressed) {
                            pickup.value = null
                            c.consume()
                            continue
                        }
                        val delta = c.position - p.second
                        pickup.value = p.first to c.position
                        val surface = Live2dDelegate.getInstance().surfaceSize()
                        val wid = currentHeldWidget
                        if (surface != null && wid != null && delta != Offset.Zero) {
                            currentOnDragWidget(wid, delta.x / surface.first, delta.y / surface.second)
                        }
                        c.consume()
                    }
                }
            }
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.06f))
                .pointerInput(holdKey) {
                    if (!held) {
                        // 预备态全屏手势单循环自裁：longPressTimeout 内不动=长按持有；
                        // 上划超 2×slop=唤抽屉；其余方向过 slop 只取消长按，什么都不做。
                        // 不叠 detectTapGestures+drag 两个检测器——pass 顺序仲裁太脆。
                        awaitPointerEventScope {
                            while (true) {
                                val downEvt = awaitPointerEvent(PointerEventPass.Main)
                                val down = downEvt.changes.firstOrNull { it.pressed && !it.previousPressed }
                                    ?: continue
                                var dyTotal = 0f
                                var lastY = down.position.y
                                var upSwiped = false
                                var movedPastSlop = false
                                val resolved = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                                    while (true) {
                                        val evt = awaitPointerEvent(PointerEventPass.Main)
                                        val c = evt.changes.firstOrNull { it.id == down.id } ?: break
                                        if (!c.pressed) break
                                        dyTotal += c.position.y - lastY
                                        lastY = c.position.y
                                        val slop = viewConfiguration.touchSlop
                                        if (dyTotal < -slop * 2) { upSwiped = true; break }
                                        val dx = c.position.x - down.position.x
                                        val dy = c.position.y - down.position.y
                                        if (dx * dx + dy * dy > slop * slop) {
                                            // 过 slop 即取消长按；但上划候选需要活到 2×slop 才开抽屉，
                                            // 只有净位移明显向上时才继续等，横/下/斜过 slop 直接落空。
                                            movedPastSlop = true
                                            if (dyTotal > -slop) break
                                        }
                                    }
                                }
                                if (resolved == null && !movedPastSlop) {
                                    // 命中顺序=绘制层级：先组件（后画的在上），后 Live2D。
                                    val pos = down.position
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
                                } else if (upSwiped) {
                                    drawerOpen = true
                                }
                            }
                        }
                    } else {
                        detectTransformGestures { _, pan, zoom, _ ->
                            // 以 GL surface 尺寸为基准换算，与命中框/投影乘的是同一个数。
                            // 用覆盖层自己的 size 会在两者不等时让框与画面分速——症状就是"不跟手"。
                            val surface = Live2dDelegate.getInstance().surfaceSize() ?: return@detectTransformGestures
                            val dx = pan.x / surface.first
                            val dy = pan.y / surface.second
                            val wid = heldWidgetKey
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
                text = stringResource(R.string.pet_adjust_hint_hold),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.align(Alignment.Center)
            )
            // 灰条原位的上划提示：纯视觉、无手势区（唤出检测在全屏），中心距屏底 22dp 同旧药丸。
            Icon(
                painter = painterResource(R.drawable.ic_up),
                contentDescription = stringResource(R.string.pet_adjust_cd_swipe_up),
                tint = Color.Unspecified,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 17.dp)
                    .size(width = 30.dp, height = 10.dp),
            )
        }

        // ── 右下按钮行：垃圾桶（仅持有组件时）+ ❎ ──
        Row(
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .safeDrawingPadding()
                .padding(20.dp),
        ) {
            if (heldWidgetKey != null) {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.errorContainer,
                    modifier = Modifier.tapOnInitialPass(onRemoveHeld)
                ) {
                    Image(
                        painter = painterResource(R.drawable.ic_menu_clear),
                        contentDescription = stringResource(R.string.pet_adjust_cd_delete_widget),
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

        // ── 全屏货架抽屉（最后画，盖住按钮行）：上划唤出，到顶竖划收起，行内横滚仅长按拿起 ──
        AnimatedVisibility(
            visible = drawerOpen,
            enter = slideInVertically(initialOffsetY = { it }),
            exit = slideOutVertically(targetOffsetY = { it }),
        ) {
            val rows = remember(widgets) { shelfRows(widgets) }
            val scrollState = rememberScrollState()
            // 收起闸：内容已在顶 + **竖向主导**的下划（含滚到顶后顺势继续的那一段）。
            // 连接挂在滚动容器外层，preScroll 先于内容消费——到顶前下划先滚内容，到顶即收。
            // 只认 UserInput：fling 冲顶不算下划。
            // 轴主导判据（人裁 2026-11-09 货架改革）：横滑行必带垂直抖动，
            // 只收 y 分量、dx 原样留给行内横滚，否则横滑到顶会把抽屉误杀。
            val dismissScroll = remember {
                object : NestedScrollConnection {
                    override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                        if (source == NestedScrollSource.UserInput && available.y > 0f &&
                            abs(available.y) >= abs(available.x) && scrollState.value == 0
                        ) {
                            drawerOpen = false
                            return Offset(0f, available.y)
                        }
                        return Offset.Zero
                    }
                }
            }
            Surface(
                color = MaterialTheme.colorScheme.surface,
                modifier = Modifier.fillMaxSize(),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .nestedScroll(dismissScroll)
                        .verticalScroll(scrollState)
                        .safeDrawingPadding()
                        .padding(horizontal = 20.dp, vertical = 16.dp),
                ) {
                    Text(stringResource(R.string.pet_adjust_add_widgets), style = MaterialTheme.typography.labelLarge)
                    Text(
                        stringResource(R.string.pet_adjust_shelf_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                    if (rows.isEmpty()) {
                        Text(
                            stringResource(R.string.pet_adjust_shelf_empty),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 8.dp),
                        )
                    } else {
                        for (row in rows) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(top = 16.dp),
                            ) {
                                Text(
                                    text = stringResource(row.category.label),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Spacer(Modifier.height(6.dp))
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .horizontalScroll(rememberScrollState()),
                                ) {
                                    for (v in row.items) {
                                        // 预览只按槽高缩（宽在横滚行里免费）；外层命中盒=视觉尺寸、
                                        // 不带 layer 变换——拿起落点公式（boundsInRoot+down）只有一份真值。
                                        val s = previewScaleFor(v, SHELF_PREVIEW_CONTENT_DP)
                                        var boundsInRoot by remember(v.key) { mutableStateOf(Rect.Zero) }
                                        Box(
                                            modifier = Modifier
                                                .size(width = (v.baseWidthDp * s).dp, height = (v.baseHeightDp * s).dp)
                                                .onGloballyPositioned { boundsInRoot = it.boundsInRoot() }
                                                .pointerInput(v.key) {
                                                    // 仅长按拿起；移动/被滚动消费/提前抬起都落空（点按空出铺路个性化）。
                                                    awaitPointerEventScope {
                                                        while (true) {
                                                            val downEvt = awaitPointerEvent(PointerEventPass.Main)
                                                            val down = downEvt.changes.firstOrNull { it.pressed && !it.previousPressed }
                                                                ?: continue
                                                            var cancelled = false
                                                            val resolved = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                                                                while (true) {
                                                                    val evt = awaitPointerEvent(PointerEventPass.Main)
                                                                    val c = evt.changes.firstOrNull { it.id == down.id }
                                                                    if (c == null || c.isConsumed || !c.pressed) { cancelled = true; break }
                                                                    val d = c.position - down.position
                                                                    val slop = viewConfiguration.touchSlop
                                                                    if (d.x * d.x + d.y * d.y > slop * slop) { cancelled = true; break }
                                                                }
                                                            }
                                                            if (resolved == null && !cancelled) {
                                                                // 拿起：组件中心放到手指处并持有，同一手指交棒根层接力。
                                                                val center = boundsInRoot.topLeft + down.position - rootBounds.topLeft
                                                                onAddWidget(v.key, center.x / rootBounds.width, center.y / rootBounds.height)
                                                                pickup.value = down.id.value to center
                                                                drawerOpen = false
                                                                break
                                                            }
                                                        }
                                                    }
                                                },
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .requiredSize(width = v.baseWidthDp.dp, height = v.baseHeightDp.dp)
                                                    .graphicsLayer {
                                                        scaleX = s
                                                        scaleY = s
                                                        transformOrigin = TransformOrigin(0f, 0f)
                                                    },
                                            ) {
                                                WidgetContent(
                                                    v.id,
                                                    v.style,
                                                    firstChatDate,
                                                    held = false,
                                                    regionLabel = regionLabel,
                                                    weather = weather,
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** 货架行预览的内容槽高（dp）：行只占一行高，比槽高的变体等比缩进。 */
private const val SHELF_PREVIEW_CONTENT_DP = 96f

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
