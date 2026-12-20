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

/**
 * getevent 输出的一行解析（纯逻辑，JVM 可测，零 Android 依赖）。
 *
 * ## 为什么读 getevent 而不是无障碍
 * `getevent -l` 走内核 `evdev` 设备节点，shell 身份（Shizuku）能直接读——
 * 拿到的是**屏幕任意位置**的原始触摸坐标，不要求手指落在悬浮窗内。无障碍的
 * `TYPE_VIEW_TOUCHED` 只给节点、不发坐标，另外还要开触摸探索模式、会把整台设备的
 * 触摸交互改掉，代价太大。
 *
 * ## 行格式
 * 典型输出（不同 ROM 略有差异，两种都认）：
 * ```
 * /dev/input/event5: EV_ABS       ABS_MT_TRACKING_ID   00001234
 * /dev/input/event5: EV_ABS       ABS_MT_POSITION_X    000008a3
 * /dev/input/event5: EV_ABS       ABS_MT_POSITION_Y    00000c12
 * /dev/input/event5: EV_SYN       SYN_REPORT           00000000
 * ```
 * 也认 `getevent -t`（带时间戳前缀）的行。我们只用到三种事件：
 *
 * - `ABS_MT_TRACKING_ID`：新值（非 -1）表示一根手指按下；`ffffffff`（即 -1）表示全部抬起；
 * - `ABS_MT_POSITION_X` / `ABS_MT_POSITION_Y`：当前触摸点的原始坐标；
 * - `SYN_REPORT`：一批 evdev 事件的边界——到这一行才把攒着的坐标作为一帧发出去。
 *
 * ## 坐标范围
 * 拿到的是**设备原始坐标**（0..`maxX`），不是屏幕像素，得除设备节点上报的最大值。
 * 最大值可由 `getevent -i` 读到（`ABS_MT_POSITION_X : value ... min 0 max 2159`）。
 * 本对象只做「行 → 事件」的解析；原始值换算成屏幕像素由 [TouchMapping] 负责。
 */
object GeteventParser {

    /** 一条解析出来的 getevent 事件。 */
    sealed interface Event {
        /**
         * 一根手指按下/抬起变化：`present=true` 表示有手指在屏幕上。
         * [device] 是这条事件来自的设备节点（如 `/dev/input/event5`），没有设备前缀时为 [UNKNOWN_DEVICE]。
         */
        data class TouchDown(val present: Boolean, val device: String = UNKNOWN_DEVICE) : Event

        /**
         * 一批事件里攒下的坐标（到 SYN_REPORT 才发）。x/y 为原始坐标，未换算。
         * [device] 同 [TouchDown.device]：这一帧的 X/Y 只来自**同一台**设备。
         */
        data class Move(val x: Int, val y: Int, val device: String = UNKNOWN_DEVICE) : Event
    }

    /** 行里抠不出设备前缀时的占位（行格式不带 `/dev/input/eventN:`，如部分 ROM）。 */
    const val UNKNOWN_DEVICE = ""

    /**
     * 从一行里抠设备路径。`getevent -l` 的行是 `/dev/input/eventN: ...`；带时间戳前缀
     * （`getevent -t`）时前面会多一段 `[ 123.456] `，所以设备路径不锚在行首。
     */
    private val DEVICE_PATH = Regex("""(?:^|\s)(/dev/input/\S+?):""")
    private val TAG = Regex("""(ABS_MT_TRACKING_ID|ABS_MT_POSITION_X|ABS_MT_POSITION_Y|SYN_REPORT)\s+([0-9a-fA-F]+)""")
    private const val TRACKING_ID_UP = -1

    /** 一行里出现的设备路径；没有则 [UNKNOWN_DEVICE]。 */
    fun deviceOf(line: String): String = DEVICE_PATH.find(line)?.groupValues?.get(1) ?: UNKNOWN_DEVICE

    /**
     * 一行 → [Parsed]；解析不出来返回 null（读循环里直接跳过）。
     * 只消费三种事件，其余（EV_KEY、SYN_DROPPED 等）一律 null。
     */
    fun parseLine(line: String): Parsed? {
        val m = TAG.find(line) ?: return null
        val code = m.groupValues[1]
        val value = m.groupValues[2].toLongOrNull(16) ?: return null
        return when (code) {
            "ABS_MT_TRACKING_ID" -> Parsed.TrackingId(value.toInt() != TRACKING_ID_UP)
            "ABS_MT_POSITION_X" -> Parsed.PositionX(value.toInt())
            "ABS_MT_POSITION_Y" -> Parsed.PositionY(value.toInt())
            "SYN_REPORT" -> Parsed.Syn
            else -> null
        }
    }

