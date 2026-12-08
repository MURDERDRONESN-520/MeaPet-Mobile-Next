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

/**
 * 立绘的「画在哪」与「点到哪算点到」共用同一套几何。
 *
 * 抽成纯函数的理由：命中判定与绘制必须逐像素一致，否则会出现
 * "看得见的地方点不出反应、图外空白反而触发取诗"。
 *
 * 但**基准矩形每种形态各一个**，不是一条公式通吃：
 * - PNG 立绘的基准是 [containRect]（贴底最大内接框）；
 * - Live2D 的基准是 [Live2dDelegate] 里那个手调归一化矩形——它近似的是
 *   `Live2dManager` 的 Cubism 投影把模型画到哪，**根本不经过 containRect**。
 * 两者共用同一份 [Placement]，改规则只改 [place] 一处。
 */
object PortraitFit {

    /** 屏幕坐标系（y 向下）里的一个矩形。 */
    data class Rect(val left: Float, val top: Float, val right: Float, val bottom: Float)

    /**
     * 用户的摆位。
     *
     * @param dx 水平平移，**占屏幕宽的比例**（正=向右）；0 = 不挪
     * @param dy 垂直平移，**占屏幕高的比例**（正=向下）；0 = 不挪
     * @param scale 基准框的放大倍数；1 = 原样
     *
     * 用屏幕比例而不是像素，是为了与分辨率无关——换机（备份带过去）后同一个值仍然成立。
     */
    data class Placement(val dx: Float = 0f, val dy: Float = 0f, val scale: Float = 1f)

    /**
     * contain：长边铺满、短边留白，**底部对齐、水平居中**。这是 PNG 立绘的基准框。
     *
     * @param w 表面宽（px）
     * @param h 表面高（px）
     * @param aspect 图片宽高比（w/h）
     */
    fun containRect(w: Int, h: Int, aspect: Float): Rect {
        if (w <= 0 || h <= 0 || aspect <= 0f) return Rect(0f, 0f, 0f, 0f)
        var targetH = h.toFloat()
        var targetW = h * aspect
        if (targetW > w) {
            targetW = w.toFloat()
            targetH = w / aspect
        }
        val left = (w - targetW) * 0.5f
        val bottom = h.toFloat()
        return Rect(left, bottom - targetH, left + targetW, bottom)
    }

    /**
     * 把摆位作用到**任意基准矩形**上。
     *
     * 缩放锚在**底边中心**而不是几何中心：角色的脚在这里，放大时脚不漂、
     * 不会一半沉到屏幕外。默认 [Placement] 是恒等变换。
     */
    fun place(base: Rect, w: Int, h: Int, p: Placement): Rect {
        val bw = base.right - base.left
        val bh = base.bottom - base.top
        if (bw <= 0f || bh <= 0f || w <= 0 || h <= 0) return base
        val nw = bw * p.scale
        val nh = bh * p.scale
        val anchorX = (base.left + base.right) * 0.5f + p.dx * w
        val anchorY = base.bottom + p.dy * h
        return Rect(anchorX - nw * 0.5f, anchorY - nh, anchorX + nw * 0.5f, anchorY)
    }

    /**
     * 分区 T 的交点（屏幕坐标）。
     *
     * **恒为矩形中心**（用户 2026-11-04 裁 A：「交点是矩形中点，依附于模型，何来独立」）。
     * 之前把它做成每套形象可独立存放的两个字段，等于凭空加一个自由度——
     * 不同比例的形象中点本来就不同，那个"漂"正是分区语义在正常工作。
     */
    fun junctionPoint(rect: Rect): Pair<Float, Float> =
        ((rect.left + rect.right) * 0.5f) to ((rect.top + rect.bottom) * 0.5f)

    /** 分区语音的三块：一横在上、竖分在下，合起来是个 T。 */
    enum class TapZone { UPPER, LOWER_LEFT, LOWER_RIGHT }

    /**
     * Live2D 的**基准**命中矩形（px）：手调出来近似"Cubism 投影把模型画到哪"的，
     * 不是 containRect 的结果——`Live2dManager` 用自己的 `CubismMatrix44` 画，不经过 contain。
     *
     * 挪到这里来是为了让像素矩形与 clip 仿射**共用同一份定义**（见 [clipAffine]）：
     * 两处各写一份常量的话，摆位就会从"一份变换"退化成"两套近似"，那正是要防的分家。
     */
    private const val LIVE2D_NX_HALF = 0.45f
    private const val LIVE2D_NY_TOP = 0.66f
    private const val LIVE2D_NY_BOTTOM = -0.44f

