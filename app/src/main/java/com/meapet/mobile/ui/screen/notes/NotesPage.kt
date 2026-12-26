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

@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.meapet.mobile.ui.screen.notes

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.offset
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.ui.platform.LocalContext
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.meapet.mobile.notes.NoteCalendar
import com.meapet.mobile.notes.NoteItem
import com.meapet.mobile.viewmodel.NotesViewModel
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId

/**
 * 记事本页（notes-todo「给人看的」）——尽可能复刻小米日历扁平化设计：
 * 上是日历4档（整月 / 月+列表 / 缩月+列表 / 周+列表），下是当天待办列表（两种完成状态混排）。
 *
 * 四档交互（人裁）：**上划手势连续进阶**（档1→2→3→4），不是按钮切换。
 * 档2/3 的视觉区分 = **左上角大字年月的位置**：档1、2 同位置（靠下、字大），
 * 档3、4 更靠左上（字略小）——这是复刻的关键锚点，不是日期格大小。
 */
@Composable
fun NotesPage(vm: NotesViewModel, onBack: () -> Unit, modifier: Modifier = Modifier) {
    val notes by vm.notes.collectAsState()
    var selected by remember { mutableStateOf(LocalDate.now()) }
    var showSearch by remember { mutableStateOf(false) }
    var threeDay by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<NoteItem?>(null) }
    var creating by remember { mutableStateOf(false) }
    val density = LocalDensity.current
    val coroutineScope = rememberCoroutineScope()
    var dragAccumX by remember { mutableStateOf(0f) } // 水平累计（切天/切月）

    // 浅灰底：白色日历卡与列表卡在灰色背景上凸显（小米日历的分层视觉）
    BoxWithConstraints(modifier.fillMaxSize().background(Color(0xFFF2F2F5))) {
        // 四档对应的日历区高度（占可用高度的比例）；档1=全屏，档4=周条。
        val stops = listOf(1f, 0.62f, 0.44f, 0.24f)
        // calFrac: 日历区高度比例。Animatable 承载——拖拽 snapTo 跟手、松手 animateTo 平滑吸附。
        val calAnim = remember { Animatable(stops[0]) }
        val calFrac by calAnim.asState()
        // 三日视图的水平偏移（单位=天，1:1 跟手，松手吸附整数日）
        val dayAnim = remember { Animatable(0f) }
        val dayOffset by dayAnim.asState()
        // 日历切月偏移（单位=月，1:1 跟手，松手吸附整数月）
        val monthAnim = remember { Animatable(0f) }
        val monthOffset by monthAnim.asState()
        // 基准月：渲染它的 -1/0/+1 三个月**固定不变**；动画只平移不重建，动画结束才切换基准月
        var baseMonth by remember { mutableStateOf(YearMonth.from(selected)) }
        val maxH = maxHeight
        val viewportW = maxWidth // 顶层取出，避免内层 lambda 中 BoxWithConstraintsScope.maxWidth 被遮蔽
        // 一列日期的宽度（视口减去左侧小时刻度 48dp，均分 3 列）
        val dayWidth = (viewportW - 48.dp) / 3f

        // 当前档位 = 离 calFrac 最近的 stop（仅用于形态：周视图/是否显示列表）
        val tier = stops.indices.minByOrNull { kotlin.math.abs(stops[it] - calFrac) } ?: 0
        // 日历内容区最大高度 = 可用高度扣除底部 tab 与拖拽 handle；各档按 calFrac 取其中一段。
        // 日历行距据此在 CalendarCanvas 内**测量屏幕动态计算**，让内容恰好填满对应显示区。
        val topBarH = 64.dp // TopAppBar 默认高度，与其他界面顶栏一致
        val tabH = 48.dp
        val handleH = 20.dp
        val calMaxH = maxH - topBarH - tabH - handleH
        val calHeight = calMaxH * calFrac

        Column(Modifier.fillMaxSize()
            // 检测区=整个屏幕。垂直=分界1:1跟手（松手吸附）；水平=切天(三日视图)/切月(日历视图)。
            .pointerInput(Unit) {
                var horizontalConsumed = false
                var verticalDragged = false // 本次手势是否真正垂直拖动过（决定是否要吸附 calFrac）
                detectDragGestures(
                    onDragStart = { horizontalConsumed = false; dragAccumX = 0f; verticalDragged = false },
                    onDragEnd = {
                        if (threeDay) {
                            // 三日：按手指拖曳距离判定（offset×列宽=累计拖曳Dp），超48dp切一天；
                            // 支持连续多天时取累计天数（如拖 150dp≈2 列则切 2 天）
                            val dd = dayAnim.value
                            val dragged = dayWidth * kotlin.math.abs(dd)
                            val snap = if (dragged >= 48.dp) {
                                val daysMoved = (dragged / dayWidth).toInt().coerceAtLeast(1)
                                (if (dd > 0) 1 else -1) * daysMoved
                            } else 0
                            coroutineScope.launch { dayAnim.snapTo(snap.toFloat()) }
                        } else {
                            // 日历：垂直吸附最近档 + 水平吸附整数月
                            val snapTier = stops.indices.minByOrNull { kotlin.math.abs(stops[it] - calFrac) } ?: 0
                            // 切月阈值看手指拖曳距离（offset×视口宽 = 累计拖曳Dp）；日历阈值单独更低（24dp），轻扫即切
                            val md = monthAnim.value
                            val snapMonth = if (viewportW * kotlin.math.abs(md) >= 12.dp) (if (md > 0) 1f else -1f) else 0f
                            coroutineScope.launch {
                                // 只有真正垂直拖动过才吸附 calFrac；纯水平切月时 calFrac 未变，
                                // 若仍 animateTo(spring) 会多帧重组整个页面（含3个月历）→ 卡一下
                                if (verticalDragged) calAnim.animateTo(stops[snapTier], spring())
                                // 月吸附 = 单纯平移：基准月固定，animateTo 只改 translationX，不重建月历内容。
                                monthAnim.animateTo(snapMonth, spring())
                                // 动画结束后切换基准月并归零：视觉位置不变（月内容整体平移一个基准月），
                                // 只一次性重组，视觉连续不卡。
                                if (snapMonth != 0f) {
                                    baseMonth = baseMonth.plusMonths(snapMonth.toLong())
                                    selected = baseMonth.atDay(1)
                                    monthAnim.snapTo(0f)
                                }
                            }
                        }
                        dragAccumX = 0f
                    },
                    onDrag = { change, dragAmount ->
                        val (dx, dy) = dragAmount
                        if (kotlin.math.abs(dx) > kotlin.math.abs(dy)) {
                            if (threeDay) {
                                // 三日：1:1 跟手滚动（dx 直接换算成天，无倍率）
                                with(density) {
                                    // 手指右滑 → 表格右移（同向跟手）；xShift = dayWidth*-(2+offset)，故 offset 取 -dx
                                    val deltaDays = -dx.toDp() / dayWidth
                                    coroutineScope.launch { dayAnim.snapTo(dayAnim.value + deltaDays) }
                                }
                            } else {
                                // 日历：1:1 跟手切月（dx 直接换算成月偏移，无倍率/阈值）
                                with(density) {
                                    val deltaMonths = -dx.toDp() / viewportW
                                    coroutineScope.launch { monthAnim.snapTo(monthAnim.value + deltaMonths) }
                                }
                            }
                        } else if (!threeDay) {
                            // 垂直：1:1 跟手改分界（无倍率）
                            verticalDragged = true
                            with(density) {
                                val delta = dy.toDp() / calMaxH
                                coroutineScope.launch { calAnim.snapTo((calAnim.value + delta).coerceIn(stops.last(), stops.first())) }
                            }
                        }
                    },
                )
            }) {
            // 固定顶栏：与其他界面同为 MD3 TopAppBar（箭头/放大镜同一高度、统一内边距）。
            // 标题透明，不套在日历的 graphicsLayer 里，故不随档位缩放/平移。
            TopAppBar(
                title = {},
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
                actions = {
                    IconButton(onClick = { showSearch = true }) {
                        Icon(Icons.Filled.Search, contentDescription = "搜索")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent),
            )
            if (threeDay) {
                ThreeDayView(selected = selected, notes = notes, dayOffset = dayOffset,
                    onSelect = { selected = it }, onNoteClick = { editing = it },
                    modifier = Modifier.fillMaxWidth().weight(1f))
            } else {
                // 日历区：独立白色圆角卡片（小米日历形态），高度=手势驱动的 calHeight；
                // 左右切月 1:1 跟手；基准月固定渲染 -1/0/+1，动画只改平移不重建。
                val noteDays = notes.mapNotNull { n -> n.remindAt?.let { dateOf(it) } }.toSet()
                val monthWpx = with(density) { viewportW.toPx() }
                Column(
                    Modifier.fillMaxWidth().clip(MaterialTheme.shapes.large)
                        .background(MaterialTheme.colorScheme.surface)
                        .padding(horizontal = 4.dp, vertical = 4.dp)
                ) {
                    // 三个基准月全部预渲染：固定字号/格子/行高，拖动只靠 graphicsLayer 平移与遮罩，
                    // 不随 calFrac 改任何布局参数 → 文字不重排、不重建、不卡。
                    // 外层高度=calHeight 负责露出列表，内层固定 maxH + clip 裁掉溢出。
                    Box(Modifier.fillMaxWidth().height(calHeight).clip(RectangleShape)) {
                        (-1..1).forEach { i ->
                            CalendarCanvas(month = baseMonth.plusMonths(i.toLong()), selected = selected,
                                noteDays = noteDays, onSelect = { selected = it },
                                progress = { ((stops[0] - calAnim.value) / (stops[0] - stops.last())).coerceIn(0f, 1f) },
                                contentH = calMaxH,
                                modifier = Modifier
                                    .graphicsLayer { translationX = monthWpx * (i - monthOffset) }
                                    .width(viewportW).height(calMaxH).padding(horizontal = 8.dp))
                        }
                    }
                    // 日历卡底部的灰色拖拽提示条（小米的分界 handle）
                    Box(
                        Modifier.fillMaxWidth().height(20.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Box(Modifier.width(32.dp).height(4.dp).clip(RoundedCornerShape(2.dp))
                            .background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.3f)))
                    }
                }
                // 分界下方：档1（calFrac≈1）无列表，其余档显示当天待办
                if (tier > 0) {
                    Spacer(Modifier.height(10.dp)) // 日历卡与列表卡之间的灰色间隙
                    // widget-calendar-todo-popup：口径与 widget 弹窗共用同一纯函数，避免两处漂移。
                    val dayNotes = NoteCalendar.dayNotes(notes, selected)
                    NoteDayList(
                        notes = dayNotes,
                        modifier = Modifier.fillMaxWidth().weight(1f),
                        userScrollEnabled = false,
                        onToggle = { vm.toggleBool(it) },
                        onEdit = { editing = it },
                        onAdd = { creating = true },
                    )
                }
            }
            // 底部两 tab（日历 / 三日）
            Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceVariant), horizontalArrangement = Arrangement.SpaceEvenly) {
                TextButton(onClick = { threeDay = false }) { Text("日历") }
                TextButton(onClick = { threeDay = true }) { Text("三日") }
            }
        }
    }

    if (showSearch) SearchDialog(vm = vm, onDismiss = { showSearch = false })
    if (creating) NoteEditor(note = null, onCreate = { content, kind, remindAt, cat ->
        vm.create(content, kind, remindAt, cat); creating = false }, onDismiss = { creating = false })
    editing?.let { n -> NoteEditor(note = n, onUpdate = { vm.update(it) }, onDismiss = { editing = null }) }
}

