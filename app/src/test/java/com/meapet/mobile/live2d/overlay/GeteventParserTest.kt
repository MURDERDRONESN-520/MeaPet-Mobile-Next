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

    /**
     * 回归（2026-12-19）：「点哪都偏同一边」根因之一——max 读不到时旧兜底固定 1080，
     * 1440 屏的 raw 坐标（0..1439）会被 clamp 到 1080 → 右/下饱和。
     * 新口径：max 未知时按屏幕像素当 max。
     */
    @Test
    fun rawToPixelFallsBackToScreenPxNot1080() {
        // 1440 屏：raw 1000 应落在约 1000（而不是被 1080 夹成 ~1000*1440/1080）
        val px = TouchMapping.rawToPixel(raw = 1000, max = 0, screenPx = 1440)
        assertEquals(1000f, px, 1e-3f)
        // screenPx=1440 → 兜底 max=1440，raw=1440 → 1440
        assertEquals(1440f, TouchMapping.rawToPixel(1440, 0, 1440), 1e-3f)
    }

    /** 多设备：getevent -i 里可能有多个 ABS_MT_POSITION_X（触屏 + 虚拟面板），取最大那个。 */
    @Test
    fun parseMaxTakesLargestAcrossDevices() {
        val info = """
            /dev/input/event1
              ABS_MT_POSITION_X : value 0, min 0, max 255, fuzz 0
            /dev/input/event5
              ABS_MT_POSITION_X : value 0, min 0, max 2159, fuzz 0
        """.trimIndent()
        assertEquals(2159, GeteventParser.parseMaxFromInfo(info))
    }

    /** 格式容忍：max 与值之间可以有冒号/等号/不同空白。 */
    @Test
    fun parseMaxToleratesColonAndEquals() {
        assertEquals(1440, GeteventParser.parseMaxFromInfo("ABS_MT_POSITION_X : value 0, max: 1440"))
        assertEquals(1440, GeteventParser.parseMaxFromInfo("ABS_MT_POSITION_X max=1440"))
    }

    @Test
    fun parseMaxYFromInfoReadsYMax() {
        val info = "ABS_MT_POSITION_Y : value 0, min 0, max 4799, fuzz 0"
        assertEquals(4799, GeteventParser.parseMaxYFromInfo(info))
        assertNull(GeteventParser.parseMaxYFromInfo("no abs"))
    }

    /**
     * 回归（2026-12-19，「只往右偏」）：X/Y 必须来自同一台设备。
     * 旧实现不记设备：A 设备的 X + B 设备的 Y + A 的 SYN_REPORT 会拼出一帧乱坐标。
     * 现在 A 只有 X 时 SYN 不成帧；B 的 Y 与 B 的 SYN 才成帧。
     */
    @Test
    fun interleavedDevicesDoNotMixCoordinates() {
        val acc = GeteventParser.Accumulator()
        // 设备 A（如手写笔）只来了 X
        assertNull(acc.feed("/dev/input/event1: EV_ABS ABS_MT_POSITION_X 00000010"))
        // 设备 B（触屏）来了 Y
        assertNull(acc.feed("/dev/input/event5: EV_ABS ABS_MT_POSITION_Y 00000c00"))
        // A 的 SYN：A 只有 X 没有 Y → 不成帧
        assertNull(acc.feed("/dev/input/event1: EV_SYN SYN_REPORT 00000000"))
        // B 补了 X，然后 B 的 SYN → 成帧且是 B 自己的坐标
        assertNull(acc.feed("/dev/input/event5: EV_ABS ABS_MT_POSITION_X 00000800"))
        val ev = acc.feed("/dev/input/event5: EV_SYN SYN_REPORT 00000000")
        assertTrue(ev is GeteventParser.Event.Move)
        ev as GeteventParser.Event.Move
        assertEquals(0x800, ev.x)
        assertEquals(0xc00, ev.y)
        assertEquals("/dev/input/event5", ev.device)
    }

    /** 同一台设备连续两帧：帧后清空，不会把上一帧的 X 带到下一帧。 */
    @Test
    fun singleDeviceFrameResetsAfterSyn() {
        val acc = GeteventParser.Accumulator()
        assertNull(acc.feed("/dev/input/event5: EV_ABS ABS_MT_POSITION_X 00000100"))
        assertNull(acc.feed("/dev/input/event5: EV_ABS ABS_MT_POSITION_Y 00000200"))
        val first = acc.feed("/dev/input/event5: EV_SYN SYN_REPORT 00000000") as GeteventParser.Event.Move
        assertEquals(0x100, first.x)
        assertNull(acc.feed("/dev/input/event5: EV_SYN SYN_REPORT 00000000"))
        // 只来 Y 不来 X → 不成帧（不会沿用旧 X）
        assertNull(acc.feed("/dev/input/event5: EV_ABS ABS_MT_POSITION_Y 00000300"))
        assertNull(acc.feed("/dev/input/event5: EV_SYN SYN_REPORT 00000000"))
    }

    /** TouchDown 也带设备路径；行里没有设备前缀时是 UNKNOWN_DEVICE。 */
    @Test
    fun touchDownCarriesDevicePath() {
        val acc = GeteventParser.Accumulator()
        val down = acc.feed("/dev/input/event5: EV_ABS ABS_MT_TRACKING_ID 00000001") as GeteventParser.Event.TouchDown
        assertEquals("/dev/input/event5", down.device)
        assertTrue(down.present)
        val bare = GeteventParser.parseLine("EV_ABS ABS_MT_POSITION_X 00000100")
        assertTrue(bare is GeteventParser.Parsed.PositionX)
        val acc2 = GeteventParser.Accumulator()
        val up = acc2.feed("EV_ABS ABS_MT_TRACKING_ID ffffffff") as GeteventParser.Event.TouchDown
        assertEquals(GeteventParser.UNKNOWN_DEVICE, up.device)
    }

    /** 带时间戳前缀的行（getevent -t）里设备路径仍能抠出来。 */
    @Test
    fun timestampedLineStillYieldsDevicePath() {
        val line = "[  123.456789] /dev/input/event5: EV_ABS ABS_MT_POSITION_X 00000100"
        assertEquals("/dev/input/event5", GeteventParser.deviceOf(line))
        val acc = GeteventParser.Accumulator()
        assertNull(acc.feed(line))
        assertNull(acc.feed("[  123.456789] /dev/input/event5: EV_ABS ABS_MT_POSITION_Y 00000200"))
        val ev = acc.feed("[  123.456789] /dev/input/event5: EV_SYN SYN_REPORT 00000000") as GeteventParser.Event.Move
        assertEquals(0x100, ev.x)
        assertEquals(0x200, ev.y)
        assertEquals("/dev/input/event5", ev.device)
    }

    /**
     * 回归（「只往右偏」）：max 误取到别台设备（手写笔 0..255）时，按**本设备实测最大 raw**
     * 当比例尺，不会把触屏坐标（如 x=1000）夹成 255 然后饱和到屏幕右边。
     */
    @Test
    fun rawToPixelForDeviceUsesObservedMaxWhenDeviceMaxWrong() {
        // 设备 max 读错了（255），但本设备见过的最大 raw 是 1000 → 用 1000
        val px = TouchMapping.rawToPixelForDevice(raw = 500, max = 255, observedMax = 1000, screenPx = 1000)
        assertEquals(500f, px, 1e-3f)
        // 设备 max 正确时优先用它
        val px2 = TouchMapping.rawToPixelForDevice(raw = 500, max = 2000, observedMax = 1000, screenPx = 1000)
        assertEquals(250f, px2, 1e-3f)
        // 刚按下第一帧：observedMax == raw → 比例 raw/raw = 1（饱和满屏而不是 0）
        val px3 = TouchMapping.rawToPixelForDevice(raw = 1000, max = 0, observedMax = 1000, screenPx = 1000)
        assertEquals(1000f, px3, 1e-3f)
    }

    /** `getevent -i` 的输出按设备分块解析：每台设备各自的 max，只收带 ABS_MT_POSITION_X/Y 的。 */
    @Test
    fun parseDeviceMaxesGroupsByDevice() {
        val info = """
            add device 6: /dev/input/event5
              name:     "Goodix Capacitive TouchScreen"
              ABS_MT_POSITION_X : value 0, min 0, max 1439, fuzz 0, flat 0, resolution 0
              ABS_MT_POSITION_Y : value 0, min 0, max 3199, fuzz 0, flat 0, resolution 0
            add device 7: /dev/input/event1
              name:     "gpio-keys"
              KEY_POWER : value 0, min 0, max 1
            add device 8: /dev/input/event2
              name:     "Stylus"
              ABS_MT_POSITION_X : value 0, min 0, max 255, fuzz 0
              ABS_MT_POSITION_Y : value 0, min 0, max 255, fuzz 0
        """.trimIndent()
        val m = GeteventParser.parseDeviceMaxes(info)
        assertEquals(1439, m.x["/dev/input/event5"])
        assertEquals(3199, m.y["/dev/input/event5"])
        assertEquals(255, m.x["/dev/input/event2"])
        assertNull(m.x["/dev/input/event1"])
        assertEquals(2, m.x.size)
    }

    /** 旧格式（没有 `add device` 前缀，直接 `/dev/input/eventN` 起头）也认。 */
    @Test
    fun parseDeviceMaxesAcceptsPlainDeviceLines() {
        val info = """
            /dev/input/event5
              ABS_MT_POSITION_X : value 0, min 0, max 2159, fuzz 0, flat 0, resolution 0
              ABS_MT_POSITION_Y : value 0, min 0, max 4799
        """.trimIndent()
        val m = GeteventParser.parseDeviceMaxes(info)
        assertEquals(2159, m.x["/dev/input/event5"])
        assertEquals(4799, m.y["/dev/input/event5"])
    }

    @Test
    fun parseDeviceMaxesReturnsEmptyWhenNoAbs() {
        val m = GeteventParser.parseDeviceMaxes("no devices here")
        assertTrue(m.x.isEmpty() && m.y.isEmpty())
    }
}