    fun live2dBaseRect(w: Int, h: Int): Rect {
        if (w <= 0 || h <= 0) return Rect(0f, 0f, 0f, 0f)
        return Rect(
            left = (1f - LIVE2D_NX_HALF) * 0.5f * w,
            top = (1f - LIVE2D_NY_TOP) * 0.5f * h,
            right = (1f + LIVE2D_NX_HALF) * 0.5f * w,
            bottom = (1f - LIVE2D_NY_BOTTOM) * 0.5f * h,
        )
    }

    /**
     * [place] 那个像素空间变换在 **clip 空间**的等价仿射：`p' = scale·p + translate`。
     *
     * 推导（x 向；y 向同理，注意 screen y 向下而 clip y 向上）：
     *   x' = (x-cx)·s + cx + dx·w   ⇒   nx' = s·nx + [(1-s)·ncx + 2·dx]
     *   y' = (y-by)·s + by + dy·h   ⇒   ny' = s·ny + [(1-s)·nby - 2·dy]
     * 其中 cx/nx 是基准矩形**中心**、by/ny 是基准矩形**底边**——与 [place] 的缩放锚点一致。
     *
     * 存在的理由：Live2D 的绘制走 Cubism 投影，命中走像素矩形。两边必须能证明是同一个变换，
     * 否则就是"画面不动、只有命中框在动"。这条不变量由测试直接断言 `transformX/transformY`。
     */
    fun clipAffine(base: Rect, w: Int, h: Int, p: Placement): Triple<Float, Float, Float> {
        val ncx = ((base.left + base.right) * 0.5f / w) * 2f - 1f
        val nby = 1f - 2f * (base.bottom / h)
        val tx = (1f - p.scale) * ncx + 2f * p.dx
        val ty = (1f - p.scale) * nby - 2f * p.dy
        return Triple(p.scale, tx, ty)
    }

    /**
     * 摆位偏移的**可达带**。判据是"身子至少留一成屏宽/屏高在画面里当把手"，
     * 不是"偏移不超过屏幕的某个固定比例"。
     *
     * 为什么不能用固定比例：`place()` 把缩放锚在**底边**，所以 `dy` 每走 1 屏高，
     * 是**底边**走 1 屏高，而头顶出去多少取决于身子多高多矮。本机内置 Live2D 的基准框
     * 占 y∈[272,1152]，要把 0.3 倍（身子 264px）整个贴到上沿，底边得走到 ≈264
     * ⇒ dy ≈ -0.555；旧的固定轨 ±0.4 只让它走到 512，上面空着一大片也拖不上去
     * （用户 2026-11-04 报「向上拖无法到顶，向下没有这个问题」——向下本来就只需要 0.35，所以没露馅）。
     *
     * 带随**形态、画布与当前缩放**变，所以它是现算的，不是又一个常量。
     *
     * 缩放一变就要用**新缩放**重夹一次（`zoomPetScale` 里做）：底边锚定的身子往下压到带端时，
     * 露在屏里的是一截**上缘**，此时再缩小会把那一截一起收掉——不重夹就能把形象整个拖没。
     * 往上端与左右两端没有这个问题（放大只让身子多往屏里长），但重夹对它们是无害的恒等。
     */
    data class OffsetBand(val xMin: Float, val xMax: Float, val yMin: Float, val yMax: Float) {
        fun clampX(v: Float): Float = v.coerceIn(xMin, xMax)
        fun clampY(v: Float): Float = v.coerceIn(yMin, yMax)
    }

    fun offsetBand(base: Rect, w: Int, h: Int, scale: Float): OffsetBand {
        val nw = (base.right - base.left) * scale
        val nh = (base.bottom - base.top) * scale
        val cx = (base.left + base.right) * 0.5f
        val keepX = 0.1f * w
        val keepY = 0.1f * h
        // 左右：锚点是水平中心，要求至少 keepX 的身子还在屏内
        val xMin = (keepX - nw * 0.5f - cx) / w
        val xMax = (w - keepX + nw * 0.5f - cx) / w
        // 上下：锚点是底边。往上顶到"底边离上沿只剩 keepY"，往下压到"头顶离下沿只剩 keepY"
        val yMin = (keepY - base.bottom) / h
        val yMax = (h - keepY + nh - base.bottom) / h
        return OffsetBand(xMin, xMax, yMin, yMax)
    }

    /**
     * 落在 T 的哪一块。交点由**当前矩形**推出，所以拖动与缩放之后分区跟着模型一起走。
     *
     * 这是纯函数：命中判定只认它，不再各自散着写 nx/ny 比较——
     * 免得日后分区规则又要改三个地方（今天已经为这事修过两轮）。
     */
    fun zoneOf(rect: Rect, x: Float, y: Float): TapZone {
        val (jx, jy) = junctionPoint(rect)
        return if (y < jy) TapZone.UPPER
        else if (x < jx) TapZone.LOWER_LEFT
        else TapZone.LOWER_RIGHT
    }
}
