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

package com.meapet.mobile.screen.fps

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** FpsReader 纯函数的钉：解析错一格或计算口径错，悬浮窗就显示假帧率。 */
class FpsReaderTest {

    private val sample = """
        ** Graphics info for pid 7955 [com.example.piliplus] **
        Stats since: 6558403607159ns
        Total frames rendered: 65
        Janky frames: 8 (12.31%)
        50th percentile: 11ms
        90th percentile: 27ms
    """.trimIndent()

    @Test
    fun parseFrames_readsTotalFramesRendered() {
        assertEquals(65, FpsReader.parseGfxinfoFrames(sample))
    }

    @Test
    fun parseFrames_nullOnMissingOrBlank() {
        assertNull(FpsReader.parseGfxinfoFrames(null))
        assertNull(FpsReader.parseGfxinfoFrames("   "))
        assertNull(FpsReader.parseGfxinfoFrames("no frames here"))
    }

    @Test
    fun parsePercentile_reads50th() {
        assertEquals(11f, FpsReader.parseGfxinfoPercentileMs(sample))
    }

    @Test
    fun parsePercentile_nullOnMissing() {
        assertNull(FpsReader.parseGfxinfoPercentileMs("Total frames rendered: 65"))
    }

    @Test
    fun computeFps_matchesProbeReading() {
        // 探针实测：Δframes=61, Δt=1025ms → 59.51 FPS
        val fps = FpsReader.computeFps(262, 0L, 323, 1025L)
        assertEquals(59.51f, fps!!, 0.01f)
    }

    @Test
    fun computeFps_staticSceneNearZero() {
        // 静止：Δframes=1, Δt=1046ms → ~0.96 FPS
        val fps = FpsReader.computeFps(82, 0L, 83, 1046L)
        assertEquals(0.96f, fps!!, 0.01f)
    }

    @Test
    fun computeFps_degradesOnInvalidInput() {
        assertNull(FpsReader.computeFps(null, 0L, 100, 1000L))
        assertNull(FpsReader.computeFps(100, 0L, null, 1000L))
        assertNull(FpsReader.computeFps(100, 1000L, 200, 1000L))   // Δt=0
        assertNull(FpsReader.computeFps(100, 2000L, 50, 1000L))    // Δt<0
        assertNull(FpsReader.computeFps(200, 0L, 100, 1000L))      // 帧数回退
    }

    @Test
    fun computeFps_zeroDeltaFramesIsZeroNotNull() {
        // 完全静止（帧数没变）是合法读数 0 FPS，不是无效输入
        assertEquals(0f, FpsReader.computeFps(100, 0L, 100, 1000L)!!, 0f)
    }
}
