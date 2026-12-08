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

/**
 * FPS 取数的纯函数（零 Android 依赖，可 JVM 单测）——对齐探针实测口径。
 *
 * 取数：`dumpsys gfxinfo <pkg>` 的 `Total frames rendered`（累计帧数），两次采样取差算 FPS。
 * 实测（`evidence/fps-overlay-dlc/2026-11-28-fps-probe-path.md`）：静止 App 帧数不增长、
 * 滑动/渲染时增长，`50th percentile` 是帧耗时（毫秒）可一并显示；
 * `SurfaceFlinger --latency` 在本 ROM 只返回刷新周期、无逐帧时间戳，作废。
 */
object FpsReader {

    /** 累计帧数（Total frames rendered），取不到返回 null。 */
    fun parseGfxinfoFrames(output: String?): Int? {
        if (output.isNullOrBlank()) return null
        val m = Regex("""Total frames rendered:\s*(\d+)""").find(output) ?: return null
        return m.groupValues[1].toIntOrNull()
    }

    /** 50 分位帧耗时（毫秒），取不到返回 null——用于可选显示"帧耗时"。 */
    fun parseGfxinfoPercentileMs(output: String?): Float? {
        if (output.isNullOrBlank()) return null
        val m = Regex("""50th percentile:\s*([\d.]+)ms""").find(output) ?: return null
        return m.groupValues[1].toFloatOrNull()
    }

    /**
     * 两次采样取差算 FPS：`Δframes * 1000 / Δt(ms)`。
     * 无效输入（Δt<=0 / 帧数为 null / 负帧差）返回 null——调用方显示降级文字，不显示假数。
     */
    fun computeFps(frames1: Int?, t1Ms: Long, frames2: Int?, t2Ms: Long): Float? {
        if (frames1 == null || frames2 == null) return null
        val dt = t2Ms - t1Ms
        if (dt <= 0) return null
        val df = frames2 - frames1
        if (df < 0) return null   // 计数回绕/换进程：不猜，降级
        return df * 1000f / dt
    }
}
