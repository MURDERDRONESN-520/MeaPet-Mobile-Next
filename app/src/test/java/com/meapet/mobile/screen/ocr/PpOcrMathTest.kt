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

package com.meapet.mobile.screen.ocr

import org.junit.Assert.assertEquals
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [PpOcrMath] 纯函数单测——脱离 Bitmap / OrtSession 直接校验 OCR 管线的数学口径。
 *
 * 覆盖：det 尺寸（round→32、不放大）、DB 连通域→框（黄金样例）、伪框过滤、
 * rec 宽（4 倍数 / 上下限）、CTC 字符表构造（空格附末）、CTC 贪心解码（塌缩/跳 blank）、
 * 两路合并去重。这些是端侧识别正确性的地基，错配会「静默低召回」，故逐条钉死。
 */
class PpOcrMathTest {

    // ── detSize ──────────────────────────────────

    @Test
    fun detSize_keepsExactWhenAlreadyMultiple() {
        // 640×480：长边正好 640，scale=1，宽高各已是 32 倍数
        assertEquals(640 to 480, PpOcrMath.detSize(640, 480))
    }

    @Test
    fun detSize_scalesPhoneScreenDownTo640LongSide() {
        // 1080×2400 竖屏：长边归一到 640（rh=640），短边等比 → 288（已是 32 倍数）
        assertEquals(288 to 640, PpOcrMath.detSize(1080, 2400))
    }

    @Test
    fun detSize_doesNotUpscaleSmallImage() {
        // 100×100：scale=min(1,6.4)=1（不放大），100 round 到最近 32 倍数 = 96
        assertEquals(96 to 96, PpOcrMath.detSize(100, 100))
    }

    // ── recWidth ─────────────────────────────────

    @Test
    fun recWidth_truncatesDownToMultipleOfFour() {
        // 高 7、宽 13 → round(48*13/7)=89 → 向下取 4 倍数 = 88
        assertEquals(88, PpOcrMath.recWidth(boxH = 7, boxW = 13))
    }

    @Test
    fun recWidth_clampsToMin() {
        // 极扁框：48*1/100 → 0 → 钳到下限 16
        assertEquals(16, PpOcrMath.recWidth(boxH = 100, boxW = 1))
    }

    @Test
    fun recWidth_clampsToMax() {
        // 极长框：48*1000/1 → 48000 → 钳到上限 640
        assertEquals(640, PpOcrMath.recWidth(boxH = 1, boxW = 1000))
    }

    @Test
    fun recWidth_degenerateBoxReturnsFallback() {
        assertEquals(4, PpOcrMath.recWidth(boxH = 0, boxW = 0))
    }

    // ── buildCharset ─────────────────────────────

    @Test
    fun buildCharset_placesBlankFirstAndSpaceLast() {
        val cs = PpOcrMath.buildCharset(listOf("a", "b", "c"))
        // 布局：0=blank("")，1..N=dict，N+1=" "（空格附末）
        assertEquals(5, cs.size)
        assertEquals("", cs[0])
        assertEquals("a", cs[1])
        assertEquals("c", cs[3])
        assertEquals(" ", cs[4])
    }

    // ── ctcDecode ────────────────────────────────

    /** 造 flat[t][c]：每个时间步在 chosen 列放 1.0、其余 0.0，argmax 即命中 chosen。 */
    private fun oneHot(vararg chosen: Int, c: Int): FloatArray {
        val flat = FloatArray(chosen.size * c)
        chosen.forEachIndexed { t, k -> if (k in 0 until c) flat[t * c + k] = 1.0f }
        return flat
    }

    @Test
    fun ctcDecode_skipsBlankAndCollapsesRepeats() {
        // charset = ["", "a", "b", " "]（index0=blank）
        val cs = PpOcrMath.buildCharset(listOf("a", "b"))
        // 时间步：blank, a, a(塌缩), blank, b → "ab"
        val flat = oneHot(0, 1, 1, 0, 2, c = 4)
        assertEquals("ab", PpOcrMath.ctcDecode(flat, t = 5, c = 4, charset = cs))
    }

