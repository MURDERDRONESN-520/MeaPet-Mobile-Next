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

package com.meapet.mobile.initiative

import java.time.LocalDate
import java.time.Clock

/**
 * A4 第 4 位守卫的默认实现。数值格 = I5（真裁格，M2 接线时裁）——
 * 这里只提供机制形，M1 不预设取值（构造参数由接线方给）。
 */

/** 日上限守卫（基准先例：开场白一天一条）。attempt() 只在放行时记账。 */
class DailyCapGuard(
    private val cap: Int,
    private val clock: Clock = Clock.systemDefaultZone(),
) : InitiativeGuard {
    private var day: LocalDate? = null
    private var count: Int = 0

    /** 本拍放行（记一格）；上限已满返回 false。守卫链调用方据此决定是否 skipped:quota。 */
    fun attempt(): Boolean {
        val today = LocalDate.now(clock)
        if (today != day) {
            day = today
            count = 0
        }
        return if (count >= cap) {
            false
        } else {
            count++
            true
        }
    }

    override fun blockReason(): String? = if (attempt()) null else "quota"
}

/** 最小间隔守卫。[nowMs] 注入可单测；放行即更新时间戳。 */
class MinGapGuard(
    private val minGapMs: Long,
    private val nowMs: () -> Long = { System.currentTimeMillis() },
) : InitiativeGuard {
    private var lastBeatMs: Long? = null

    fun attempt(): Boolean {
        val now = nowMs()
        val last = lastBeatMs
        if (last != null && now - last < minGapMs) return false
        lastBeatMs = now
        return true
    }

    override fun blockReason(): String? = if (attempt()) null else "quota"
}
