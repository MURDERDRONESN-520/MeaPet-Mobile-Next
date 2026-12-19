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

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [GeteventParser] 的行解析单测（overlay-touch-follow）。
 *
 * 样本取自 `getevent -l` 的典型输出（`/dev/input/eventN: TYPE  CODE  HEXVALUE`），
 * 带时间戳前缀（`getevent -t`）的行也认。
 */
class GeteventParserTest {

    @Test
    fun parsesPositionXAndYAndSynAsOneFrame() {
        val acc = GeteventParser.Accumulator()
        // 按下：TRACKING_ID（非 ffffffff）立刻返回 TouchDown(present=true)
        val down = acc.feed("/dev/input/event5: EV_ABS       ABS_MT_TRACKING_ID   00001234")
        assertTrue(down is GeteventParser.Event.TouchDown && down.present)
        // 坐标攒着，到 SYN_REPORT 才成帧
        assertNull(acc.feed("/dev/input/event5: EV_ABS       ABS_MT_POSITION_X    000008a3"))
        assertNull(acc.feed("/dev/input/event5: EV_ABS       ABS_MT_POSITION_Y    00000c12"))
        val ev = acc.feed("/dev/input/event5: EV_SYN       SYN_REPORT           00000000")
        assertTrue(ev is GeteventParser.Event.Move)
        ev as GeteventParser.Event.Move
        assertEquals(0x8a3, ev.x)
        assertEquals(0xc12, ev.y)
    }

    @Test
    fun trackingIdMinusOneMeansAllFingersUp() {
        val acc = GeteventParser.Accumulator()
        val down = acc.feed("/dev/input/event5: EV_ABS       ABS_MT_TRACKING_ID   00000001")
        assertTrue(down is GeteventParser.Event.TouchDown && down.present)
        val up = acc.feed("/dev/input/event5: EV_ABS       ABS_MT_TRACKING_ID   ffffffff")
        assertTrue(up is GeteventParser.Event.TouchDown && !up.present)
    }

    @Test
    fun timestampPrefixIsAccepted() {
        val p = GeteventParser.parseLine(
            "[  123.456789] /dev/input/event5: EV_ABS       ABS_MT_POSITION_X    00000100"
        )
        assertTrue(p is GeteventParser.Parsed.PositionX)
        assertEquals(0x100, (p as GeteventParser.Parsed.PositionX).x)
    }

    @Test
    fun unrelatedLinesAreIgnored() {
        assertNull(GeteventParser.parseLine("/dev/input/event5: EV_KEY       KEY_VOLUMEDOWN 00000001"))
        assertNull(GeteventParser.parseLine("some random text"))
        assertNull(GeteventParser.parseLine(""))
    }

    @Test
    fun infoMaxParsedFromGeteventInfo() {
        val info = """
            /dev/input/event5
              ABS_MT_POSITION_X : value 0, min 0, max 2159, fuzz 0, flat 0, resolution 0
              ABS_MT_POSITION_Y : value 0, min 0, max 4799
        """.trimIndent()
        assertEquals(2159, GeteventParser.parseMaxFromInfo(info))
    }

    @Test
    fun infoWithoutMaxReturnsNull() {
        assertNull(GeteventParser.parseMaxFromInfo("no abs info here"))
    }

    @Test
    fun rawToPixelScalesByMaxAndFallsBack() {
        assertEquals(540f, TouchMapping.rawToPixel(540, 1080, 1080), 1e-3f)
        // max=0 → 兜底 1080
        assertEquals(540f, TouchMapping.rawToPixel(540, 0, 1080), 1e-3f)
        // 超界夹到 1
        assertEquals(1080f, TouchMapping.rawToPixel(99999, 1080, 1080), 1e-3f)
        // screenPx<=0 → 0
        assertEquals(0f, TouchMapping.rawToPixel(100, 1080, 0), 1e-3f)
    }
}
