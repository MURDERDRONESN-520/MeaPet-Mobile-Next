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

package com.meapet.mobile.screen

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.util.TypedValue
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import com.meapet.mobile.live2d.overlay.OverlayPalette

/**
 * 全屏框选层（照 FloatingAssistant 原项目 RegionSelectView 复刻，做法不取代码）。
 *
 * 按住拖出矩形，松手把**屏幕物理像素**坐标交回调用方去截图裁剪。
 * 坐标同系依据：本窗与原位贴图用同一套 FLAG_LAYOUT_IN_SCREEN + FLAG_LAYOUT_NO_LIMITS +
 * cutoutMode=ALWAYS，真机实测视图 px = 截屏 px，故不做密度/状态栏换算。
 *
 * 挖洞用 INVERSE_EVEN_ODD（整屏矩形减选区）而非 PorterDuff.CLEAR——后者硬件加速下
 * 需要离屏 layer、易把洞填回；奇偶反填不依赖 layer，画出来就是四周暗中间亮。
 *
 * 模态：吃掉全部触摸，期间下层 App 不可滚动/点击。取消靠**原地轻点**（位移不足 touchSlop），
 * 因为本层 z 序高于悬浮球，点不到球。
 */
class RegionSelectView(
    context: Context,
    private val hintText: String,
    private val listener: Listener,
) : View(context) {

    interface Listener {
        /** 选区确定，屏幕物理像素坐标，已保证 x0<=x1、y0<=y1。 */
        fun onSelected(x0: Int, y0: Int, x1: Int, y1: Int)

        /** 位移不足 touchSlop（误触/主动取消）或手势被打断：收起选层、不识别。 */
        fun onCancelled()
    }

    private val density = context.resources.displayMetrics.density
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private val colors = OverlayPalette.resolve(context)

    private val scrimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = alpha(colors.onSurface, 0.45f)
    }
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(2).toFloat()
        color = colors.primary
    }
    private val bubblePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = alpha(colors.surfaceVariant, 0.9f)
    }
    private val bubbleTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = colors.onSurface
        textSize = sp(13)
    }
    private val scrimPath = Path()
    private val selection = Rect()

    private var anchorX = 0
    private var anchorY = 0
    private var dragging = false

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width
        val h = height
        if (dragging && !selection.isEmpty) {
            scrimPath.reset()
            scrimPath.addRect(0f, 0f, w.toFloat(), h.toFloat(), Path.Direction.CW)
            scrimPath.addRect(
                selection.left.toFloat(), selection.top.toFloat(),
                selection.right.toFloat(), selection.bottom.toFloat(), Path.Direction.CW,
            )
            scrimPath.fillType = Path.FillType.INVERSE_EVEN_ODD
            canvas.drawPath(scrimPath, scrimPaint)
            canvas.drawRect(selection, borderPaint)
        }
        drawHint(canvas, w)
    }

    /** 顶部提示气泡：拖=选区、松手=识别、轻点=取消，否则黑屏像卡住。 */
    private fun drawHint(canvas: Canvas, width: Int) {
        val textW = bubbleTextPaint.measureText(hintText)
        val padH = dp(12)
        val padV = dp(8)
        val bubbleW = textW + 2 * padH
        val left = (width - bubbleW) / 2f
        val top = dp(24).toFloat()
        val radius = dp(8).toFloat()
        canvas.drawRoundRect(
            left, top, left + bubbleW, top + bubbleTextPaint.textSize + 2 * padV,
            radius, radius, bubblePaint,
        )
        canvas.drawText(hintText, left + padH, top + padV - bubbleTextPaint.ascent(), bubbleTextPaint)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean = when (event.actionMasked) {
        MotionEvent.ACTION_DOWN -> {
            anchorX = event.x.toInt()
            anchorY = event.y.toInt()
            selection.setEmpty()
            dragging = false
            invalidate()
            true
        }
        MotionEvent.ACTION_MOVE -> {
            val x = event.x.toInt()
            val y = event.y.toInt()
            if (!dragging && kotlin.math.abs(x - anchorX) < touchSlop && kotlin.math.abs(y - anchorY) < touchSlop) {
                true // 还在 touchSlop 内，不进入拖拽
            } else {
                dragging = true
                setRect(anchorX, anchorY, x, y)
                invalidate()
                true
            }
        }
        MotionEvent.ACTION_UP -> {
            if (!dragging) {
                listener.onCancelled()
            } else {
                setRect(anchorX, anchorY, event.x.toInt(), event.y.toInt())
                listener.onSelected(selection.left, selection.top, selection.right, selection.bottom)
            }
            true
        }
        MotionEvent.ACTION_CANCEL -> {
            listener.onCancelled()
            true
        }
        else -> false
    }

    private fun setRect(x0: Int, y0: Int, x1: Int, y1: Int) {
        selection.set(kotlin.math.min(x0, x1), kotlin.math.min(y0, y1), kotlin.math.max(x0, x1), kotlin.math.max(y0, y1))
    }

    private fun dp(value: Int): Int = (value * density).toInt()
    private fun sp(value: Int): Float =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, value.toFloat(), resources.displayMetrics)

    private fun alpha(color: Int, a: Float): Int =
        (color and 0x00FFFFFF) or ((a * 255).toInt() shl 24)
}