    /** [parseLine] 的中间态。 */
    sealed interface Parsed {
        data class TrackingId(val present: Boolean) : Parsed
        data class PositionX(val x: Int) : Parsed
        data class PositionY(val y: Int) : Parsed
        object Syn : Parsed
    }

    /** 一台设备攒着的坐标（X/Y 必须来自同一台设备）。 */
    private class Pending {
        var x: Int? = null
        var y: Int? = null
    }

    /**
     * 逐行喂给一个累加器：把「一行一行 parse」和「到 SYN_REPORT 才吐一帧」的时序
     * 收在一处。Service 侧的读循环只需要调 [feed]。
     *
     * ## 为什么要按设备分开攒
     * `getevent -l` 输出是**所有输入设备的混流**：同一台手机常有触屏、手写笔、虚拟/外接面板
     * 等多台带 `ABS_MT_POSITION_X/Y` 的设备。旧实现对 X/Y 不记设备，A 设备的 X 和 B 设备的 Y
     * 会被拼进同一帧（A 的 X、B 的 SYN_REPORT 也能成帧），手指坐标变成乱值 → 视线恒偏同一方向。
     * 现在每台设备的坐标各攒一份，SYN_REPORT 只结算**该设备自己**的那份。只有一个设备发数据时
     * 行为与旧实现完全一致。
     */
    class Accumulator {
        private val pendingByDevice = HashMap<String, Pending>()

        /** 喂一行，返回需要消费的事件；通常为 null，到 SYN_REPORT 时返回一帧 Move。 */
        fun feed(line: String): Event? {
            val p = parseLine(line) ?: return null
            val dev = deviceOf(line)
            return when (p) {
                is Parsed.TrackingId -> Event.TouchDown(p.present, dev)
                is Parsed.PositionX -> {
                    pendingByDevice.getOrPut(dev) { Pending() }.x = p.x
                    null
                }
                is Parsed.PositionY -> {
                    pendingByDevice.getOrPut(dev) { Pending() }.y = p.y
                    null
                }
                Parsed.Syn -> {
                    val d = pendingByDevice.remove(dev) ?: return null
                    val x = d.x
                    val y = d.y
                    if (x != null && y != null) Event.Move(x, y, dev) else null
                }
            }
        }
    }

    /**
     * 从 `getevent -i` 输出里抠 `ABS_MT_POSITION_X : ... max 2159` 的最大值；解析不到 null。
     *
     * 一部机器可能注册多个带 `ABS_MT_POSITION_X` 的设备（触屏 + 虚拟面板 / 手写笔 / 外部，
     * 它们的 max 各不相同）。**取所有匹配中的最大值**——旧实现只取第一个（regex.find），
     * 命中到 max 很小的设备（如 0..255）会让 `rawToPixel` 把手指坐标全部 clamp 到边缘，症状
     * 「无论点哪都偏同一边」。
     *
     * 格式容忍：`max 2159` / `max: 2159` / `max=2159` / `max 2159,` 都认。
     */
    fun parseMaxFromInfo(info: String): Int? {
        val re = Regex("""ABS_MT_POSITION_X[^\n]*?\bmax\s*[:=]?\s*(\d+)""")
        val all = re.findAll(info).mapNotNull { it.groupValues[1].toIntOrNull() }.toList()
        return all.maxOrNull()
    }

    /** 从 `getevent -i` 输出里抠 `ABS_MT_POSITION_Y : ... max ...` 的最大值（同 X 的口径）。 */
    fun parseMaxYFromInfo(info: String): Int? {
        val re = Regex("""ABS_MT_POSITION_Y[^\n]*?\bmax\s*[:=]?\s*(\d+)""")
        val all = re.findAll(info).mapNotNull { it.groupValues[1].toIntOrNull() }.toList()
        return all.maxOrNull()
    }

    /** 按设备分组的 `getevent -i` max 表（设备路径 → max）。 */
    data class DeviceMaxes(val x: Map<String, Int>, val y: Map<String, Int>)

