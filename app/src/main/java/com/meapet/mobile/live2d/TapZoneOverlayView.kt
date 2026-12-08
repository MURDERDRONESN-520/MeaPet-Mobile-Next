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

package com.meapet.mobile.live2d

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.view.View
import com.meapet.mobile.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * 开发者选项「显示触摸 T 字」：把命中框与分区线画在屏幕上。
 *
 * **为什么是普通 View 而不是 Compose 层**：它必须和 `GLSurfaceView` 用**同一个坐标空间**，
 * 否则"覆盖层显示的位置"和"实际能点到的位置"本身就会不一致，这个工具就成了第二个真值——
 * 而它存在的目的正是抓这种不一致。所以它由 MainActivity 以与 glSurfaceView 相同的
 * LayoutParams（MATCH_PARENT）加进同一个 FrameLayout。
 *
 * 它也不自己算几何：矩形直接取 [Live2dDelegate.hitRect]，也就是命中判定用的那个函数；
 * 交点取 [PetPlacement]，也就是绘制用的那份。两边读同一处，画错了就是真错了。
 */
class TapZoneOverlayView(context: Context) : View(context) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    // 分区标签构造期解析（i18n L3 批 B3b）：开发者调试覆盖层，不追语言热切换。
    private val labelTop = context.getString(R.string.tapzone_top)
    private val labelBottomLeft = context.getString(R.string.tapzone_bottom_left)
    private val labelBottomRight = context.getString(R.string.tapzone_bottom_right)

    private val border = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 3f
        color = Color.parseColor("#CCFF3D00")
        pathEffect = DashPathEffect(floatArrayOf(14f, 9f), 0f)
    }
    private val split = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 3f
        color = Color.parseColor("#CC00E676")
    }
    private val knob = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.parseColor("#CC00E676")
    }
    private val label = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = 30f
        color = Color.WHITE
    }

    init {
        // 不可点击、不抢焦点：覆盖层一旦吞掉触摸，它就改变了自己要观测的那个行为
        isClickable = false
        isFocusable = false
        // 没有背景的裸 View 默认不画，这里必须显式要 onDraw
        setWillNotDraw(false)
        scope.launch {
            PetPlacement.tick.collect { postInvalidateOnAnimation() }
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        // 调位长按激活期间 T 是「长按成功」的信号（用户 2026-11-07），
        // 与开发者选项是两个来源，并集显示；tick 一动这里就重读两个 @Volatile。
        if (!PetPlacement.showTapZones && !PetPlacement.adjustArmed) return
        val r = Live2dDelegate.getInstance().hitRect() ?: return
        canvas.drawRect(r.left, r.top, r.right, r.bottom, border)

        val (jx, jy) = PortraitFit.junctionPoint(r)
        // 横线：整幅宽，因为它就是分界
        canvas.drawLine(r.left, jy, r.right, jy, split)
        // 竖线只在下半：一横加一竖分，合起来是个 T
        canvas.drawLine(jx, jy, jx, r.bottom, split)
        canvas.drawCircle(jx, jy, 12f, knob)

        canvas.drawText(labelTop, (r.left + 12f), (r.top + 40f), label)
        canvas.drawText(labelBottomLeft, (r.left + 12f), (jy + 48f), label)
        canvas.drawText(labelBottomRight, (jx + 12f), (jy + 48f), label)
    }

    /** 从窗口移除时收掉协程，别让采集器挂在已死的 View 上。 */
    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        scope.cancel()
    }
}
