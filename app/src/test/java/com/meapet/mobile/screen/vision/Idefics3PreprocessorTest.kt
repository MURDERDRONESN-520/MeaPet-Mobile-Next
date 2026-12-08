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

package com.meapet.mobile.screen.vision

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 几何对齐 HF `Idefics3ImageProcessorPil` 的回归钉。
 * 基准读数来自本机真跑 transformers 5.21（`Idefics3ImageProcessorPil`）：
 * 720×1600 截图 → `pixel_values (1, 9, 3, 512, 512)`，即 4 行 2 列 + 整图。
 */
class Idefics3PreprocessorTest {

    @Test
    fun phoneScreenshot_matchesReferenceNineFrames() {
        val grid = Idefics3Preprocessor.computeGrid(720, 1600)

        assertEquals("宽向上取整到 512 的倍数", 1024, grid.width)
        assertEquals("高向上取整到 512 的倍数", 2048, grid.height)
        assertEquals(4, grid.rows)
        assertEquals(2, grid.cols)
        assertEquals("8 块 + 整图缩略", 9, grid.frames)
    }

    @Test
    fun landscapeImage_swapsRowsAndCols() {
        val grid = Idefics3Preprocessor.computeGrid(1600, 720)

        assertEquals(2048, grid.width)
        assertEquals(1024, grid.height)
        assertEquals(2, grid.rows)
        assertEquals(4, grid.cols)
        assertEquals(9, grid.frames)
    }

    @Test
    fun smallImage_isUpscaledToLongestEdge() {
        // HF 实测：300×400 → pixel_values (1,13,3,512,512)，即 1536×2048、4 行 3 列 + 整图
        val grid = Idefics3Preprocessor.computeGrid(300, 400)

        assertEquals(1536, grid.width)
        assertEquals(2048, grid.height)
        assertEquals(4, grid.rows)
        assertEquals(3, grid.cols)
        assertEquals(13, grid.frames)
    }

    @Test
    fun hugeImage_isDownscaledToLongestEdge() {
        // 2160×3840 → 1152×2048 → 取整成 1536×2048；HF 实测同样是 13 帧
        val grid = Idefics3Preprocessor.computeGrid(2160, 3840)

        assertEquals(2048, grid.height)
        assertEquals(1536, grid.width)
        assertEquals(4, grid.rows)
        assertEquals(3, grid.cols)
        assertEquals(13, grid.frames)
    }
}