    /**
     * 解析 `getevent -i` 的输出，按设备节点分块取 `ABS_MT_POSITION_X/Y` 的 max。
     *
     * 输出形如（每台设备先一行 `add device N: /dev/input/eventN`，随后一行 `name: ...` 和若干 `ABS_MT...` 行）：
     * ```
     * add device 6: /dev/input/event5
     *   name:     "Goodix Capacitive TouchScreen"
     *   ABS_MT_POSITION_X : value 0, min 0, max 1439, fuzz 0 ...
     *   ABS_MT_POSITION_Y : value 0, min 0, max 3199, ...
     * add device 7: /dev/input/event1
     *   name:     "gpio-keys"
     * ```
     * 也兼容不带 `add device` 前缀、直接以 `/dev/input/eventN` 开头的旧格式。
     * 返回的表里只含**真的带了 ABS_MT_POSITION_X/Y** 的设备；解析不到时表为空。
     */
    fun parseDeviceMaxes(info: String): DeviceMaxes {
        val x = HashMap<String, Int>()
        val y = HashMap<String, Int>()
        var current: String? = null
        val devLine = Regex("""(?:add device\s+\d+:\s*)?(/dev/input/\S+)""")
        val xLine = Regex("""ABS_MT_POSITION_X[^\n]*?\bmax\s*[:=]?\s*(\d+)""")
        val yLine = Regex("""ABS_MT_POSITION_Y[^\n]*?\bmax\s*[:=]?\s*(\d+)""")
        for (raw in info.lineSequence()) {
            val line = raw.trim()
            val d = devLine.find(line)
            // 「add device N: /dev/input/eventN」或一张以设备路径开头的行 → 换设备
            if (d != null && (line.startsWith("add device") || line.startsWith("/dev/input"))) {
                current = d.groupValues[1]
                continue
            }
            val dev = current ?: continue
            xLine.find(line)?.groupValues?.get(1)?.toIntOrNull()?.let { v ->
                x[dev] = maxOf(x[dev] ?: 0, v)
            }
            yLine.find(line)?.groupValues?.get(1)?.toIntOrNull()?.let { v ->
                y[dev] = maxOf(y[dev] ?: 0, v)
            }
        }
        return DeviceMaxes(x, y)
    }
}

/**
 * 触摸坐标换算：设备原始值 → 屏幕像素（getevent 的 ABS_MT 原始坐标要按设备最大值为准；
 * MotionEvent 的像素坐标直接就是像素，不走这里）。
 */
object TouchMapping {

    /**
     * 取不到设备最大值时的兜底。
     *
     * 旧实现固定用 1080：1440×3200 这类屏上 raw 坐标会被 `coerceIn(0,1080)` 全部夹到
     * 1080 → 手指在右/下方始终饱和，表现为「不管点哪都偏同一边」。
     * 现在的口径：**首选设备实测 max；拿不到就按屏幕像素当 max（多数触屏 max = 屏宽−1）**，
     * 参数 `screenPx` 由调用方传入。
     */
    const val FALLBACK_MAX = 1080

    /** 原始坐标 → 屏幕像素。max 为 0/非法时按 screenPx（屏幕像素）兜底。 */
    fun rawToPixel(raw: Int, max: Int, screenPx: Int): Float {
        if (screenPx <= 0) return 0f
        val m = when {
            max > 0 -> max
            screenPx > 0 -> screenPx
            else -> FALLBACK_MAX
        }
        val v = raw.toFloat().coerceIn(0f, m.toFloat())
        return v / m * screenPx
    }

    /**
     * 已知「来自 [device] 这台设备」的原始坐标 → 屏幕像素（按 0..max 的比例缩放）。
     *
     * 口径：`m = maxOf(设备 max, 这台设备实测最大 raw)`。
     * - 设备 max 已知且 ≥ 实测最大 raw（正常情况）→ 用设备 max：`raw / max * screenPx`；
     * - 设备 max 未知（0）→ 用实测最大 raw：第一次见过时 `raw / raw = 1`（满屏），
     *   之后 raw 越来越小时比例线性下降，不会把坐标压到 0；
     * - 设备 max 比实测 raw 还小（max 误取成别台设备的，如手写笔 0..255）→ 以实测最大 raw 为准，
     *   否则 `coerceIn(0, max)` 会把触屏坐标全夹成 max → 饱和到屏幕最右/最下（「只偏一边」）。
     * - 两者都 0 → 以 screenPx 兜底。
     */
    fun rawToPixelForDevice(raw: Int, max: Int, observedMax: Int, screenPx: Int): Float {
        if (screenPx <= 0) return 0f
        val m = maxOf(max, observedMax).takeIf { it > 0 } ?: screenPx
        val v = raw.toFloat().coerceIn(0f, m.toFloat())
        return v / m * screenPx
    }
}