private fun dateOf(millis: Long): LocalDate = Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault()).toLocalDate()

@Composable
private fun CalendarCanvas(
    month: YearMonth, selected: LocalDate, noteDays: Set<LocalDate>,
    onSelect: (LocalDate) -> Unit, progress: () -> Float,
    contentH: Dp, modifier: Modifier = Modifier
) {
    val density = LocalDensity.current
    val first = month.atDay(1)
    // 星期头是「日一二三四五六」（周日起），offset 必须用 %7（周日=0），
    // 否则日期会整体错位一格。
    val offset = first.dayOfWeek.value % 7
    val days = month.lengthOfMonth()
    val weeks = (offset + days + 6) / 7
    val selWeek = (selected.dayOfMonth + offset - 1) / 7
    // 每周从周日开始算起：第一行会显示上个月尾几天（如 11/29、11/30），最后一行显示下月头几天。
    val weekStart = first.minusDays(offset.toLong())

    // 固定几何：字号、格子、星期头全程不变，只靠平移/遮罩切换档位 → 文字不重排、不重建。
    val headerH = 26.dp
    val cellH = 44.dp
    // 标题区高度：档1 大字两行；档4 缩放后视觉高度 = 展开值 * 0.68，星期头上移补足差。
    val titleExpanded = 104f
    val titleCompact = 104f * 0.68f
    // 行步长（含格子+空白）由**屏幕实测高度**算出，让各档内容恰好填满对应显示区：
    // 档1 = contentH（满），档3 = contentH * 0.44（stops[2]）。
    val steps = (weeks - 1).coerceAtLeast(1)
    val stepExpanded = (contentH.value - titleExpanded - headerH.value - cellH.value) / steps
    val stepCompact = (contentH.value * 0.44f - titleCompact - headerH.value - cellH.value) / steps
    val stepDelta = stepCompact - stepExpanded
    val titleDelta = titleCompact - titleExpanded

    Box(modifier.fillMaxWidth().height(contentH)) {
        // 年月：从标题栏移出，字号固定，只在 graphicsLayer 里缩放/平移（绘制阶段读 State，不重组）。
        // 无背景 → 透明，不遮挡下面上移的星期头/日期行。
        Row(Modifier.fillMaxWidth().padding(start = 18.dp, top = 4.dp, end = 12.dp)
            .height(titleExpanded.dp)
            .graphicsLayer {
                val p13 = (progress() / 0.7368f).coerceIn(0f, 1f)
                val s = 1f - 0.32f * p13
                scaleX = s; scaleY = s
                translationX = with(density) { (-10f * p13).dp.toPx() }
                translationY = 0f
                transformOrigin = TransformOrigin(0f, 0f)
            }, verticalAlignment = Alignment.Top) {
            Text("${month.year}\n${month.monthValue}月",
                fontSize = 34.sp, lineHeight = 36.sp,
                color = MaterialTheme.colorScheme.onSurface)
        }
        // 星期头：随标题缩放上移（平移，字号不变）
        Row(Modifier.fillMaxWidth().height(headerH)
            .graphicsLayer {
                val p13 = (progress() / 0.7368f).coerceIn(0f, 1f)
                translationY = with(density) { (titleExpanded + titleDelta * p13).dp.toPx() }
            },
            horizontalArrangement = Arrangement.SpaceEvenly) {
            listOf("日", "一", "二", "三", "四", "五", "六").forEach {
                Text(it, style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f), textAlign = TextAlign.Center)
            }
        }
        // 每一周是独立预渲染图层：只平移 + alpha 遮罩，字号/格子固定。
        repeat(weeks) { w ->
            Row(Modifier.fillMaxWidth().height(cellH)
                .graphicsLayer {
                    val p = progress()
                    val p13 = (p / 0.7368f).coerceIn(0f, 1f)
                    val p34 = ((p - 0.7368f) / 0.2632f).coerceIn(0f, 1f)
                    // 行步长从 stepExpanded 连续压到 stepCompact；档4 再整体上移使选中周落到首行
                    val y = titleExpanded + headerH.value + w * stepExpanded
                    val dy = w * stepDelta * p13 + titleDelta * p13
                    val bring = -stepCompact * selWeek * p34
                    translationY = with(density) { (y + dy + bring).dp.toPx() }
                    // 档3→4：非选中周渐隐（遮罩），选中周保留
                    alpha = if (p34 <= 0f || w == selWeek) 1f else (1f - p34).coerceIn(0f, 1f)
                },
                horizontalArrangement = Arrangement.SpaceEvenly) {
                repeat(7) { d ->
                    // 整周 7 格全渲染，包括跨月的日期；跨月日期淡化，档4 联动遮罩再降透明度。
                    val date = weekStart.plusDays((w * 7 + d).toLong())
                    val inMonth = date.year == month.year && date.month == month.month
                    Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                        val isSel = date == selected
                        Column(horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center,
                            modifier = Modifier.size(44.dp)
                                .clip(MaterialTheme.shapes.medium)
                                .background(if (isSel) MaterialTheme.colorScheme.primary else Color.Transparent)
                                .clickable { onSelect(date) }
                                .graphicsLayer {
                                    val p34 = ((progress() - 0.7368f) / 0.2632f).coerceIn(0f, 1f)
                                    // 跨月日期：档1/2/3 完全透明（看不见）；档3→4 渐显；档4 完全可见。
                                    // 等效于「档1/2/3 遮罩不透明挡住字，档4 遮罩透明露出字」。
                                    alpha = if (inMonth) 1f else p34
                                }) {
                            Text("${date.dayOfMonth}", style = MaterialTheme.typography.bodyLarge,
                                color = if (isSel) MaterialTheme.colorScheme.onPrimary
                                else if (inMonth) MaterialTheme.colorScheme.onSurface
                                else MaterialTheme.colorScheme.onSurfaceVariant)
                            if (date in noteDays) {
                                Text("待办", style = MaterialTheme.typography.labelSmall,
                                    color = if (isSel) MaterialTheme.colorScheme.onPrimary else Color(0xFFFF9800))
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * 三日视图（小米日历「三日」tab）：视口铺满屏幕，3 列按**实测视口宽度**均分（onSizeChanged），
 * 不依赖 BoxWithConstraints.maxWidth（它会被外层布局约束缩小，导致列只占一部分、右侧露白）。
 * 左侧小时刻度叠加（不占列宽）。跟手偏移 = dayOffset 的小数部分，按需渲染 center-2..center+3。
 */
@Composable
private fun ThreeDayView(selected: LocalDate, notes: List<NoteItem>, dayOffset: Float,
    onSelect: (LocalDate) -> Unit, onNoteClick: (NoteItem) -> Unit, modifier: Modifier = Modifier) {
    val density = LocalDensity.current
    var viewportW by remember { mutableStateOf(0.dp) }
    // 「更多 N」弹窗：记下被点的日期+小时
    var moreDialog by remember { mutableStateOf<Pair<LocalDate, Int>?>(null) }
    val center = selected.plusDays(kotlin.math.round(dayOffset).toLong())
    val days = (-2..3).map { center.plusDays(it.toLong()) }
    val frac = dayOffset - kotlin.math.round(dayOffset)

    Column(modifier.fillMaxWidth()) {
        // 顶部三日横排（与网格共用实测列宽）
        Box(Modifier.fillMaxWidth().height(64.dp).clip(RectangleShape)
            .onSizeChanged { viewportW = with(density) { it.width.toDp() } }) {
            val colW = if (viewportW > 0.dp) viewportW / 3f else 0.dp
            val xShiftPx = with(density) { (colW * -(1f + frac)).toPx() }
            val colWpx = with(density) { colW.toPx() }
            Box(Modifier.fillMaxSize()) {
                days.forEachIndexed { i, d ->
                    val isSel = d == selected
                    Column(horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier.graphicsLayer { translationX = xShiftPx + colWpx * i }.width(colW)
                            .clip(MaterialTheme.shapes.medium)
                            .background(if (isSel) MaterialTheme.colorScheme.primary else Color.Transparent)
                            .clickable { onSelect(d) }.padding(8.dp)) {
                        Text(when (d.dayOfWeek.value) { 7 -> "日"; 1 -> "一"; 2 -> "二"; 3 -> "三"; 4 -> "四"; 5 -> "五"; else -> "六" },
                            style = MaterialTheme.typography.labelSmall)
                        Text("${d.dayOfMonth}", style = MaterialTheme.typography.titleLarge,
                            color = if (isSel) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface)
                    }
                }
            }
            // 遮挡层：与网格左侧小时刻度列同宽，盖住最左一列日期（与网格视觉一致）
            Box(Modifier.width(48.dp).fillMaxHeight().background(MaterialTheme.colorScheme.surface))
        }
        // 网格：视口全屏宽，3 列按实测宽均分；小时刻度叠加左侧（不占宽）
        Box(Modifier.fillMaxWidth().weight(1f).clip(RectangleShape)
            .onSizeChanged { viewportW = with(density) { it.width.toDp() } }) {
            val colW = if (viewportW > 0.dp) viewportW / 3f else 0.dp
            val xShiftPx = with(density) { (colW * -(1f + frac)).toPx() }
            val colWpx = with(density) { colW.toPx() }
            LazyColumn(Modifier.fillMaxSize()) {
                items((0..23).toList(), key = { it }) { hour ->
                    Box(Modifier.fillMaxWidth().height(48.dp)) {
                        days.forEachIndexed { i, d ->
                            val hourNotes = notes.filter { n ->
                                val nd = n.remindAt?.let { dateOf(it) }
                                nd == d && java.time.LocalTime.ofInstant(java.time.Instant.ofEpochMilli(n.remindAt!!), java.time.ZoneId.systemDefault()).hour == hour
                            }
                            Box(Modifier.graphicsLayer { translationX = xShiftPx + colWpx * i }.width(colW).height(48.dp)
                                .border(androidx.compose.foundation.BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant))) {
                                // 竖排显示最多 2 条；超出放不下「还有 N 条」文字，改用横过来的三点（⋯）按钮，
                                // 点击弹窗列出该时刻全部待办。Box 子节点会层叠，必须用 Column 包裹。
                                if (hourNotes.isNotEmpty()) {
                                    Column(Modifier.fillMaxSize()) {
                                        hourNotes.take(2).forEach { n ->
                                            Text(n.content, style = MaterialTheme.typography.labelSmall,
                                                color = Color(0xFFFF9800), maxLines = 1,
                                                modifier = Modifier.fillMaxWidth().background(Color(0xFFFFF3E0)).clickable { onNoteClick(n) }.padding(horizontal = 4.dp, vertical = 1.dp))
                                        }
                                        if (hourNotes.size > 2) {
                                            Row(Modifier.clickable { moreDialog = d to hour }.padding(horizontal = 4.dp),
                                                horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                                                repeat(3) {
                                                    Box(Modifier.size(4.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary))
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        // 小时刻度与网格同一个 LazyColumn 行里叠加（x=0、宽48dp、背景遮挡），
                        // 保证时间列与网格行严格对齐、同步滚动——记录能对应到正确时间。
                        Box(Modifier.width(48.dp).height(48.dp).background(MaterialTheme.colorScheme.surface),
                            contentAlignment = Alignment.CenterStart) {
                            Text("%02d:00".format(hour), style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(start = 4.dp))
                        }
                    }
                }
            }
        }
    }

    // 「更多 N」弹窗：列出该时刻全部待办
    moreDialog?.let { (d, hour) ->
        val hourNotes = notes.filter { n ->
            val nd = n.remindAt?.let { dateOf(it) }
            nd == d && java.time.LocalTime.ofInstant(java.time.Instant.ofEpochMilli(n.remindAt!!), java.time.ZoneId.systemDefault()).hour == hour
        }
        AlertDialog(onDismissRequest = { moreDialog = null },
            title = { Text("${d.monthValue}月${d.dayOfMonth}日 %02d:00".format(hour)) },
            text = {
                Column {
                    hourNotes.forEach { n ->
                        TextButton(onClick = { moreDialog = null; onNoteClick(n) }, modifier = Modifier.fillMaxWidth()) {
                            Text(n.content, modifier = Modifier.weight(1f))
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { moreDialog = null }) { Text("关闭") } })
    }
}

/**
 * 某天的待办列表（widget-calendar-todo-popup 抽出的共享组件）：
 * 记事本待办区与 widget 弹窗共用同一份 UI、空态文案与「记一条」按钮，避免两处漂移。
 * 回调全给 = 完整交互（勾选/编辑/回填/新建，人裁 2026-12-07「完全照抄」）；
 * 全 null = 只读预览（货架等场景）。所有编辑都在调用方的原地弹窗内完成，不跳页。
 */
@Composable
internal fun NoteDayList(
    notes: List<NoteItem>,
    modifier: Modifier = Modifier,
    userScrollEnabled: Boolean = true,
    onToggle: ((NoteItem) -> Unit)? = null,
    onEdit: ((NoteItem) -> Unit)? = null,
    onAdd: (() -> Unit)? = null,
) {
    if (notes.isEmpty()) {
        Text("当天暂无记事", style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.fillMaxWidth().padding(16.dp), textAlign = TextAlign.Center)
    }
    LazyColumn(
        modifier,
        userScrollEnabled = userScrollEnabled,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        items(notes, key = { it.id }) { n ->
            // 列表项动效（md3_animations_kotlin_guide 5.4）：记一条/删一条时平滑淡入淡出，
            // 其余条目顺带位移归位，不硬跳。key 已有，animateItem 能追踪身份。
            Box(Modifier.animateItem()) {
                NoteRow(
                    note = n,
                    onToggle = onToggle?.let { cb -> { cb(n) } },
                    onEdit = onEdit?.let { cb -> { cb(n) } },
                )
            }
        }
        if (onAdd != null) {
            item {
                Spacer(Modifier.height(8.dp))
                Button(onClick = onAdd, modifier = Modifier.fillMaxWidth()) { Text("记一条") }
            }
        }
    }
}

@Composable
internal fun NoteRow(
    note: NoteItem,
    onToggle: (() -> Unit)? = null,
    onEdit: (() -> Unit)? = null,
) {
    // 小米日历的列表项：独立白色圆角卡片（与日历卡分开）
    Row(Modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium)
        .background(MaterialTheme.colorScheme.surface)
        .then(if (onEdit != null) Modifier.clickable(onClick = onEdit) else Modifier)
        .padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
        // 两种类型都用 Checkbox，视觉一致；FILL 的勾选态 = 已回填，点它打开回填编辑。
        // 只读态（widget 弹窗）禁用勾选——不提供编辑入口。
        Checkbox(
            checked = note.isDone,
            onCheckedChange = if (note.kind == NoteItem.Kind.BOOLEAN) {
                onToggle?.let { cb -> { _: Boolean -> cb() } }
            } else {
                onEdit?.let { edit -> { _: Boolean -> edit() } }
            },
            enabled = onToggle != null || onEdit != null,
        )
        Column(Modifier.weight(1f)) {
            Text(note.content, style = MaterialTheme.typography.bodyMedium,
                color = if (note.isDone) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface)
            // 回填型：把"做了什么"作为副文本显示出来（否则完成内容看不到）
            if (note.kind == NoteItem.Kind.FILL && !note.filled.isNullOrBlank()) {
                Text("↳ ${note.filled}", style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            note.category?.let { Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        if (note.kind == NoteItem.Kind.FILL && !note.isDone && onEdit != null) {
            TextButton(onClick = onEdit) { Text("回填") }
        }
    }
}

/**
 * 语义路运行时故障 → 用户可见判语（sweep-http-status-kind / A8，人裁 2026-12-19「notes 页呈现、复用现成判语」）。
 *
 * 与聊天侧 `ChatService.knowledgeFaultMessage` 同一口径：fault.status 非空（端点明确回非 2xx）时按状态码取
 * 现成 `api_error_*` 映射（429 →「请求过于频繁，请稍后再试」），否则取 `fault.kind.baseMessageRes()`；
 * 有详情就拼 `api_error_exception_fmt`（「原因：…」），缺席不编。判语在此处组是因为只有这里握有 stringResource。
 * **档位缺席与真无命中不产生 fault，不会走到这里**（SemanticPath 三档语义）。
 */
internal fun semanticFaultMessage(
    fault: com.meapet.mobile.knowledge.SemanticSearchFault,
    text: (res: Int, args: Array<out Any?>) -> String,
): String {
    val (baseRes, baseArgs) = fault.status?.let { status ->
        com.meapet.mobile.client.exception.ApiException.baseMessageRes(status) to
            com.meapet.mobile.client.exception.ApiException.baseMessageArgs(status)
    } ?: (fault.kind.baseMessageRes() to emptyArray())
    val base = text(baseRes, baseArgs)
    val detail = fault.detail
    return if (detail.isNullOrBlank()) base else text(
        com.meapet.mobile.R.string.api_error_exception_fmt, arrayOf(base, detail),
    )
}

@Composable
private fun SearchDialog(vm: NotesViewModel, onDismiss: () -> Unit) {
    val context = LocalContext.current
    var query by remember { mutableStateOf("") }
    var hits by remember { mutableStateOf(emptyList<NoteItem>()) }
    var semanticHits by remember { mutableStateOf(emptyList<Pair<NoteItem, Float>>()) }
    var semanticFault by remember { mutableStateOf<com.meapet.mobile.knowledge.SemanticSearchFault?>(null) }
    androidx.compose.runtime.LaunchedEffect(query) {
        if (query.isBlank()) {
            hits = emptyList(); semanticHits = emptyList(); semanticFault = null
        } else {
            hits = vm.search(query).take(10)
            val result = vm.semanticSearchResult(query)
            semanticHits = result.hits.take(5) // 语义路不可用/无命中时为空
            semanticFault = result.fault // 运行时故障带因呈现；档位缺席/真无命中为 null
        }
    }
    AlertDialog(onDismissRequest = onDismiss, title = { Text("搜索记事") },
        text = {
            Column {
                OutlinedTextField(query, { query = it }, label = { Text("关键词 / 语义") }, modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(8.dp))
                if (semanticHits.isNotEmpty()) {
                    Text("语义命中", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                    semanticHits.forEach { (n, score) ->
                        Text("· ${n.content}（${"%.2f".format(score)}）", style = MaterialTheme.typography.bodySmall)
                    }
                    Spacer(Modifier.height(8.dp))
                }
                semanticFault?.let { fault ->
                    Text(
                        semanticFaultMessage(fault) { res, args -> context.getString(res, *args) },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                    Spacer(Modifier.height(8.dp))
                }
                hits.forEach { Text("· ${it.content}", style = MaterialTheme.typography.bodySmall) }
            }
        }, confirmButton = { TextButton(onClick = onDismiss) { Text("关闭") } })
}

@Composable
internal fun NoteEditor(note: NoteItem?, onCreate: (String, NoteItem.Kind, Long?, String?) -> Unit = { _, _, _, _ -> },
    onUpdate: (NoteItem) -> Unit = {}, onDismiss: () -> Unit) {
    var content by remember { mutableStateOf(note?.content ?: "") }
    var kind by remember { mutableStateOf(note?.kind ?: NoteItem.Kind.BOOLEAN) }
    var filled by remember { mutableStateOf(note?.filled ?: "") }
    var remindAt by remember { mutableStateOf(note?.remindAt) }
    var category by remember { mutableStateOf(note?.category ?: "") }
    var showDatePicker by remember { mutableStateOf(false) }
    var showTimePicker by remember { mutableStateOf(false) }
    val zone = java.time.ZoneId.systemDefault()
    val dateState = androidx.compose.material3.rememberDatePickerState(initialSelectedDateMillis = remindAt)
    val timeState = androidx.compose.material3.rememberTimePickerState(
        initialHour = remindAt?.let { java.time.LocalDateTime.ofInstant(java.time.Instant.ofEpochMilli(it), zone).hour } ?: 9,
        initialMinute = remindAt?.let { java.time.LocalDateTime.ofInstant(java.time.Instant.ofEpochMilli(it), zone).minute } ?: 0,
    )
    AlertDialog(onDismissRequest = onDismiss,
        title = { Text(if (note == null) "记一条" else "编辑记事") },
        text = {
            Column {
                OutlinedTextField(content, { content = it }, label = { Text("内容（必填）") }, modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(8.dp))
                Row {
                    FilterChip(selected = kind == NoteItem.Kind.BOOLEAN, onClick = { kind = NoteItem.Kind.BOOLEAN }, label = { Text("勾选型") })
                    Spacer(Modifier.padding(4.dp))
                    FilterChip(selected = kind == NoteItem.Kind.FILL, onClick = { kind = NoteItem.Kind.FILL }, label = { Text("回填型") })
                }
                Spacer(Modifier.height(8.dp))
                if (note != null && kind == NoteItem.Kind.FILL) {
                    OutlinedTextField(filled, { filled = it }, label = { Text("做了什么（回填）") }, modifier = Modifier.fillMaxWidth())
                    Spacer(Modifier.height(8.dp))
                }
                // 整框可点：clickable 挂外层 Box，输入框 enabled=false 不消费点击
                Box(Modifier.fillMaxWidth().clickable { showDatePicker = true }) {
                    OutlinedTextField(
                        value = remindAt?.let {
                            java.time.LocalDateTime.ofInstant(java.time.Instant.ofEpochMilli(it), zone)
                                .format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"))
                        } ?: "",
                        onValueChange = {}, enabled = false,
                        // enabled=false 不消费点击（让外层 Box 整框可点），但要盖掉默认灰色
                        colors = androidx.compose.material3.OutlinedTextFieldDefaults.colors(
                            disabledTextColor = MaterialTheme.colorScheme.onSurface,
                            disabledLabelColor = MaterialTheme.colorScheme.onSurfaceVariant,
                            disabledBorderColor = MaterialTheme.colorScheme.outline,
                            disabledLeadingIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                        ),
                        label = { Text("提醒时间（选填，点此选择）") },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                OutlinedTextField(category, { category = it }, label = { Text("分类（选填）") }, modifier = Modifier.fillMaxWidth())
            }
        },
        confirmButton = {
            TextButton(onClick = {
                if (content.isBlank()) return@TextButton
                if (note == null) onCreate(content.trim(), kind, remindAt, category)
                else onUpdate(note.copy(content = content.trim(), kind = kind,
                    filled = if (kind == NoteItem.Kind.FILL) filled.takeIf { it.isNotBlank() } else null,
                    remindAt = remindAt, category = category.takeIf { it.isNotBlank() }))
                onDismiss()
            }) { Text("保存") }
        }, dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } })

    // 日期选择 → 时间选择 → 合成 remindAt（本地时区 epochMilli）
    if (showDatePicker) {
        androidx.compose.material3.DatePickerDialog(
            onDismissRequest = { showDatePicker = false },
            confirmButton = {
                TextButton(onClick = { showDatePicker = false; showTimePicker = true }) { Text("下一步") }
            },
            dismissButton = { TextButton(onClick = { showDatePicker = false }) { Text("取消") } },
        ) {
            androidx.compose.material3.DatePicker(state = dateState)
        }
    }
    if (showTimePicker) {
        androidx.compose.material3.TimePickerDialog(
            onDismissRequest = { showTimePicker = false },
            title = { Text("选择时间") },
            confirmButton = {
                TextButton(onClick = {
                    val dateMillis = dateState.selectedDateMillis
                        ?: java.time.LocalDate.now().atStartOfDay(zone).toInstant().toEpochMilli() // 未选日期兜底今天
                    val d = java.time.LocalDate.ofInstant(java.time.Instant.ofEpochMilli(dateMillis), zone)
                    val dt = d.atTime(timeState.hour, timeState.minute)
                    remindAt = dt.atZone(zone).toInstant().toEpochMilli() // 选择后原地更新显示
                    showTimePicker = false
                }) { Text("确定") }
            },
            dismissButton = { TextButton(onClick = { showTimePicker = false }) { Text("取消") } },
        ) {
            androidx.compose.material3.TimePicker(state = timeState)
        }
    }
}
