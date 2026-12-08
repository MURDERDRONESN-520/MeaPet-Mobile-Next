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

package com.meapet.mobile.opening.fallback

import com.meapet.mobile.R
import java.time.DayOfWeek

/**
 * 默认响应规则表（人裁 2026-12-03 的「易增设计」）：
 * - 规则元数据在这里（priority / conditions / group / lineMeta）；
 * - 文案在 res/values 各语言目录的 opening_fallbacks.xml 里（string-array 按组）。
 *
 * 加一句文案 = 在对应数组末尾加一行，本文件零改动（lineMeta 默认空 = 全默认）。
 * 加一条规则 = 在 [DEFAULT_RULES] 加一行（如新节日），文案数组同步加一组。
 *
 * 优先级（DA「第一条可用」，数字越小越具体）：
 * 节日当天 > 节日前/后 > 周末 > 时段 > 通用 > 末行兜底(Int.MAX_VALUE)。
 */
internal object DefaultRules {

    val DEFAULT_RULES: List<ResponseRule> = listOf(
        // ── 农历节日 · 当天（specificity 最高：春节 > 中秋 > 端午 > 七夕 > 元宵）──
        rule(10, "spring_festival", Phase.DAY, R.array.opening_fallback_spring_festival_day),
        rule(11, "mid_autumn", Phase.DAY, R.array.opening_fallback_mid_autumn_day),
        rule(12, "dragon_boat", Phase.DAY, R.array.opening_fallback_dragon_boat_day),
        rule(13, "qixi", Phase.DAY, R.array.opening_fallback_qixi_day),
        rule(14, "lantern", Phase.DAY, R.array.opening_fallback_lantern_day),
        // ── 固定 / 浮动节日 · 当天 ──
        rule(20, "new_year", Phase.DAY, R.array.opening_fallback_new_year_day),
        rule(21, "christmas", Phase.DAY, R.array.opening_fallback_christmas_day),
        rule(22, "valentine", Phase.DAY, R.array.opening_fallback_valentine_day),
        rule(23, "national_day", Phase.DAY, R.array.opening_fallback_national_day_day),
        rule(24, "labour_day", Phase.DAY, R.array.opening_fallback_labour_day_day),
        rule(25, "children_day", Phase.DAY, R.array.opening_fallback_children_day_day),
        rule(26, "mother_day", Phase.DAY, R.array.opening_fallback_mother_day_day),
        rule(27, "father_day", Phase.DAY, R.array.opening_fallback_father_day_day),
        rule(28, "thanksgiving", Phase.DAY, R.array.opening_fallback_thanksgiving_day),
        // ── 节日前 / 后（温度曲线）──
        rule(30, "spring_festival", Phase.PRE, R.array.opening_fallback_spring_festival_pre),
        rule(31, "spring_festival", Phase.POST, R.array.opening_fallback_spring_festival_post),
        rule(32, "mid_autumn", Phase.PRE, R.array.opening_fallback_mid_autumn_pre),
        rule(33, "mid_autumn", Phase.POST, R.array.opening_fallback_mid_autumn_post),
        rule(34, "christmas", Phase.PRE, R.array.opening_fallback_christmas_pre),
        // ── 周末（与时段并列，周末优先）──
        ResponseRule(
            priority = 40,
            conditions = setOf(ResponseCondition.Weekday(setOf(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY))),
            group = ResponseGroup(R.array.opening_fallback_weekend),
        ),
        // ── 时段 ──
        ResponseRule(
            priority = 50,
            conditions = setOf(ResponseCondition.Period(setOf(DayPeriod.MORNING))),
            group = ResponseGroup(R.array.opening_fallback_morning),
        ),
        ResponseRule(
            priority = 51,
            conditions = setOf(ResponseCondition.Period(setOf(DayPeriod.EVENING, DayPeriod.NIGHT))),
            group = ResponseGroup(R.array.opening_fallback_evening),
        ),
        // ── 通用日常（无条件；兜底只在无实质输入时被调用，判定在 Controller 侧）──
        ResponseRule(
            priority = 90,
            conditions = emptySet(),
            group = ResponseGroup(R.array.opening_fallback_daily),
        ),
        // ── 末行无条件兜底（DA 硬规矩）──
        ResponseRule(
            priority = Int.MAX_VALUE,
            conditions = emptySet(),
            group = ResponseGroup(R.array.opening_fallback_daily),
        ),
    )

    private fun rule(priority: Int, festival: String, phase: Phase, arrayRes: Int) = ResponseRule(
        priority = priority,
        conditions = setOf(ResponseCondition.Festival(festival, phase)),
        group = ResponseGroup(arrayRes),
    )
}
