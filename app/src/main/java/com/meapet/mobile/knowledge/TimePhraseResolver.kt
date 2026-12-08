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

package com.meapet.mobile.knowledge

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.TemporalAdjusters

/**
 * 中文时间短语 → 日期区间的**确定性**解析器。
 *
 * 出处 §14.5（继承清单 #12）那条裁量：「『明早七点』→ ISO8601 是量化小模型的弱项」，
 * 结论是模型只抽短语、由确定性解析器换算、失败回问。在日记场景这条从"补丁"升级成**链路必经一步**：
 * 时间是一等检索维度——"上周三我干了啥"的主键是日期，不是语义。桌面方案里时间不是检索维度，
 * 所以那边它只是可选加固。
 *
 * 三条口径：
 * - **时段词不参与日期计算**：「前天**晚上**」与「前天」同解，时段只留在 label 里给人看；
 * - **未来一律 null**：日记没有未来条目，"明天的日记"不是解析失败而是语义不成立；
 * - **解析不出就 null，绝不猜**：调用方据此走 #4 的澄清路，而不是硬给一个窗口。
 */
object TimePhraseResolver {

    /** 闭区间 + 命中的原文短语（时段词活在这里）。 */
    data class Window(val from: LocalDate, val to: LocalDate, val label: String) {
        val isoFrom: String get() = from.toString()
        val isoTo: String get() = to.toString()
        /** 跨天数（单日窗口 = 1）。 */
        val days: Int get() = (to.toEpochDay() - from.toEpochDay() + 1).toInt()
    }

    private val RELATIVE_DAYS = linkedMapOf(
        "大前天" to -3L, "前天" to -2L, "昨天" to -1L,
        "今日" to 0L, "今天" to 0L, "本日" to 0L,
    )

    private val CN_NUM = linkedMapOf(
        "十五" to 15, "三十" to 30, "十" to 10,
        "一" to 1, "两" to 2, "二" to 2, "三" to 3, "四" to 4, "五" to 5,
        "六" to 6, "七" to 7, "八" to 8, "九" to 9,
    )

    private val WEEKDAYS = linkedMapOf(
        "一" to DayOfWeek.MONDAY, "二" to DayOfWeek.TUESDAY, "三" to DayOfWeek.WEDNESDAY,
        "四" to DayOfWeek.THURSDAY, "五" to DayOfWeek.FRIDAY, "六" to DayOfWeek.SATURDAY,
        "日" to DayOfWeek.SUNDAY, "天" to DayOfWeek.SUNDAY,
    )

    private val LAST_WEEK_PREFIXES = listOf("上周", "上星期", "上个星期", "上礼拜", "上个礼拜")
    private val THIS_WEEK_PREFIXES = listOf("本周", "这周", "这个星期", "这个礼拜", "这星期", "今周")

    /** 已知短语的直解：模型抽完短语后走这条。 */
    fun resolve(phrase: String, today: LocalDate): Window? = firstMatch(phrase.trim(), today)

    /** 从整句里找时间短语并解析。命中多个取第一个——一句问两个时间段属罕见，交给澄清而不是在这里排优先级。 */
    fun findWindow(question: String, today: LocalDate): Window? = firstMatch(question.trim(), today)

    /**
     * 判据顺序即优先级：**长的、带限定的先判**。
     * 「上周三」必须先于「上周」判掉，否则会被吞成一整周；「前天」必须先于「天」。
     */
    private fun firstMatch(q: String, today: LocalDate): Window? {
        // 「上周三」「本周五」这类**带星期限定的**短语一旦被认出，就不许再降级成整周窗口：
        // 人问的是某一天，答"上周整周"是把问题改了。「本周五」还没到 ⇒ 返回 null（日记无未来），
        // 而不是退回「本周」蒙一次。
        if (hasQualifiedWeekday(q)) return lastWeekday(q, today) ?: thisWeekWeekday(q, today)
        yearSpan(q, today)?.let { return it }
        lastMonth(q, today)?.let { return it }
        thisMonth(q, today)?.let { return it }
        lastWeek(q, today)?.let { return it }
        thisWeek(q, today)?.let { return it }
        absoluteDate(q, today)?.let { return it }
        recentDays(q, today)?.let { return it }
        daysAgo(q, today)?.let { return it }
        relativeDay(q, today)?.let { return it }
        return null
    }

    // ── 单日：相对今天 ──────────────────────────────

