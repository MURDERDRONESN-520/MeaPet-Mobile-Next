/*
 * Copyright (c) 2026 llz121517
 * Copyright (c) 2026 FlexiAtom
 *
 * SPDX-License-Identifier: MIT
 *
 * Permission is hereby granted, free of charge, to any person obtaining a copy
 * of this software and associated documentation files (the "Software"), to deal
 * in the Software without restriction, including without limitation the rights
 * to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
 * copies of the Software, and to permit persons to whom the Software is
 * furnished to do so, subject to the following conditions:
 *
 * The above copyright notice and this permission notice shall be included in all
 * copies or substantial portions of the Software.
 *
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
 * IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
 * FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
 * AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
 * LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
 * OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
 * SOFTWARE.
*/

package com.meapet.mobile.live2d.overlay

import android.content.res.Resources
import android.os.Handler
import android.os.Looper
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import kotlin.math.sqrt

/**
 * 悬浮窗触摸/手势处理器。
 *
 * 从 [FloatingLive2dService] 抽出独立，负责拖动 / 捏合缩放 / 轻触判定。
 * 窗口参数与视图通过回调从 Service 获取；位移/缩放变化后回调 [onWindowChanged]
 * 让 Service 同步气泡/菜单锚点；判定为轻触时回调 [onTap]（双击/三击语义在调用方）。
 *
 * @param density 屏幕密度（px/dp）
 * @param resources 用于屏幕边界钳制（防止窗口拖出屏幕）
 * @param layoutParams 当前悬浮窗布局参数（可变，位移/尺寸直接写回）
 * @param windowManager 窗口管理器
 * @param glSurfaceView 悬浮窗承载视图（[WindowManager.updateViewLayout] 目标）
 * @param onWindowChanged 窗口位置/尺寸变化后的同步回调
 * @param onTap 轻触回调（距离小于 [TAP_SLOP_DP] 判定）
 */
