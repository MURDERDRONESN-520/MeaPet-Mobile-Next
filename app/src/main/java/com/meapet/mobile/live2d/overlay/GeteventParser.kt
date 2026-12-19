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
        /** 一根手指按下/抬起变化：`present=true` 表示有手指在屏幕上。 */
        data class TouchDown(val present: Boolean) : Event

        /** 一批事件里攒下的坐标（到 SYN_REPORT 才发）。x/y 为原始坐标，未换算。 */
        data class Move(val x: Int, val y: Int) : Event
    }

    private val DEVICE_PREFIX = Regex("""^(/dev/input/\S+):\s+(.*)$""")
    private val TAG = Regex("""(ABS_MT_TRACKING_ID|ABS_MT_POSITION_X|ABS_MT_POSITION_Y|SYN_REPORT)\s+([0-9a-fA-F]+)""")
    private const val TRACKING_ID_UP = -1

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

    /**
     * 逐行喂给一个累加器：把「一行一行 parse」和「到 SYN_REPORT 才吐一帧」的时序
     * 收在一处。Service 侧的读循环只需要调 [feed]。
     */
    class Accumulator {
        private var pendingX: Int? = null
        private var pendingY: Int? = null

        /** 喂一行，返回需要消费的事件；通常为 null，到 SYN_REPORT 时返回一帧 Move。 */
        fun feed(line: String): Event? {
            when (val p = parseLine(line)) {
                null -> return null
                is Parsed.TrackingId -> return Event.TouchDown(p.present)
                is Parsed.PositionX -> { pendingX = p.x; return null }
                is Parsed.PositionY -> { pendingY = p.y; return null }
                Parsed.Syn -> {
                    val x = pendingX
                    val y = pendingY
                    pendingX = null
                    pendingY = null
                    return if (x != null && y != null) Event.Move(x, y) else null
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
}
