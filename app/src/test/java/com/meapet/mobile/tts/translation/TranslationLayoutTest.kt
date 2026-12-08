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

import com.meapet.mobile.tts.translation.TranslationLayout.FitResult
import com.meapet.mobile.tts.translation.TranslationLayout.LayoutRect
import com.meapet.mobile.tts.translation.TranslationLayout.Padding
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [TranslationLayout] 布局纯函数的钉：先切蛋糕（预算块互不重叠）再各切各的（fit 按需扩）。
 * 算法错一格，译文就会压到邻居或裁行——这里用纯 Kotlin 矩形逐条断言，零 Android 依赖。
 */
class TranslationLayoutTest {

    private val screenW = 1000
    private val screenH = 1000
    private val sx = 1f
    private val sy = 1f
    private val density = 1f

    private fun partition(vararg boxes: IntArray) =
        TranslationLayout.partitionBudgets(boxes.toList(), sx, sy, screenW, screenH)

    // ── partitionBudgets（切蛋糕）──────────────────────

    @Test
    fun partition_budgetBlocks_neverOverlap() {
        // 核心不变量：任意两块互不重叠（横有中线、纵有行中线）
        val boxes = listOf(
            intArrayOf(100, 100, 200, 120),
            intArrayOf(260, 100, 360, 120),   // 同行右邻
            intArrayOf(120, 150, 220, 170),   // 下方行
            intArrayOf(400, 300, 600, 320),   // 远处独立
        )
        val budgets = TranslationLayout.partitionBudgets(boxes, sx, sy, screenW, screenH)
        assertEquals(boxes.size, budgets.size)
        for (i in budgets.indices) for (j in i + 1 until budgets.size) {
            assertFalse("块 $i 与 $j 不应重叠", budgets[i].intersects(budgets[j]))
        }
    }

    @Test
    fun partition_eachBudget_containsItsOriginalBox() {
        val boxes = listOf(
            intArrayOf(100, 100, 200, 120),
            intArrayOf(260, 100, 360, 120),
            intArrayOf(120, 150, 220, 170),
        )
        val budgets = TranslationLayout.partitionBudgets(boxes, sx, sy, screenW, screenH)
        for (i in boxes.indices) {
            assertTrue("块 $i 必须包含原框", budgets[i].contains(TranslationLayout.scaleBox(boxes[i], sx, sy)))
        }
    }

    @Test
    fun partition_singleBox_expandsFullScreen() {
        val b = partition(intArrayOf(400, 300, 600, 320))[0]
        // 单框：横向以 center 500 对称到全屏，竖向到屏底
        assertEquals(0, b.left)
        assertEquals(screenW, b.right)
        assertEquals(screenH, b.bottom)
    }

    @Test
    fun partition_sameRowNeighbor_symmetricByMidline() {
        // 两同行框，中线在 (200+260)/2=230；各框预算经对称化后仍不重叠
        val budgets = partition(
            intArrayOf(100, 100, 200, 120),
            intArrayOf(260, 100, 360, 120),
        )
        assertFalse(budgets[0].intersects(budgets[1]))
        assertTrue(budgets[0].contains(TranslationLayout.scaleBox(intArrayOf(100, 100, 200, 120), sx, sy)))
        assertTrue(budgets[1].contains(TranslationLayout.scaleBox(intArrayOf(260, 100, 360, 120), sx, sy)))
    }

    @Test
    fun partition_denseOverlappingBoxes_noOverlap() {
        // 密集小字：相邻框 x 边界几乎接触，仍要靠中线切开
        val boxes = (0..5).map { i -> intArrayOf(50 + i * 100, 100, 140 + i * 100, 120) }
        val budgets = TranslationLayout.partitionBudgets(boxes, sx, sy, screenW, screenH)
        for (i in budgets.indices) for (j in i + 1 until budgets.size) {
            assertFalse("密集框 $i/$j 不应重叠", budgets[i].intersects(budgets[j]))
        }
    }

    // ── estimateLines / measureSingleLineWidth ─────────

    @Test
    fun estimateLines_handlesNewlinesAndEmptySegments() {
        // textSizePx=10 → 字宽 9；宽度 20 → 每行 2 字；"ab"(1) "\n"(空→1) "c"(1) → 3 行
        assertEquals(3, TranslationLayout.estimateLines("ab\n\nc", 20, 10f))
    }

    @Test
    fun measureSingleLineWidth_takesLongestSegment() {
        // "a" / "bbbb"(4 字) → 4 * (10*0.9=9) = 36
        assertEquals(36, TranslationLayout.measureSingleLineWidth("a\nbbbb", 10f))
    }

