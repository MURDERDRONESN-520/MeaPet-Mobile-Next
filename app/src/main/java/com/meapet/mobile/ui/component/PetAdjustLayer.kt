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

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.meapet.mobile.R
import com.meapet.mobile.live2d.Live2dDelegate
import com.meapet.mobile.widget.WidgetCatalog
import com.meapet.mobile.widget.WidgetContent
import com.meapet.mobile.widget.WidgetPlacement
import com.meapet.mobile.widget.customTextPreviewSpec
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
    /** 拿起/点按新增：返回落表那条的实例键（custom_text 点按后紧接着弹编辑框要用它）。 */
    onAddWidget: (key: String, x: Float, y: Float) -> String?,
    onDragBy: (dxFraction: Float, dyFraction: Float) -> Unit,
    onScaleBy: (factor: Float) -> Unit,
    onDragWidget: (key: String, dxFraction: Float, dyFraction: Float) -> Unit,
    onZoomWidget: (key: String, factor: Float) -> Unit,
    onFork: () -> Unit,
    onRemoveHeld: () -> Unit,
    /**
     * 保存某条组件的文本与外观（✎ 弹窗「保存」；0/0f=未选哨兵）。
     *
     * widget-appearance-tuning：文本只 custom_text 吃，四项外观随类目声明吃不吃（人裁 2026-12-08
     * 沿袭备忘 ✎ 入口，不另建设置页子页）。
     */
    onUpdateWidget: (key: String, text: String, fontSp: Int, colorArgb: Int, backgroundAlpha: Float, boxRatio: Float) -> Unit,
    /** 删除某条组件（编辑框里把文本清空即删——留一条空备忘没有意义）。 */
    onRemoveWidget: (key: String) -> Unit,
    /** 当前形象的基准校准（fraction，pet-hitbox-debt）：✎ 弹窗打开时按它预填。 */
    petCalibX: Float = 0f,
    petCalibY: Float = 0f,
    /**
     * 保存立绘校准（✎ 弹窗「保存」）。入参是输入框的原文（屏占比百分数，可带负号）；
     * 返回 false = 解析失败，弹窗留着给用户改。
     */
    onSavePetCalib: (String, String) -> Boolean = { _, _ -> false },
    modifier: Modifier = Modifier,
) {
    val held = armed || heldWidgetKey != null
    // 长按命中读最新组件表（抽屉刚加的组件要立刻可抓）；pointerInput 不会自己重读。
    val currentWidgets by rememberUpdatedState(widgets)
    // ✎ 弹窗预填必须读当前校准值：openCalib 被 tapOnInitialPass(::openCalib) 捕获，
    // 而 pointerInput(Unit) 的 lambda 不随重组更新——直接读参数会永远拿到首次组合的 stale 值。
    // 症状：点"保存"写入新值后再点 ✎，弹窗仍显示旧值，像是"保存没生效、退持有态才生效"。
    // 与 currentHeldWidget / currentOnDragWidget 同款修法。
    val currentPetCalibX by rememberUpdatedState(petCalibX)
    val currentPetCalibY by rememberUpdatedState(petCalibY)
    // 持有目标进 key：切换目标时重装检测器，断掉旧手势序列。
    val holdKey = if (armed) "pet" else heldWidgetKey ?: "none"
    var drawerOpen by remember { mutableStateOf(false) }
    // 拿起接力：抽屉长按命中后，同一根手指的后续位移由根层接力成拖拽（无缝，不抬指）。
    // 值=指针 id + 上一帧位置（根层本地坐标）；null=无接力。
    val pickup = remember { mutableStateOf<Pair<Long, Offset>?>(null) }
    var rootBounds by remember { mutableStateOf(Rect.Zero) }
    val currentHeldWidget by rememberUpdatedState(heldWidgetKey)
    val currentOnDragWidget by rememberUpdatedState(onDragWidget)
    // 正在编辑文本的那条 custom_text 实例键；null=没有编辑框。
    var editingKey by remember { mutableStateOf<String?>(null) }
    var editText by remember { mutableStateOf("") }
    // 这条是不是「点按新增」带出来的：取消时要连它一起删掉，
    // 否则用户点一下取消，主界面就凭空多一条空备忘。
    var editingIsNew by remember { mutableStateOf(false) }
    // 编辑框里正选的字号与长宽比（0=未选哨兵，与存储口径一致；打开时从那条读回来）。
    var editFontSp by remember { mutableStateOf(0) }
    var editRatio by remember { mutableStateOf(0f) }
    // 文字颜色与背景透明度（widget-appearance-tuning）：哨兵 0=跟随主题、-1f=未选（渲染成默认 0.82）。
    var editColorArgb by remember { mutableStateOf(0) }
    var editAlpha by remember { mutableStateOf(WidgetCatalog.UNSET_BACKGROUND_ALPHA) }
    val heldWidget = widgets.firstOrNull { it.key == heldWidgetKey }
    // ✎ 按钮出现的判据：类目声明吃外观（supportsAppearance）——泛化后所有组件都可调外观（人裁 2026-12-08）。
    // （文本框/字号/比例另按 supportsTextTuning 分档，见编辑框本体。）
    val heldSupportsAppearance = WidgetCatalog.category(heldWidget?.id ?: "")?.supportsAppearance == true

    // 立绘基准校准弹窗（pet-hitbox-debt，人裁 2026-12-11：「给立绘也加持有态的笔按钮，
    // 也是弹窗，然后有两个输入框填数字」）。输入框是**屏占比百分数**的文本，
    // 打开时从 fraction 现算成百分数预填；保存失败（非数字）时弹窗留着不关。
    var calibOpen by remember { mutableStateOf(false) }
    var calibXText by remember { mutableStateOf("") }
    var calibYText by remember { mutableStateOf("") }
    var calibInvalid by remember { mutableStateOf(false) }

    fun openCalib() {
        // 读 rememberUpdatedState 的当前值，不读捕获时的参数（否则保存后再开是旧值）。
        calibXText = formatPercent(currentPetCalibX)
        calibYText = formatPercent(currentPetCalibY)
        calibInvalid = false
        calibOpen = true
    }

    fun saveCalib() {
        if (onSavePetCalib(calibXText, calibYText)) calibOpen = false else calibInvalid = true
    }

    fun openEditor(key: String, isNew: Boolean) {
        val w = widgets.firstOrNull { it.key == key }
        editText = w?.text.orEmpty()
        // 新增那条不在表里（或刚落表），读回来就是哨兵（字号 0 / 比例 0f / 透明度 -1f），与存储口径一致。
        editFontSp = w?.fontSizeSp ?: 0
        editRatio = w?.boxRatio ?: 0f
        editColorArgb = w?.textColorArgb ?: 0
        editAlpha = w?.backgroundAlpha ?: WidgetCatalog.UNSET_BACKGROUND_ALPHA
        editingKey = key
        editingIsNew = isNew
    }

    /**
     * 收口编辑框的四种结局（保存与取消都走这里，口径只有一份）：
     * 保存有文本 → 写文本+字号+比例；保存空文本 → 删（留一条空备忘没有意义）；
     * 取消新增 → 删（点按刚建的那条）；取消已有 → 原样不动。
     */
    fun closeEditor(save: Boolean) {
        val key = editingKey ?: return
        // 「空文本即删」只对 custom_text 成立（留一条空备忘没有意义）；其余类目不消费 text，
        // 外观保存照常走，绝不因文本框为空而删组件。
        val isTextWidget = widgets.firstOrNull { it.key == key }?.id == WidgetCatalog.CUSTOM_TEXT
        if (save) {
            if (isTextWidget && editText.isBlank()) onRemoveWidget(key)
            else onUpdateWidget(key, editText.trim(), editFontSp, editColorArgb, editAlpha, editRatio)
        } else if (editingIsNew) {
            onRemoveWidget(key)
        }
        editingKey = null
        editingIsNew = false
    }

    // 返回键三级：编辑框 > 抽屉 > 外层（ChatScreen 的调位分流）。编辑框开着时返回只收它。
    BackHandler(enabled = editingKey != null) { closeEditor(false) }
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

        // ── 右下按钮行：✎（仅持有 custom_text 时）+ 垃圾桶（仅持有组件时）+ ❎ ──
        Row(
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .safeDrawingPadding()
                .padding(20.dp),
        ) {
            // ✎：持有的是备忘才给编辑入口（人裁 2026-12-06「加持有态编辑按钮」）；
            // widget-appearance-tuning 泛化后，所有吃外观的类目都给（人裁 2026-12-08「沿袭备忘的 ✎」）。
            // 与垃圾桶同为 Initial-pass 自写点击——理由见文件头（普通 tap 会被激活态手势取消）。
            if (heldWidgetKey != null && heldSupportsAppearance) {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.primaryContainer,
                    modifier = Modifier.tapOnInitialPass { openEditor(heldWidgetKey, isNew = false) }
                ) {
                    Icon(
                        imageVector = Icons.Filled.Edit,
                        contentDescription = stringResource(R.string.custom_text_edit_cd),
                        modifier = Modifier
                            .padding(16.dp)
                            .size(22.dp),
                    )
                }
            }
            // ✎（立绘）：持有的是形象本身时给基准校准入口（人裁 2026-12-11「给立绘也加持有态的
            // 笔按钮，也是弹窗，两个输入框填数字」）。与组件的 ✎ 同一族视觉、同一个按钮行，
            // 同为 Initial-pass 自写点击。
            if (armed) {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.primaryContainer,
                    modifier = Modifier.tapOnInitialPass(::openCalib)
                ) {
                    Icon(
                        imageVector = Icons.Filled.Edit,
                        contentDescription = stringResource(R.string.pet_adjust_calib_cd),
                        modifier = Modifier
                            .padding(16.dp)
                            .size(22.dp),
                    )
                }
            }
            if (heldWidgetKey != null) {
                Surface(
                    shape = CircleShape,
                    // 底色随主题（人裁 2026-12-06）：原本用 errorContainer，但本仓预设主题方案
                    // （ui/theme/Color.kt 的 lightScheme/darkScheme）压根没定义 error 系列，
                    // 于是它回退 Material3 基线的固定红——只有 Material You 动态取色下才跟主题走。
                    color = MaterialTheme.colorScheme.primaryContainer,
                    modifier = Modifier.tapOnInitialPass(onRemoveHeld)
                ) {
                    // Icon 而非 Image：drawable 的 fillColor 是硬编码黑，Image 不给 tint 通道，
                    // 连主题前景都跟不了。Icon 默认 tint=onPrimaryContainer，与 ✎ 同一族。
                    Icon(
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
                // 同上：叉与垃圾桶、✎ 三键统一 primaryContainer，随预设主题与动态取色一起变。
                color = MaterialTheme.colorScheme.primaryContainer,
                modifier = Modifier.tapOnInitialPass(onFork)
            ) {
                Text(
                    text = "✕",
                    style = MaterialTheme.typography.headlineSmall,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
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
                                                    // 仅长按拿起；移动/被滚动消费都落空（点按空出铺路个性化）。
                                                    // custom_text 例外（人裁 2026-12-06）：点按=新增一条并立即弹编辑框。
                                                    awaitPointerEventScope {
                                                        while (true) {
                                                            val downEvt = awaitPointerEvent(PointerEventPass.Main)
                                                            val down = downEvt.changes.firstOrNull { it.pressed && !it.previousPressed }
                                                                ?: continue
                                                            var cancelled = false
                                                            var lifted = false
                                                            val resolved = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                                                                while (true) {
                                                                    val evt = awaitPointerEvent(PointerEventPass.Main)
                                                                    val c = evt.changes.firstOrNull { it.id == down.id }
                                                                    if (c == null || c.isConsumed) { cancelled = true; break }
                                                                    val d = c.position - down.position
                                                                    val slop = viewConfiguration.touchSlop
                                                                    if (d.x * d.x + d.y * d.y > slop * slop) { cancelled = true; break }
                                                                    // 抬起要在长按计时之内判出来：原来抬起与移动都归 cancelled，
                                                                    // 于是点按与取消分不开——custom_text 那点按就没法用。
                                                                    if (!c.pressed) { lifted = true; break }
                                                                }
                                                            }
                                                            val center = boundsInRoot.topLeft + down.position - rootBounds.topLeft
                                                            if (!cancelled && resolved != null && lifted &&
                                                                v.id == WidgetCatalog.CUSTOM_TEXT
                                                            ) {
                                                                // 点按新增：落手指处（不接力拖拽，编辑框要紧跟着开）。
                                                                val placedKey = onAddWidget(
                                                                    v.key, center.x / rootBounds.width, center.y / rootBounds.height
                                                                )
                                                                drawerOpen = false
                                                                if (placedKey != null) openEditor(placedKey, isNew = true)
                                                            } else if (resolved == null && !cancelled) {
                                                                // 拿起：组件中心放到手指处并持有，同一手指交棒根层接力。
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
                                                    // custom_text 的货架预览给一句示例（不读任何一条实例的文本——
                                                    // 货架上是「拿一条新的」，不是某一条的副本）。示例文案本地化（同其余变体名口径）；
                                                    // 字号与行数按「未选」算，正是新增那条的初始样子。
                                                    customText = if (v.id == WidgetCatalog.CUSTOM_TEXT)
                                                        customTextPreviewSpec(
                                                            stringResource(R.string.widget_v_custom_text_sample),
                                                            v,
                                                            LocalDensity.current.fontScale,
                                                        ) else null,
                                                    // 货架预览不响应日期点击：预览是「看形态」，弹待办属于主界面行为。
                                                    onDateClick = null,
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
        // ── 组件编辑框（人裁 2026-12-06：点按新增后立即弹；持有态 ✎ 弹同一个）
        //    同一批里加「字号四档 + 长宽比五档」（人裁 2026-12-06「固定大小会导致超出和过大」）；
        //    widget-appearance-tuning 泛化后追加「文字颜色 + 背景透明度」两档（人 2026-12-08 裁
        //    沿袭这个弹窗，不另建设置页子页）。
        //    两族分档（人裁 2026-12-08 收紧）：文本框 + 字号 + 长宽比只 supportsTextTuning 的类目出
        //    （字号靠缩放即可、比例该由内容自动调）；文字颜色 + 背景透明度全类目出。
        val editing = editingKey
        if (editing != null) {
            val editingWidget = widgets.firstOrNull { it.key == editing }
            val editingIsTextWidget = editingWidget?.id == WidgetCatalog.CUSTOM_TEXT
            val editingSupportsTextTuning =
                WidgetCatalog.category(editingWidget?.id ?: "")?.supportsTextTuning == true
            AlertDialog(
                // 三种出口（保存 / 取消 / 点弹窗外）全部汇到 closeEditor，口径只有一份。
                // 原先取消与点外部只置 editingKey=null，绕过了 editingIsNew 那条清理——
                // 于是「点按新增后立刻取消」会留下一条空备忘，与返回键的行为不一致。
                onDismissRequest = { closeEditor(false) },
                title = {
                    Text(stringResource(
                        if (editingIsTextWidget) R.string.custom_text_edit_title
                        else R.string.widget_edit_appearance_title
                    ))
                },
                text = {
                    Column {
                        if (editingIsTextWidget) {
                            OutlinedTextField(
                                value = editText,
                                onValueChange = { editText = it },
                                label = { Text(stringResource(R.string.custom_text_edit_hint)) },
                                maxLines = 4,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            Spacer(Modifier.height(12.dp))
                        }
                        // 字号 + 长宽比只给 supportsTextTuning 的类目（人裁 2026-12-08：
                        // 字号的目的是字的大小、靠缩放即可达到；比例该由内容自动调，人手改易超出）。
                        if (editingSupportsTextTuning) {
                            Text(
                                stringResource(R.string.custom_text_edit_font_label),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Spacer(Modifier.height(4.dp))
                            ChoiceChipRow(
                                options = WidgetCatalog.CUSTOM_TEXT_FONT_PRESETS_SP.map {
                                    it to stringResource(R.string.custom_text_edit_font_sp_fmt, it)
                                },
                                // 备忘哨兵 0 即默认档 14sp——高亮 14 而不是让它落空。
                                selectedValue = if (editFontSp == 0)
                                    WidgetCatalog.CUSTOM_TEXT_DEFAULT_FONT_SP else editFontSp,
                                onSelect = { editFontSp = it },
                            )
                            Spacer(Modifier.height(12.dp))
                        }
                        Text(
                            stringResource(R.string.custom_text_edit_color_label),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.height(4.dp))
                        ChoiceChipRow(
                            options = WIDGET_TEXT_COLOR_PRESETS.map { (argb, labelRes) ->
                                argb to stringResource(labelRes)
                            },
                            selectedValue = editColorArgb,
                            onSelect = { editColorArgb = it },
                        )
                        Spacer(Modifier.height(12.dp))
                        Text(
                            stringResource(R.string.custom_text_edit_alpha_label),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.height(4.dp))
                        ChoiceChipRow(
                            options = WIDGET_ALPHA_PRESETS.map { v ->
                                v to if (v < 0f) stringResource(R.string.custom_text_edit_alpha_default)
                                else stringResource(R.string.custom_text_edit_alpha_pct_fmt, (v * 100).toInt())
                            },
                            selectedValue = editAlpha,
                            onSelect = { editAlpha = it },
                        )
                        if (editingSupportsTextTuning) {
                            Spacer(Modifier.height(12.dp))
                            Text(
                                stringResource(R.string.custom_text_edit_ratio_label),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Spacer(Modifier.height(4.dp))
                            ChoiceChipRow(
                                options = WidgetCatalog.CUSTOM_TEXT_RATIO_PRESETS.map { (r, labelRes) ->
                                    r to stringResource(labelRes)
                                },
                                selectedValue = editRatio,
                                onSelect = { editRatio = it },
                            )
                        }
                    }
                },
                confirmButton = {
                    TextButton(onClick = { closeEditor(save = true) }) { Text(stringResource(R.string.common_save)) }
                },
                dismissButton = {
                    TextButton(onClick = { closeEditor(save = false) }) { Text(stringResource(R.string.common_cancel)) }
                },
            )
        }
        // ── 立绘基准校准弹窗（pet-hitbox-debt，人裁 2026-12-11）──
        // 只有两个数字输入框（屏占比百分数），不加别的档。返回键已在顶部 BackHandler 收它。
        if (calibOpen) {
            AlertDialog(
                onDismissRequest = { calibOpen = false },
                title = { Text(stringResource(R.string.pet_adjust_calib_title)) },
                text = {
                    Column {
                        Text(
                            stringResource(R.string.pet_adjust_calib_hint),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.height(12.dp))
                        OutlinedTextField(
                            value = calibXText,
                            onValueChange = { calibXText = it },
                            label = { Text(stringResource(R.string.pet_adjust_calib_x_label)) },
                            supportingText = { Text(stringResource(R.string.pet_adjust_calib_x_hint)) },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Spacer(Modifier.height(12.dp))
                        OutlinedTextField(
                            value = calibYText,
                            onValueChange = { calibYText = it },
                            label = { Text(stringResource(R.string.pet_adjust_calib_y_label)) },
                            supportingText = { Text(stringResource(R.string.pet_adjust_calib_y_hint)) },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = Modifier.fillMaxWidth(),
                        )
                        if (calibInvalid) {
                            Text(
                                stringResource(R.string.pet_adjust_calib_invalid),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error,
                                modifier = Modifier.padding(top = 8.dp),
                            )
                        }
                    }
                },
                confirmButton = {
                    TextButton(onClick = ::saveCalib) { Text(stringResource(R.string.common_save)) }
                },
                dismissButton = {
                    TextButton(onClick = { calibOpen = false }) { Text(stringResource(R.string.common_cancel)) }
                },
            )
        }
    }
}

/** fraction → 百分数字符串（弹窗预填用）：0.05→"5"、-0.062→"-6.2"，整数值不带多余的 .0。 */
private fun formatPercent(fraction: Float): String {
    val pct = Math.round(fraction * 100f * 100f) / 100.0   // 最多留两位小数
    return if (pct % 1.0 == 0.0) pct.toInt().toString() else pct.toString()
}

/**
 * 编辑弹窗的文字颜色预设（widget-appearance-tuning）：首项 0 = 跟随主题（存储哨兵），
 * 其余为固定 ARGB。颜色只影响组件正文，渲染侧走 LocalContentColor——
 * 有语义的显式着色（占位灰、黄字待办、onPrimary 反色）不受影响。
 */
private val WIDGET_TEXT_COLOR_PRESETS: List<Pair<Int, Int>> = listOf(
    0 to R.string.widget_appearance_color_theme,
    -1 to R.string.widget_appearance_color_white,          // 0xFFFFFFFF（Int 下即 -1）
    Int.MIN_VALUE to R.string.widget_appearance_color_black, // 0xFF000000（Int 下即 -16777216）
    0xFFFF5252.toInt() to R.string.widget_appearance_color_red,
    0xFF2196F3.toInt() to R.string.widget_appearance_color_blue,
    0xFF4CAF50.toInt() to R.string.widget_appearance_color_green,
)

/**
 * 编辑弹窗的背景透明度档：首项 [WidgetCatalog.UNSET_BACKGROUND_ALPHA] = 「默认」哨兵（渲染 0.82），
 * 0f 是「百分之 0」全透明真档（人裁 2026-12-08，露出 Live2D/壁纸），其余为百分比档。
 */
private val WIDGET_ALPHA_PRESETS: List<Float> =
    listOf(WidgetCatalog.UNSET_BACKGROUND_ALPHA, 0f, 0.2f, 0.5f, WidgetCatalog.DEFAULT_BACKGROUND_ALPHA, 1f)

/**
 * 编辑弹窗里的单选 chip 行（字号四档 / 比例五档共用这一个）。
 *
 * 用 M3 FilterChip：本仓已有先例（记事本类型选择、日记筛选），选中态随主题走，
 * 不另造一套视觉。`selectedValue` 是**类型化**的——字号 Int 与比例 Float 各比各的，
 * 所以这里用泛型而不是把比例压成字符串再比。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun <T> ChoiceChipRow(
    options: List<Pair<T, String>>,
    selectedValue: T,
    onSelect: (T) -> Unit,
) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for ((value, label) in options) {
            FilterChip(
                selected = value == selectedValue,
                onClick = { onSelect(value) },
                label = { Text(label) },
            )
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