    private fun relativeDay(q: String, today: LocalDate): Window? {
        val hit = RELATIVE_DAYS.entries.firstOrNull { q.contains(it.key) } ?: return null
        val d = today.plusDays(hit.value)
        if (d > today) return null
        return Window(d, d, hit.key)
    }

    private fun daysAgo(q: String, today: LocalDate): Window? {
        val n = numberBefore(q, "天前") ?: return null
        val d = today.minusDays(n.toLong())
        return Window(d, d, "${n}天前")
    }

    /** 「最近 N 天」「近 N 天」「过去 N 天」含今天，所以从 N-1 天前起算；「一周」按 7 天折。 */
    private fun recentDays(q: String, today: LocalDate): Window? {
        if (q.contains("这几天") || q.contains("这几日") || q.contains("最近几天") || q.contains("近期")) {
            return Window(today.minusDays(2), today, "这几天")
        }
        for (marker in listOf("最近", "过去", "近")) {
            val idx = q.indexOf(marker)
            if (idx < 0) continue
            // 数字在 marker **之后**（「最近3天」），与「3天前」相反——两路各写各的抽取，
            // 别为了统一而发明一个既能前看又能后看的模糊匹配器。
            val tail = q.substring(idx + marker.length)
            val n = numberAfter(tail) ?: continue
            val days = if (weekUnit(tail)) n * 7 else n
            val from = today.minusDays((days - 1).coerceAtLeast(0).toLong())
            return Window(from, today, "$marker${days}天")
        }
        return null
    }

    // ── 周 ──────────────────────────────────────────

    private fun thisWeek(q: String, today: LocalDate): Window? {
        if (THIS_WEEK_PREFIXES.none { q.contains(it) }) return null
        val monday = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
        return Window(monday, today, "本周")
    }

    private fun lastWeek(q: String, today: LocalDate): Window? {
        if (LAST_WEEK_PREFIXES.none { q.contains(it) }) return null
        val monday = previousMonday(today)
        return Window(monday, monday.plusDays(6), "上周")
    }

    /** 「上周三」：上一个完整周里的那个周三。 */
    private fun lastWeekday(q: String, today: LocalDate): Window? {
        val prefix = LAST_WEEK_PREFIXES.firstOrNull { q.contains(it) } ?: return null
        val match = weekdayOf(q.substringAfter(prefix)) ?: return null
        val monday = previousMonday(today)
        val d = monday.with(TemporalAdjusters.nextOrSame(match.second))
        if (d > monday.plusDays(6)) return null
        return Window(d, d, prefix + match.first)
    }

    /** 「这周三」：本周里的那个日子；还没到就回问（日记无未来）。 */
    private fun thisWeekWeekday(q: String, today: LocalDate): Window? {
        val prefix = THIS_WEEK_PREFIXES.firstOrNull { q.contains(it) } ?: return null
        val match = weekdayOf(q.substringAfter(prefix)) ?: return null
        val monday = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
        val d = monday.with(TemporalAdjusters.nextOrSame(match.second))
        if (d > today) return null
        return Window(d, d, prefix + match.first)
    }

    // ── 月 ──────────────────────────────────────────

    /**
     * 「今年」「去年」「前年」＝整年窗口。
     * 「去年今天」这种复合说法**不支持**：会退化成整个去年（宽而不歪）。
     * 不做两短语组合解析是刻意的——那需要一个真正的表达式解析器，
     * 而这条腿的价值在确定性，不在覆盖全。
     */
    private fun yearSpan(q: String, today: LocalDate): Window? {
        val hit = listOf("前年" to -2, "去年" to -1, "今年" to 0, "本年" to 0)
            .firstOrNull { q.contains(it.first) } ?: return null
        val year = today.year + hit.second
        if (year > today.year) return null
        val from = LocalDate.of(year, 1, 1)
        val to = if (year == today.year) today else LocalDate.of(year, 12, 31)
        return Window(from, to, hit.first)
    }

    private fun thisMonth(q: String, today: LocalDate): Window? {
        if (!(q.contains("本月") || q.contains("这个月") || q.contains("这月") || q.contains("当月"))) return null
        return Window(today.withDayOfMonth(1), today, "本月")
    }

    private fun lastMonth(q: String, today: LocalDate): Window? {
        if (!(q.contains("上个月") || q.contains("上月") || q.contains("上一个月"))) return null
        val first = today.minusMonths(1).withDayOfMonth(1)
        return Window(first, first.with(TemporalAdjusters.lastDayOfMonth()), "上个月")
    }

