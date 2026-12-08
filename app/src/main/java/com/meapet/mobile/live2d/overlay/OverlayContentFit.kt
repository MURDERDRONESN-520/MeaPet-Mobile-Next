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

package com.meapet.mobile.live2d.overlay

import kotlin.math.min

/**
 * 悬浮窗「内容框铺窗」的几何（纯函数；绘制侧与窗口侧共用一份，避免两边各算一遍而分家）。
 *
 * 为什么要它：悬浮窗透明死区实测占窗面积 68.5%（工作项 evidence）。缩窗必须同时把
 * contain 的目标从「画布」换成「内容框」——只缩窗不换目标，contain 会让角色跟着窗口
 * 一起变小（视觉尺寸回归）。
 *
 * 坐标链（本仓 overlay 的约定）：
 * 1. `modelMatrix`（每帧 `setWidth(2f)`，绝对赋值）把模型映到 clip：画布 x∈[-1,1]、
 *    y∈[-cr, cr]，cr = canvasHeight/canvasWidth，**clip y 向上**、两轴同单位；
 *    layout 若带平移，就体现在 clip 里，下面的换算不需要知道它（量的是像素实际落点）。
 * 2. `projection` 把 clip 映到 NDC：`p_ndc = (a·u + tx, b·v + ty)`。
 * 3. NDC → 窗口像素：`x_px = (x_ndc + 1)/2·W`，`y_px = (1 - y_ndc)/2·H`（屏幕 y 向下）。
 */
object OverlayContentFit {

    /** clip 单位下的矩形：中心 (cx,cy) + 半宽半高。 */
    data class Units(val cx: Float, val cy: Float, val hhx: Float, val hhy: Float)

    /** projection 的四个分量。 */
    data class Projection(val a: Float, val b: Float, val tx: Float, val ty: Float)

    /** 全画布（未量测时的退化目标）：`setWidth(2f)` 之后画布就是它。 */
    fun fullCanvas(canvasAspect: Float): Units {
        val cr = if (canvasAspect > 0f) 1f / canvasAspect else 1f
        return Units(0f, 0f, 1f, cr)
    }

    /**
     * 把 [rect] 铺进 winW×winH：contain（长边贴边、短边留白，任何像素都不裁）、矩形居中。
     *
     * `rect = fullCanvas` 时与旧的 `if (canvasRatio < displayRatio) setWidth+scale(1, aspect)
     * else setHeight+scale(1/aspect, 1)` 两分支**逐元素等价**（有单测钉住），
     * 所以未量测/量测失败时画面与改动前一致。
     */
    fun fit(winW: Int, winH: Int, rect: Units): Projection? {
        if (winW <= 0 || winH <= 0 || rect.hhx <= 0f || rect.hhy <= 0f) return null
        val s = min(winW / (2f * rect.hhx), winH / (2f * rect.hhy))
        val a = 2f * s / winW
        val b = 2f * s / winH
        return Projection(a, b, -a * rect.cx, -b * rect.cy)
    }

    /**
     * 量测到的窗口像素框 → clip 单位框（含 pad），并给出**建议窗口尺寸**（内容框 + 2×pad）。
     *
     * 两者是同一个量的两种单位，必须一起给出：窗口按建议尺寸缩、绘制按单位框铺，
     * 只要 pad 对称就有 `2·hhx·s == 建议窗宽`，于是 `s` 与量测时的绝对尺度恒等
     * ——这就是「缩窗后角色不变大不变小」的全部依据，单测直接断言这条。
     *
     * @param proj 量测那一帧实际用的 projection（px→clip 要沿它反解，layout 平移自动吸收）
     * @param padPx 四周留白，给待机/动作振幅兜底
     */
    fun measure(
        proj: Projection,
        winW: Int,
        winH: Int,
        left: Int,
        top: Int,
        right: Int,
        bottom: Int,
        padPx: Int
    ): Pair<Units, Pair<Int, Int>>? {
        if (proj.a == 0f || proj.b == 0f || winW <= 0 || winH <= 0) return null
        if (right < left || bottom < top) return null

        // px → NDC → clip（闭区间右端 +1px 与探针口径一致）
        fun u(x: Int) = ((2f * x / winW) - 1f - proj.tx) / proj.a
        fun v(yDown: Int) = ((1f - 2f * yDown / winH) - proj.ty) / proj.b

        val u0 = u(left); val u1 = u(right + 1)
        val vTop = v(top); val vBot = v(bottom + 1)
        val hhx = kotlin.math.abs(u1 - u0) * 0.5f
        val hhy = kotlin.math.abs(vTop - vBot) * 0.5f
        if (hhx <= 0f || hhy <= 0f) return null

        // 量测时每 clip 单位多少像素（contain 各向同性，两轴同值）
        val pxPerUnit = proj.a * winW / 2f
        if (pxPerUnit <= 0f) return null
        val padUnits = padPx / pxPerUnit

        val units = Units(
            cx = (u0 + u1) * 0.5f,
            cy = (vTop + vBot) * 0.5f,
            hhx = hhx + padUnits,
            hhy = hhy + padUnits
        )
        val newW = right - left + 1 + 2 * padPx
        val newH = bottom - top + 1 + 2 * padPx
        return units to (newW to newH)
    }

    /**
     * 立绘按**绝对尺度**画：pxPerUnit = 每 clip 单位多少像素，内容中心钉在窗中心。
     *
     * 与 [fit] 的分工就是这一条：fit 让内容铺满窗口（窗=立绘的框，两者合一，
     * 于是「窗口大小」和「立绘大小」抢同一个自由度）；fixedScale 让窗口只是一个矩形——
     * 比立绘小就裁、比立绘大就留白，大小与形状各管各的。
     */
    fun fixedScale(winW: Int, winH: Int, center: Units?, pxPerUnit: Float): Projection? {
        if (winW <= 0 || winH <= 0 || pxPerUnit <= 0f) return null
        val a = 2f * pxPerUnit / winW
        val b = 2f * pxPerUnit / winH
        return Projection(a, b, -a * (center?.cx ?: 0f), -b * (center?.cy ?: 0f))
    }

}
