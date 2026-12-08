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

package com.meapet.mobile.tts.translation

import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * 译文贴图的**布局纯函数**（零 Android 依赖，可 JVM 单测）——决定"译文框放不下时怎么拓宽"。
 *
 * 设计口径（人裁 2026-11-27，蛋糕比喻）：
 * - **先切蛋糕**：[partitionBudgets] 用全量 OCR 框一次性做网格中线切分，把整屏切成互不重叠的预算块，
 *   每块是某框"最多能扩到的区域"——块与块天然不重叠，杜绝互相侵占；
 * - **再各切各的**：译文出来后在该预算块内按长度用 [fit] 决定实际扩多少（横向→竖向→缩字号）；
 * - 全程在物理像素空间计算，坐标换算在入口做，避开截图非等比缩放 sx≠sy 的口径错误。
 *
 * 字符宽度沿用现有 estimateLines 的 0.9em 近似（见 [estimateLines]），不引入 TextView 依赖；
 * 若将来要按 CJK/拉丁分档，只改 [charWidthPx] 一处即可，其余不动。
 */
object TranslationLayout {

    const val MIN_SP = 8f
    const val MAX_SP = 18f
    /** 行高系数：与旧 buildClusterView 的 autoSize 判定一致。 */
    const val LINE_HEIGHT_FACTOR = 1.2f
    /** 字符宽度系数：与旧 estimateLines 的 0.9f 一致。 */
    const val CHAR_WIDTH_FACTOR = 0.9f

    /** 纯 Kotlin 矩形，物理像素，right/bottom 为开边界。不依赖 android.graphics.Rect（单测 stub 里它的方法不执行）。 */
    data class LayoutRect(val left: Int, val top: Int, val right: Int, val bottom: Int) {
        val width: Int get() = right - left
        val height: Int get() = bottom - top
        val centerX: Float get() = (left + right) / 2f
        fun intersects(o: LayoutRect) = left < o.right && right > o.left && top < o.bottom && bottom > o.top
        fun contains(o: LayoutRect) = left <= o.left && top <= o.top && right >= o.right && bottom >= o.bottom
        fun union(o: LayoutRect) = LayoutRect(
            min(left, o.left), min(top, o.top), max(right, o.right), max(bottom, o.bottom),
        )
    }

    data class FitResult(val rect: LayoutRect, val sp: Float)
    data class Padding(val horizontal: Int, val vertical: Int)

    /** 取帧坐标框 [x1,y1,x2,y2] → 物理像素矩形。 */
    fun scaleBox(box: IntArray, sx: Float, sy: Float): LayoutRect =
        LayoutRect(
            (box[0] * sx).toInt(), (box[1] * sy).toInt(),
            (box[2] * sx).toInt(), (box[3] * sy).toInt(),
        )

    private fun charWidthPx(textSizePx: Float): Float =
        max(1f, textSizePx * CHAR_WIDTH_FACTOR)

    /**
     * 切蛋糕：把整屏一次性切成互不重叠的预算块，每块对应一个框"最多能扩到的区域"。
     *
     * 算法（网格中线切分）：
     * 1. 分行：按 y 中心排序后贪心分组，y 中心距落在同行阈值（行高均值）内的归为一行；
     * 2. 行内左右界：按 x 排序，相邻框取两框边界中点（中线）为分界——中线必在两框之间，不切到原框；
     * 3. 行间上下界：相邻行取"上行最大 bottom"与"下行最小 top"的中点；
     * 4. 每个框的预算块 top 固定为其原框 top（与 fit 的 top 固定语义一致），bottom 取行间下界；
     * 5. 横向对称化：以原框中心为轴取可达半径（左右预算的较小者）——用户选"左右对称"的固有取舍。
     *
     * 块与块不重叠（横有中线、纵有行中线），因此各框在自己的块内无论怎么扩都不会侵占邻居。
     */
    fun partitionBudgets(
        allBoxes: List<IntArray>,
        sx: Float, sy: Float,
        screenW: Int, screenH: Int,
    ): List<LayoutRect> {
        if (allBoxes.isEmpty()) return emptyList()
        val rects = allBoxes.map { scaleBox(it, sx, sy) }
        val n = rects.size

        // 1. 分行：按 y 中心排序，贪心归行
        val orderByY = rects.indices.sortedBy { rects[it].top + rects[it].height / 2f }
        val rowOf = IntArray(n) { -1 }
        val rows = mutableListOf<MutableList<Int>>()
        var curRow = mutableListOf<Int>()
        var curCenter = 0f
        for (idx in orderByY) {
            val cy = (rects[idx].top + rects[idx].bottom) / 2f
            if (curRow.isEmpty()) {
                curCenter = cy
                curRow.add(idx)
                continue
            }
            val rowHeight = curRow.sumOf { rects[it].height.toDouble() }.toFloat() / curRow.size
            val threshold = max(1f, rowHeight * ROW_MERGE_FACTOR)
            if (kotlin.math.abs(cy - curCenter) <= threshold) {
                curRow.add(idx)
                curCenter = (curCenter * (curRow.size - 1) + cy) / curRow.size
            } else {
                rows.add(curRow)
                curRow = mutableListOf(idx)
                curCenter = cy
            }
        }
        if (curRow.isNotEmpty()) rows.add(curRow)

        // 2. 行内左右界：按 x 排序，相邻取中线
        val budgets = arrayOfNulls<LayoutRect>(n)
        for (row in rows) {
            val byX = row.sortedBy { rects[it].left }
            for (pos in byX.indices) {
                val idx = byX[pos]
                val r = rects[idx]
                val left = if (pos == 0) 0 else {
                    val prev = rects[byX[pos - 1]]
                    ((prev.left + prev.right) / 2 + (r.left + r.right) / 2) / 2
                }
                val right = if (pos == byX.lastIndex) screenW else {
                    val next = rects[byX[pos + 1]]
                    ((next.left + next.right) / 2 + (r.left + r.right) / 2) / 2
                }
                budgets[idx] = LayoutRect(
                    max(0, min(left, r.left)), r.top,
                    min(screenW, max(right, r.right)), screenH,
                )
            }
        }

        // 3. 行间上下界：相邻行取中线，收紧每行的 bottom
        for (ri in rows.indices) {
            val rowBottom = rows[ri].maxOf { rects[it].bottom }
            val budgetBottom = if (ri == rows.lastIndex) screenH else {
                val nextTop = rows[ri + 1].minOf { rects[it].top }
                (rowBottom + nextTop) / 2
            }
            for (idx in rows[ri]) {
                val b = budgets[idx]!!
                budgets[idx] = LayoutRect(b.left, b.top, b.right, max(b.bottom.coerceAtMost(budgetBottom), rects[idx].bottom))
            }
        }

        // 4. 横向对称化：以原框中心为轴取可达半径（左右预算较小者）
        for (idx in rects.indices) {
            val r = rects[idx]
            val b = budgets[idx]!!
            val half = max(0f, min(r.centerX - b.left, b.right - r.centerX))
            val left = max(0, floor(r.centerX - half).toInt())
            val right = min(screenW, left + (2 * half).roundToInt())
            budgets[idx] = LayoutRect(left, b.top, right.coerceAtLeast(left + r.width), b.bottom)
        }
        return budgets.map { it!! }
    }