    @Test
    fun ctcDecode_emitsSpaceAndSeparatesRepeats() {
        val cs = PpOcrMath.buildCharset(listOf("a", "b"))
        // a, space(3), a → "a a"（空格是可见字符，blank 才塌缩）
        val flat = oneHot(1, 3, 1, c = 4)
        assertEquals("a a", PpOcrMath.ctcDecode(flat, t = 3, c = 4, charset = cs))
    }

    // ── dbBoxes（黄金样例）─────────────────────────

    /** 8×8 概率图、原图 80×80（fx=fy=10）：rows/cols 2..4 的 3×3 实心块=0.9，其余=0。 */
    private fun blockProbMap(): FloatArray {
        val prob = FloatArray(64)
        for (y in 2..4) for (x in 2..4) prob[y * 8 + x] = 0.9f
        return prob
    }

    @Test
    fun dbBoxes_findsSingleBlobAndMapsToSourcePixels() {
        val out = PpOcrMath.dbBoxes(blockProbMap(), rw = 8, rh = 8, srcW = 80, srcH = 80, minArea = 2)
        assertEquals(1, out.boxes.size)
        // 外接块 x/y∈[2,4]，unclip margin m=max(2,round(1.125))=2 → det 框 [0,0,6,6] → ×10
        assertArrayEquals(intArrayOf(0, 0, 60, 60), out.boxes[0])
        assertEquals(9, out.probOn)
        assertEquals(0.9f, out.probMax, 1e-4f)
        assertEquals(9 * 0.9f / 64f, out.probMean, 1e-4f)
    }

    @Test
    fun dbBoxes_emptyWhenBelowThreshold() {
        val prob = FloatArray(64) { 0.1f } // 全低于 0.3
        val out = PpOcrMath.dbBoxes(prob, rw = 8, rh = 8, srcW = 80, srcH = 80)
        assertTrue(out.boxes.isEmpty())
        assertEquals(0, out.probOn)
    }

    @Test
    fun dbBoxes_dropsBlobBelowMinAreaButCountsForeground() {
        val prob = FloatArray(64)
        prob[3 * 8 + 3] = 0.9f // 孤立单像素
        val out = PpOcrMath.dbBoxes(prob, rw = 8, rh = 8, srcW = 80, srcH = 80, minArea = 2)
        // 面积 1 < minArea 2 → 丢弃框，但 probOn 仍计前景（有字检测口径）
        assertTrue(out.boxes.isEmpty())
        assertEquals(1, out.probOn)
    }

    @Test
    fun dbBoxes_sortsBoxesByTopThenLeft() {
        val prob = FloatArray(64)
        // 上方块 rows 0..1 cols 5..6
        for (y in 0..1) for (x in 5..6) prob[y * 8 + x] = 0.9f
        // 下方块 rows 6..7 cols 1..2
        for (y in 6..7) for (x in 1..2) prob[y * 8 + x] = 0.9f
        val out = PpOcrMath.dbBoxes(prob, rw = 8, rh = 8, srcW = 80, srcH = 80, minArea = 2)
        assertEquals(2, out.boxes.size)
        // 先上后左：上块（oy0 小）排在前面
        assertTrue(out.boxes[0][1] <= out.boxes[1][1])
    }

    // ── filterBoxes ──────────────────────────────

    @Test
    fun filterBoxes_dropsStatusBarAndShortBoxes() {
        val boxes = listOf(
            intArrayOf(0, 0, 10, 10),      // 中心 5 ≤ skipTopPx → 状态栏带
            intArrayOf(0, 100, 10, 130)   // 中心 115、高 30 → 保留
        )
        val kept = PpOcrMath.filterBoxes(boxes, skipTopPx = 20, minBoxH = 15)
        assertEquals(1, kept.size)
        assertArrayEquals(intArrayOf(0, 100, 10, 130), kept[0])
    }

    @Test
    fun filterBoxes_passthroughWhenBothFiltersOff() {
        val boxes = listOf(intArrayOf(0, 0, 10, 10), intArrayOf(0, 100, 10, 130))
        assertEquals(boxes, PpOcrMath.filterBoxes(boxes, skipTopPx = 0, minBoxH = 0))
    }
}