    /**
     * 「3月5日」「3月5号」。落在未来则回看去年——人问已发生的事不会用未来日期：
     * 11 月里说"3月5日"指今年，1 月里说指去年。
     */
    private fun absoluteDate(q: String, today: LocalDate): Window? {
        val m = Regex("(\\d{1,2})\\s*月\\s*(\\d{1,2})\\s*[日号]").find(q) ?: return null
        val month = m.groupValues[1].toIntOrNull() ?: return null
        val day = m.groupValues[2].toIntOrNull() ?: return null
        if (month !in 1..12 || day !in 1..31) return null
        val candidate = runCatching { LocalDate.of(today.year, month, day) }.getOrNull() ?: return null
        val d = if (candidate > today) candidate.minusYears(1) else candidate
        return Window(d, d, m.value)
    }

    // ── 小工具 ──────────────────────────────────────

    private fun previousMonday(today: LocalDate): LocalDate =
        today.minusWeeks(1).with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))

    /**
     * 取星期。只认**紧跟前缀的那个字**（先把「星期/礼拜」让路），且后面不能接成常见复合词：
     * 「上周**三**我们」是周三，「上周**一**起玩」里的「一」是"一起"的一——
     * 做子串回退会把后者读成上周一，所以既不回退，也看一眼后面那个字。
     *
     * 两张 blocker 表按"这字更像星期还是更像数量"分层：一/两/二 更像数词（一起、两样），
     * 三~六 更像量词开头（五个、两次）。「上周一下午」单独放行——"下午"是日记里最常用的
     * 时段词之一，把它一起堵掉换来的只是少读错一种说法。
     * 这两张表是**脏值轨不是语法**：列不全就漏读，漏读的后果是退化成整周窗口（宽而不歪），
     * 比自信地指错某一天好。
     */
    private fun weekdayOf(tail: String): Pair<String, DayOfWeek>? {
        val t = tail.removePrefix("星期").removePrefix("礼拜").removePrefix("周")
        val entry = WEEKDAYS.entries.firstOrNull { t.startsWith(it.key) } ?: return null
        val next = t.getOrNull(entry.key.length) ?: return entry.key to entry.value
        val numeric = entry.key in NUMERIC_LIKE_WEEKDAYS
        val blockers = if (numeric) NUMERIC_BLOCKERS else COUNT_BLOCKERS
        if (next !in blockers) return entry.key to entry.value
        if (numeric && t.substring(entry.key.length).startsWith("下午")) return entry.key to entry.value
        return null
    }

    private val NUMERIC_LIKE_WEEKDAYS = setOf("一", "两", "二")
    private val NUMERIC_BLOCKERS = setOf('起', '下', '样', '边', '块', '定', '致', '直', '些', '点', '路')
    private val COUNT_BLOCKERS = setOf('个', '次', '群', '批', '种', '件', '半', '样')

    /** 句子里有没有"前缀 + 星期"这种带限定的说法（哪怕解析出来是未来，也算被认出）。 */
    private fun hasQualifiedWeekday(q: String): Boolean =
        (LAST_WEEK_PREFIXES + THIS_WEEK_PREFIXES).any { p ->
            q.contains(p) && weekdayOf(q.substringAfter(p)) != null
        }

    /** marker 之前的数字（「3天前」）；阿拉伯优先，再兜中文数词。 */
    private fun numberBefore(q: String, marker: String): Int? {
        val idx = q.indexOf(marker)
        if (idx <= 0) return null
        val head = q.substring(0, idx)
        Regex("(\\d+)$").find(head)?.groupValues?.get(1)?.toIntOrNull()?.let { return it }
        return CN_NUM.keys.firstOrNull { head.endsWith(it) }?.let { CN_NUM[it] }
    }

    /** marker 之后的数字（「最近30天」开头的 30）。 */
    private fun numberAfter(tail: String): Int? {
        Regex("^(\\d+)").find(tail)?.groupValues?.get(1)?.toIntOrNull()?.let { return it }
        return CN_NUM.keys.firstOrNull { tail.startsWith(it) }?.let { CN_NUM[it] }
    }

    /** 数字后面跟的是周还是天。 */
    private fun weekUnit(tail: String): Boolean {
        val rest = tail.dropWhile { it.isDigit() }.let { s ->
            CN_NUM.keys.filter { s.startsWith(it) }.maxByOrNull { it.length }?.let { s.substring(it.length) } ?: s
        }
        return rest.startsWith("周") || rest.startsWith("星期") || rest.startsWith("礼拜")
    }
}