    private const val ROW_MERGE_FACTOR = 0.75f

    /** 估算文本在给定宽度下的行数：按 \n 分段，每段按平均字宽折行（沿用旧口径）。 */
    fun estimateLines(text: String, widthPx: Int, textSizePx: Float): Int {
        val perLine = max(1, (widthPx / charWidthPx(textSizePx)).toInt())
        return text.split('\n').sumOf { max(1, (it.length + perLine - 1) / perLine) }
    }

    /** 文本单行最大宽度（含 \n 取最长段）——estimateLines 的反函数，用于横向应扩到多宽。 */
    fun measureSingleLineWidth(text: String, textSizePx: Float): Int {
        val maxLen = text.split('\n').maxOf { it.length }
        return ceil(maxLen * charWidthPx(textSizePx)).toInt()
    }

    /**
     * 在 [box] 基础上、不超出 [maxRect] 地把译文塞进去：横向优先 → 竖向 → 缩字号。
     *
     * 返回不变量：rect ⊆ maxRect、rect.centerX ≈ box.centerX（±1px）、rect.top == box.top、
     * MIN_SP ≤ sp ≤ MAX_SP。竖向只向下扩（top 固定）。
     */
    fun fit(
        text: String,
        box: LayoutRect,
        maxRect: LayoutRect,
        density: Float,
        minSp: Float = MIN_SP,
        maxSp: Float = MAX_SP,
        padding: Padding = Padding(0, 0),
    ): FitResult {
        if (text.isBlank()) return FitResult(box, maxSp)

        fun needH(w: Int, sp: Float): Int =
            ceil(estimateLines(text, w, sp * density) * (sp * density * LINE_HEIGHT_FACTOR)).toInt()

        val availW0 = box.width - padding.horizontal
        val availH0 = box.height - padding.vertical
        // 1) 短译文：原框 + 最大字号放得下 → 完全不动
        if (needH(availW0, maxSp) <= availH0) return FitResult(box, maxSp)

        // 对称可达的最大宽度（横向扩的硬上限）
        val half = max(0f, min(box.centerX - maxRect.left, maxRect.right - box.centerX))
        val maxSymW = min(maxRect.width, floor(2 * half).toInt()).coerceAtLeast(box.width)

        // 2) 横向优先：扩到"最长单行"所需宽度（钳到对称上限），高度不变
        val singleW = measureSingleLineWidth(text, maxSp * density) + padding.horizontal
        val w = max(box.width, min(singleW, maxSymW))
        if (needH(w - padding.horizontal, maxSp) <= availH0) {
            return FitResult(symmetricRect(box.centerX, w, box.top, box.bottom), maxSp)
        }

        // 3) 横向到极限 → 竖向向下扩
        val maxH = maxRect.bottom - box.top
        val neededH = needH(w - padding.horizontal, maxSp) + padding.vertical
        val h = max(box.height, min(neededH, maxH))
        val rectMax = symmetricRect(box.centerX, w, box.top, box.top + h)
        if (needH(w - padding.horizontal, maxSp) <= h - padding.vertical) {
            return FitResult(rectMax, maxSp)
        }

        // 4) 都到极限 → 缩字号兜底
        var sp = maxSp - 1f
        while (sp >= minSp) {
            if (needH(w - padding.horizontal, sp) <= h - padding.vertical) {
                val realH = max(box.height, min(needH(w - padding.horizontal, sp) + padding.vertical, h))
                return FitResult(
                    LayoutRect(rectMax.left, box.top, rectMax.right, box.top + realH), sp,
                )
            }
            sp -= 1f
        }
        // 5) 极端超长：最大框 + 最小字号（TextView 裁切，与现状一致）
        return FitResult(rectMax, minSp)
    }

    /** 以 centerX 为轴、宽 w 的矩形（左右取整，中心偏移 ≤1px）。 */
    private fun symmetricRect(centerX: Float, w: Int, top: Int, bottom: Int): LayoutRect {
        val left = (centerX - w / 2f).roundToInt()
        return LayoutRect(left, top, left + w, bottom)
    }
}
