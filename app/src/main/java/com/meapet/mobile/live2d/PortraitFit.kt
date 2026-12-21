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
    /**
     * Live2D 内容的命中/布局基准：后端离屏是**正方形**纹理，等比 contain 后内容
     * 在纹理里占 [aspect] 的宽、满高；主界面把它整张贴进正方形 contain 框后，
     * 内容实际占屏就是这个框按 aspect 水平内缩居中的子矩形。
     * 与 [PetTexturePresenter.drawMainWindow] 的绘制逐像素同源（pet-hitbox-debt）。
     */
    fun live2dContentRect(w: Int, h: Int, aspect: Float): Rect {
        val canvas = containRect(w, h, 1f) // 正方形贴底框（整张纹理的绘制区）
        val cw = (canvas.right - canvas.left) * aspect.coerceIn(0.05f, 1f)
        val cx = (canvas.left + canvas.right) * 0.5f
        return Rect(cx - cw * 0.5f, canvas.top, cx + cw * 0.5f, canvas.bottom)
    }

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
     * 悬浮窗 PNG 立绘的绝对高矩形（overlay-form-switch-and-png-path）。
     *
     * 与 Live2D 的 `OverlayContentFit.fixedScale` 同语义：立绘高恒等于 [fixedH]（立绘高格 +
     * 两指/长按写它），中心钉在表面中心，矩形可以越出表面——越出部分被 GL 裁掉，
     * 边框就是裁切线（「窗是命中区，裁不裁是人的事」，2026-11-15 裁）。
     * 摆位不参与：摆位不管悬浮窗（2026-11-02 裁），悬浮窗定位靠拖窗。
     *
     * [fixedH] <= 0 = 没有绝对高可吃（主界面路径），退回 [containRect] 贴底基准。
     */
    fun overlayRect(w: Int, h: Int, aspect: Float, fixedH: Float): Rect {
        if (fixedH <= 0f) return containRect(w, h, aspect)
        if (w <= 0 || h <= 0 || aspect <= 0f) return Rect(0f, 0f, 0f, 0f)
        val rw = fixedH * aspect
        val cx = w * 0.5f
        val cy = h * 0.5f
        return Rect(cx - rw * 0.5f, cy - fixedH * 0.5f, cx + rw * 0.5f, cy + fixedH * 0.5f)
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
     * 基准矩形的**每形象校准**：整张图按 contain 水平居中（PNG）或按构造居中（Live2D），
     * 但"图里的角色"对可替换立绘不一定居中——不对称的透明边距会让基准框中心落在
     * 角色身体的偏移位置上（pet-hitbox-debt）。dx/dy 是**屏幕宽/高的比例**（正=右/下，
     * 与 [Placement] 同口径、换机后同一个值成立），每形象一份、人工调（人裁 2026-12-10：
     * 基本无法自动计算）。
     *
     * 只作用于基准矩形：命中、分区交点（恒为矩形中心）、可达带都跟着它走；
     * 绘制侧与悬浮窗投影不吃它——校准补的是"哪儿算点到"，不是"画面挪到哪"。
     */
    fun calibrate(base: Rect, w: Int, h: Int, dx: Float, dy: Float): Rect {
        if (w <= 0 || h <= 0 || (dx == 0f && dy == 0f)) return base
        val ox = dx * w
        val oy = dy * h
        return Rect(base.left + ox, base.top + oy, base.right + ox, base.bottom + oy)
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
