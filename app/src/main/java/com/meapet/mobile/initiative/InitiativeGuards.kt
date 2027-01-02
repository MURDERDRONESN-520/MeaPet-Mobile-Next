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

/**
 * 日上限守卫（基准先例：开场白一天一条）。
 * [cap] 是供应者不是常量——I5 裁「日上限要可由用户设置」，实例侧现读现判，改设置即生效。
 *
 * 两种记账形并存（M2 收口审查发现的口径修正，决策日志登记）：
 * - [attempt] / [blockReason]：M1 的闸链即记账形——放行即记一格；
 * - [reached] + [commit]：只判不记、记账落在调用方**成功出声**处。I5 用户口径是
 *   「每天主动说话的次数上限」，素材空 / 生成失败的拍没有出声，不该占额度——talkNow 走这条。
 */
class DailyCapGuard(
    private val cap: () -> Int,
    private val clock: Clock = Clock.systemDefaultZone(),
) : InitiativeGuard {
    private var day: LocalDate? = null
    private var count: Int = 0

    /** 今天的额度是否已用完（只判不记；换日视为空，与 [attempt] 的换日语义一致）。 */
    fun reached(): Boolean {
        val today = LocalDate.now(clock)
        if (today != day) return cap() <= 0
        return count >= cap()
    }

    /** 记一格（成功出声的拍才 commit）；换日自动重置。 */
    fun commit() {
        val today = LocalDate.now(clock)
        if (today != day) {
            day = today
            count = 0
        }
        count++
    }

    /** 本拍放行（记一格）；上限已满返回 false。守卫链调用方据此决定是否 skipped:quota。 */
    fun attempt(): Boolean {
        return if (reached()) {
            false
        } else {
            commit()
            true
        }
    }

    override fun blockReason(): String? = if (attempt()) null else "quota"
}

/**
 * 日上限的「只判不记」闸（A4 形状保留在闸链里，观测行仍由内核记 skipped:quota；
 * 记账由实例在成功出声处 [DailyCapGuard.commit]）。理由见 [DailyCapGuard] 类注释。
 */
class PeekDailyCapGuard(private val target: DailyCapGuard) : InitiativeGuard {
    override fun blockReason(): String? = if (target.reached()) "quota" else null
}

/**
 * 最小间隔守卫。[nowMs] 注入可单测。
 * M2 接 talkNow 时 [lastBeatMs] 接 [InitiativeBeatClock] 的共享读数——开场白出声与
 * talkNow 出声共用「上次主动出声」这一格（I1「与开场白同刻撞车由 I5 守卫吸收」的落点）。
 *
 * 记账形与 [DailyCapGuard] 同拆：talkNow 走 [reached]+[commit]——间隔以**成功出声**为准
 * （BeatClock 只在出声处 mark），dispatch 通过但素材空 / 生成失败的拍不记 own 格、
 * 不该缩短下一拍的间隔。
 */
class MinGapGuard(
    private val minGapMs: Long,
    private val lastBeatMs: () -> Long? = { null },
    private val nowMs: () -> Long = { System.currentTimeMillis() },
) : InitiativeGuard {
    private var ownLastBeatMs: Long? = null

    private fun last(): Long? = lastBeatMs() ?: ownLastBeatMs

    /** 间隔未满返回 true（只判不记）。 */
    fun reached(): Boolean = last()?.let { nowMs() - it < minGapMs } ?: false

    /** 记一格（成功出声的拍才 commit）。 */
    fun commit() { ownLastBeatMs = nowMs() }

    fun attempt(): Boolean {
        return if (reached()) {
            false
        } else {
            commit()
            true
        }
    }

    // 原因与日上限分开：两条守卫都报 "quota" 时观测分不开——真机 04:02:40 / 04:05:52 两拍
    // 记 skipped:quota，而 prefs 里 daily_cap 键缺席（默认 3）、当天只成功 1 次，
    // 真凶是 MinGap 10min。分类不清 = 读错守卫。
    override fun blockReason(): String? = if (attempt()) null else "min_gap"
}

/** [MinGapGuard] 的「只判不记」闸（与 [PeekDailyCapGuard] 同形；记账归实例出声处）。 */
class PeekMinGapGuard(private val target: MinGapGuard) : InitiativeGuard {
    override fun blockReason(): String? = if (target.reached()) "min_gap" else null
}