class OverlayTouchHandler(
    private val density: Float,
    private val resources: Resources,
    private val layoutParams: () -> WindowManager.LayoutParams?,
    private val windowManager: () -> WindowManager?,
    private val glSurfaceView: () -> View?,
    private val onWindowChanged: () -> Unit,
    private val onTap: () -> Unit,
    /**
     * 两指捏合 = 立绘大小。窗口不动，只把「相对捏合起点的距离比」报出去（[onArtPinchStart] 之后开始）。
     * 三指捏合 = 窗口大小。走本类原来的改窗分支（窗就是被捏的那个矩形），
     * 结束后由 [onWinPinchEnd] 报尺寸比，服务据此写回设置。
     */
    private val onArtPinchStart: () -> Unit = {},
    private val onArtPinchRatio: (Float) -> Unit = {},
    private val onWinPinchStart: () -> Unit = {},
    private val onWinPinchEnd: (Float) -> Unit = {},
    /** 两指捏合结束（落盘用，别在 MOVE 里写 DataStore）。 */
    private val onArtPinchEnd: () -> Unit = {},
    /**
     * 触摸位置回调（窗口内触摸时）：屏幕坐标的 rawX/rawY 与是否按下。
     * 服务侧用它让模型「跟手」——没有 Shizuku 全局触摸时的后备数据源。
     * 头部/眼睛的朝向由服务统一算（[com.meapet.mobile.live2d.overlay.OverlayTouchLook]），
     * 这里只报事实。
     */
    private val onTouchPosition: (x: Float, y: Float, down: Boolean) -> Unit = { _, _, _ -> },
    /**
     * 长按（overlay-long-press-resize，用户 2026-12-19 要求）：按住悬浮窗不动 500ms 触发。
     * - [onLongPressStart]：进入尺寸调节模式（服务侧显边框、记起点）；
     * - [onLongPressDrag]：长按后手指上下滑动，归一化位移（向上为正，屏高为 1）；
     * - [onLongPressEnd]：松手（服务侧落盘尺寸）。
     */
    private val onLongPressStart: () -> Unit = {},
    private val onLongPressDrag: (dyFraction: Float) -> Unit = {},
    private val onLongPressEnd: () -> Unit = {}
) {
    companion object {
        /** 判定为轻触（而非拖动）的最大位移，单位 dp。 */
        private const val TAP_SLOP_DP = 24f

        /** 长按触发时长（ms）。与系统 ViewConfiguration.getLongPressTimeout 同量级。 */
        private const val LONG_PRESS_MS = 500L

        /**
         * 窗口单边合法区间（dp）。
         *
         * 下限从 100dp 降到 48dp：内容框缩窗之后，100dp 会顶住比它更小的立绘
         * （内置模型内容框实测 142px = 71dp），死区就削不掉；上限维持 600dp 不变。
         */
        const val MIN_WIN_DP = 48f
        const val MAX_WIN_DP = 600f
    }

    /**
     * 锁定标志（内存态）：true 时忽略拖动 / 捏合缩放，仅保留轻触判定
     * （双击开菜单 / 三击关悬浮窗不受影响）。
     */
    @Volatile
    var locked: Boolean = false

    private val minWinPx: Int get() = (MIN_WIN_DP * density).toInt()
    private val maxWinPx: Int get() = (MAX_WIN_DP * density).toInt()
    /**
     * 窗口宽高比（w/h）。由模型画布比例决定（导入的模型比例任意），
     * 默认值仍是内置模型那套手调比例，模型还没加载完时按它算。
     */
    @Volatile
    var aspect: Float = 150f / 218f
        set(value) { if (value > 0.05f && value < 20f) field = value }

    private val baseAspect: Float get() = aspect

    // ----- touch state -----
    private var dragStartX = 0
    private var dragStartY = 0
    private var dragStartRawX = 0f
    private var dragStartRawY = 0f

    private var pinchStartDist = 0f
    private var pinchStartW = 0
    private var pinchStartH = 0
    /** 当前捏合归谁：0 = 没捏，2 = 两指捏立绘，3 = 三指捏窗口。 */
    private var pinchFingers = 0
    /** 本次手势里出现过的最大手数，用来挡住「捏完抬手被算成单击取诗」。 */
    private var maxPointers = 0

    /**
     * 本次手势本视图有没有吃过 DOWN。
     *
     * 没吃过就绝不动窗：`dragStartRaw*` 还是上一轮（或初始 0）的值，
     * `params.x = dragStartX + (rawX - dragStartRawX)` 会算出一个巨大的位移，
     * 症状是「点一下空白，整扇窗甩到手指位置」——窗级分发不看应用是否消费，
     * DOWN 返回 false 之后 MOVE/UP 照样进得来，所以这道闸必须在手势侧。
     */
    private var gestureActive = false

    // ── 长按（overlay-long-press-resize）状态机 ──
    /** 当前是否处于长按触发的「尺寸调节模式」（进入后 MOVE 不再拖窗，而是缩放）。 */
    private var longPressResizing = false
    /** 长按计时已触发过（本次手势就要当缩放手势处理，UP 不再当 tap）。 */
    private var longPressFired = false
    /** 长按的起始 rawY（开始缩放时的锚点）。 */
    private var longPressAnchorRawY = 0f
    private val handler = Handler(Looper.getMainLooper())
    /** 最近一次手指位置（长按时记锚点用）。 */
    private var lastMoveRawY = 0f
    /** 长按计时：DOWN 起 500ms，到点时手指仍按着且未移动超 slop → 触发 onLongPressStart。 */
    private val longPressRunnable = Runnable {
        if (!gestureActive || longPressResizing) return@Runnable
        longPressFired = true
        longPressResizing = true
        longPressAnchorRawY = lastMoveRawY
        onLongPressStart()
    }

    private fun cancelLongPressTimer() {
        handler.removeCallbacks(longPressRunnable)
    }

    /** Service 销毁时调用：撤掉还没到点的长按计时（防 handler 持有过期的 runnable）。 */
    fun cancelPending() {
        cancelLongPressTimer()
        longPressFired = false
        longPressResizing = false
        gestureActive = false   // 服务销毁后不再接续任何手势
    }

    fun handleTouch(event: MotionEvent) {
        val params = layoutParams() ?: return
        val wm = windowManager() ?: return
        val view = glSurfaceView() ?: return

        if (event.actionMasked != MotionEvent.ACTION_DOWN && !gestureActive) return
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                gestureActive = true
                maxPointers = 1
                pinchFingers = 0
                // First finger down → prepare for drag or tap
                dragStartX = params.x
                dragStartY = params.y
                dragStartRawX = event.rawX
                dragStartRawY = event.rawY
                // 长按计时：500ms 内不动 → 进入尺寸调节模式（overlay-long-press-resize）
                longPressResizing = false
                longPressFired = false
                lastMoveRawY = event.rawY
                cancelLongPressTimer()
                handler.postDelayed(longPressRunnable, LONG_PRESS_MS)
                onTouchPosition(event.rawX, event.rawY, true)
            }

            MotionEvent.ACTION_CANCEL -> {
                cancelLongPressTimer()
                if (longPressFired) onLongPressEnd()
                longPressFired = false
                longPressResizing = false
                gestureActive = false
                // 手势被系统打断：同样要报「抬起」，否则跟手目标停在最后那个方向（「一直往右偏」的来源）
                onTouchPosition(event.rawX, event.rawY, false)
            }

            MotionEvent.ACTION_POINTER_DOWN -> {
                maxPointers = event.pointerCount
                // 第二指进来：长按尺寸模式让位给捏合（不然两套手势打架）
                if (longPressFired) {
                    cancelLongPressTimer()
                    longPressFired = false
                    longPressResizing = false
                    onLongPressEnd()
                }
                when (event.pointerCount) {
                    // 两指 → 捏立绘：窗口尺寸不动，尺度交回服务（两指改窗是旧语义，
                    // 那时窗与立绘是同一个东西，现在拆开了）
                    2 -> {
                        pinchFingers = 2
                        pinchStartDist = calcPointerDistance(event)
                        onArtPinchStart()
                    }
                    // 三指 → 捏窗口：记下起点，MOVE 里改 params
                    3 -> {
                        pinchFingers = 3
                        pinchStartDist = calcPointerDistance(event)
                        pinchStartW = params.width
                        pinchStartH = params.height
                        onWinPinchStart()
                    }
                }
            }

            MotionEvent.ACTION_MOVE -> {
                // 锁定期间不改变窗口位置/尺寸；dragStart* 锚点在 DOWN 时已记录，
                // ACTION_UP 的轻触位移判定仍以最初按下点为基准，不受影响
                // 跟手不受锁定影响（锁的是窗口，不是视线）——先报位置再判 locked。
                onTouchPosition(event.rawX, event.rawY, true)
                // 长按模式：手指上下滑动 → 尺寸调节（不拖窗）
                if (longPressResizing) {
                    val dm = resources.displayMetrics
                    val dyFraction = (longPressAnchorRawY - event.rawY) / dm.heightPixels.coerceAtLeast(1)
                    onLongPressDrag(dyFraction)
                    lastMoveRawY = event.rawY
                    return
                }
                lastMoveRawY = event.rawY
                // 还没到长按时间但手指移动超 slop → 这是拖窗/捏合，取消长按计时
                if (!longPressFired) {
                    val dx0 = event.rawX - dragStartRawX
                    val dy0 = event.rawY - dragStartRawY
                    if (sqrt((dx0 * dx0 + dy0 * dy0).toDouble()) >= TAP_SLOP_DP * density) {
                        cancelLongPressTimer()
                    }
                }
                if (locked) return
                if (pinchFingers == 2 && pinchStartDist > 0f && event.pointerCount == 2) {
                    // --- 两指：立绘大小，窗口不动 ---
                    onArtPinchRatio(calcPointerDistance(event) / pinchStartDist)
                } else if (pinchFingers == 3 && pinchStartDist > 0f && event.pointerCount >= 3) {
                    // --- 三指：窗口大小 ---
                    val curDist = calcPointerDistance(event)
                    val ratio = curDist / pinchStartDist
                    var newW = (pinchStartW * ratio).toInt().coerceIn(minWinPx, maxWinPx)
                    // Preserve aspect ratio
                    var newH = (newW / baseAspect).toInt().coerceIn(minWinPx, maxWinPx)
                    // Re-derive width from height to keep exact aspect
                    newW = (newH * baseAspect).toInt().coerceIn(minWinPx, maxWinPx)
                    params.width = newW
                    params.height = newH
                    wm.updateViewLayout(view, params)
                    onWindowChanged()
                } else {
                    // --- DRAG: move window ---
                    // 钳制在屏幕范围内（留出窗口自身尺寸），防止拖出屏幕后找不回
                    val dm = resources.displayMetrics
                    params.x = (dragStartX + (event.rawX - dragStartRawX).toInt())
                        .coerceIn(0, (dm.widthPixels - params.width).coerceAtLeast(0))
                    params.y = (dragStartY + (event.rawY - dragStartRawY).toInt())
                        .coerceIn(0, (dm.heightPixels - params.height).coerceAtLeast(0))
                    wm.updateViewLayout(view, params)
                    onWindowChanged()
                }
            }

            MotionEvent.ACTION_POINTER_UP -> {
                // 捏合结束（两指 → 一指）：把拖动锚点重置到剩余手指的当前位置，
                // 否则下一个 MOVE 会按 ACTION_DOWN 时的旧锚点计算，窗口猛跳
                if (event.pointerCount == 2 || event.pointerCount == 3) {
                    if (pinchFingers == 3) {
                        // 一定要报出去：边框的显与隐必须成对，只在不报比例变化时跳过落盘
                        val winRatio = if (pinchStartW > 0) params.width.toFloat() / pinchStartW else 1f
                        onWinPinchEnd(winRatio)
                    }
                    if (pinchFingers == 2) onArtPinchEnd()
                    // 手数一变，捏合状态整体作废：剩下的手指要么重新起手，要么只拖窗。
                    // 三指→两指不自动接上立绘捏合——那会把第三指抬起瞬间的抖动当成缩放。
                    pinchFingers = 0
                    pinchStartDist = 0f
                    // rawX/rawY 只对 pointer 0 提供，用「raw − 视图内坐标」求出
                    // 窗口到屏幕的偏移，再换算出剩余手指的屏幕坐标
                    val offX = event.rawX - event.getX(0)
                    val offY = event.rawY - event.getY(0)
                    val remaining = if (event.actionIndex == 0) 1 else 0
                    dragStartX = params.x
                    dragStartY = params.y
                    dragStartRawX = event.getX(remaining) + offX
                    dragStartRawY = event.getY(remaining) + offY
                }
            }

            MotionEvent.ACTION_UP -> {
                // 轻触判定：位移在 TAP_SLOP 内视为轻触，交由调用方处理（双击/三击）
                cancelLongPressTimer()
                gestureActive = false
                pinchStartDist = 0f
                val twoOrMore = maxPointers >= 2
                maxPointers = 0
                pinchFingers = 0
                onTouchPosition(event.rawX, event.rawY, false)
                if (longPressFired) {
                    // 长按过的这一发：收尾尺寸调节、不当作 tap（不触发双击菜单/取诗）
                    longPressFired = false
                    longPressResizing = false
                    onLongPressEnd()
                    return
                }
                val dx = event.rawX - dragStartRawX
                val dy = event.rawY - dragStartRawY
                if (!twoOrMore && sqrt((dx * dx + dy * dy).toDouble()) < TAP_SLOP_DP * density) {
                    onTap()
                }
            }
        }
    }

    /** Distance between the two pointers using getX/Y (works without rawX pointer overload). */
    private fun calcPointerDistance(event: MotionEvent): Float {
        val dx = event.getX(0) - event.getX(1)
        val dy = event.getY(0) - event.getY(1)
        return sqrt(dx * dx + dy * dy)
    }
}