    // ── fit ────────────────────────────────────────────

    @Test
    fun fit_shortText_keepsOriginalBoxAndMaxSp() {
        val box = LayoutRect(100, 100, 200, 150)
        val max = LayoutRect(0, 0, 1000, 1000)
        val r = TranslationLayout.fit("OK", box, max, density)
        assertEquals(box, r.rect)
        assertEquals(TranslationLayout.MAX_SP, r.sp)
    }

    @Test
    fun fit_blankText_keepsOriginalBox() {
        val box = LayoutRect(100, 100, 200, 150)
        val max = LayoutRect(0, 0, 1000, 1000)
        assertEquals(box, TranslationLayout.fit("", box, max, density).rect)
    }

    @Test
    fun fit_longText_expandsHorizontallyToNeedWidth() {
        val text = "a".repeat(30)
        val box = LayoutRect(100, 100, 200, 150)
        val max = LayoutRect(0, 0, 1000, 1000)
        val r = TranslationLayout.fit(text, box, max, density)
        assertTrue(r.rect.width > box.width)
        assertTrue(r.rect.width <= 300)
        assertEquals(box.height, r.rect.height)
        assertEquals(TranslationLayout.MAX_SP, r.sp)
        assertSymmetric(r, box, max)
    }

    @Test
    fun fit_horizontalLimit_thenVertical() {
        val text = "a".repeat(30)
        val box = LayoutRect(100, 100, 200, 150)
        val max = LayoutRect(0, 0, 240, 1000)
        val r = TranslationLayout.fit(text, box, max, density)
        assertEquals(180, r.rect.width)
        assertTrue(r.rect.height > box.height)
        assertEquals(TranslationLayout.MAX_SP, r.sp)
        assertSymmetric(r, box, max)
    }

    @Test
    fun fit_verticalLimit_thenShrinkSp() {
        val text = "a".repeat(30)
        val box = LayoutRect(40, 100, 140, 150)
        val max = LayoutRect(0, 0, 180, 160)
        val r = TranslationLayout.fit(text, box, max, density)
        assertTrue(r.sp < TranslationLayout.MAX_SP)
        assertTrue(r.sp >= TranslationLayout.MIN_SP)
        assertTrue(max.contains(r.rect))
        assertEquals(box.top, r.rect.top)
        assertSymmetric(r, box, max)
    }

    @Test
    fun fit_extremeText_minSpAndMaxRect() {
        val text = "a".repeat(500)
        val box = LayoutRect(40, 100, 140, 150)
        val max = LayoutRect(0, 0, 180, 160)
        val r = TranslationLayout.fit(text, box, max, density)
        assertEquals(TranslationLayout.MIN_SP, r.sp)
        assertTrue(max.contains(r.rect))
    }

    @Test
    fun fit_withPadding_countsIt() {
        val text = "a".repeat(10)
        val box = LayoutRect(100, 100, 200, 150)
        val max = LayoutRect(0, 0, 1000, 1000)
        val noPad = TranslationLayout.fit(text, box, max, density)
        val withPad = TranslationLayout.fit(text, box, max, density, padding = Padding(8, 4))
        assertTrue(withPad.rect.width >= noPad.rect.width || withPad.sp <= noPad.sp)
    }

    @Test
    fun fit_invariants_alwaysHold() {
        val cases = listOf(
            LayoutRect(100, 100, 200, 150) to LayoutRect(0, 0, 1000, 1000),
            LayoutRect(100, 100, 200, 150) to LayoutRect(0, 0, 240, 1000),
            LayoutRect(10, 100, 110, 150) to LayoutRect(0, 0, 1000, 1000),
            LayoutRect(40, 100, 140, 120) to LayoutRect(0, 0, 180, 160),
        )
        for ((box, max) in cases) {
            val r = TranslationLayout.fit("a".repeat(40), box, max, density)
            assertTrue("rect⊆max", max.contains(r.rect))
            assertTrue("top 固定", r.rect.top == box.top)
            assertTrue("centerX 对齐", kotlin.math.abs(r.rect.centerX - box.centerX) <= 1f)
            assertTrue("sp 范围", r.sp >= TranslationLayout.MIN_SP && r.sp <= TranslationLayout.MAX_SP)
        }
    }

    private fun assertSymmetric(r: FitResult, box: LayoutRect, max: LayoutRect) {
        assertTrue("centerX 应对称", kotlin.math.abs(r.rect.centerX - box.centerX) <= 1f)
        assertTrue("不越界 left", r.rect.left >= max.left)
        assertTrue("不越界 right", r.rect.right <= max.right)
    }
}
