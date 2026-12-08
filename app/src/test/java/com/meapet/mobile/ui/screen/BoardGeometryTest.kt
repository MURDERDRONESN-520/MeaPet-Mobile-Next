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

package com.meapet.mobile.ui.screen

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 棋盘几何纯函数单测。
 *
 * 装机第 3 轮「围棋/五子棋落点在点击位置的右下」的根因是命中式在 roundToInt 之外又加了一次
 * +0.5f，正点在线上的那一下反而算出下一条线。这里把「点在线上必归这条线」钉成断言，
 * 免得日后有人再把四舍五入写两遍。
 */
class BoardGeometryTest {

    @Test
    fun `留白与格距等宽_首尾交叉线加两侧留白正好铺满`() {
        val (margin, cell) = gridMetrics(300f, 15)
        assertEquals(300f / 16f, margin, 1e-4f)
        assertEquals(margin, cell, 1e-4f)
        assertEquals(300f - margin, linePos(14, margin, cell), 1e-3f)
    }

    @Test
    fun `点在线上或线旁都归这条线_不往右下挪`() {
        val (margin, cell) = gridMetrics(300f, 9)
        for (i in 0 until 9) {
            val on = linePos(i, margin, cell)
            assertEquals(i, nearestLineIndex(on, margin, cell, 9))
            assertEquals(i, nearestLineIndex(on - cell * 0.3f, margin, cell, 9))
            assertEquals(i, nearestLineIndex(on + cell * 0.3f, margin, cell, 9))
        }
    }

    @Test
    fun `半格处归后一条`() {
        val (margin, cell) = gridMetrics(300f, 9)
        assertEquals(4, nearestLineIndex(linePos(3, margin, cell) + cell / 2f, margin, cell, 9))
    }

    @Test
    fun `越界点击夹到边线`() {
        val (margin, cell) = gridMetrics(200f, 15)
        assertEquals(0, nearestLineIndex(0f, margin, cell, 15))
        assertEquals(14, nearestLineIndex(200f, margin, cell, 15))
    }

    @Test
    fun `方格命中取所在格_右边界归下一格`() {
        assertEquals(0, cellIndex(39.9f, 40f, 8))
        assertEquals(1, cellIndex(40f, 40f, 8))
        assertEquals(0, cellIndex(-5f, 40f, 8))
        assertEquals(7, cellIndex(800f, 40f, 8))
    }

    @Test
    fun `格中心在格宽一半处`() {
        assertEquals(140f, cellCenter(3, 40f), 1e-4f)
    }

    @Test
    fun `圆形命中在容差内挑最近的一枚_超出容差不命中`() {
        val xs = floatArrayOf(50f, 200f)
        val ys = floatArrayOf(50f, 200f)
        assertEquals(0, nearestHitIndex(xs, ys, 70f, 50f, radiusPx = 40f))
        assertEquals(1, nearestHitIndex(xs, ys, 210f, 205f, radiusPx = 40f))
        assertEquals(-1, nearestHitIndex(xs, ys, 125f, 125f, radiusPx = 40f))
    }
}
