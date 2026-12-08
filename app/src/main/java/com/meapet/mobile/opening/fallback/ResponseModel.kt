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

import androidx.annotation.ArrayRes
import java.time.DayOfWeek
import java.time.LocalDate

/** 一天里的时段（与 DateTimeSource 的口径对齐，粗分即可）。 */
enum class DayPeriod { MORNING, NOON, AFTERNOON, EVENING, NIGHT }

/** 节日前 / 当天 / 后——「温度曲线」三段。 */
enum class Phase { PRE, DAY, POST }

/**
 * 一条响应规则（Valve Rules × DA 条件过滤）：
 * - [priority] 越小越优先（DA「NPC 只说第一条可用」）；
 * - [conditions] 全部满足才可用（AND，Valve required criterion）；
 * - [group] 指向同义多变体组（响应组）。
 */
data class ResponseRule(
    val priority: Int,
    val conditions: Set<ResponseCondition>,
    val group: ResponseGroup,
    /** 与 string-array 下标对应的挑选参数；留空 = 全部默认（易增：加句子不用改这里）。 */
    val lineMeta: List<ResponseLineMeta> = emptyList(),
)

/** 条件：全部命中才让该规则可用。 */
sealed interface ResponseCondition {
    /** 节日（农历/固定/可算浮动统一成 id）+ 温度曲线阶段。 */
    data class Festival(val id: String, val phase: Phase) : ResponseCondition

    data class Weekday(val days: Set<DayOfWeek>) : ResponseCondition

    data class Period(val periods: Set<DayPeriod>) : ResponseCondition

    /** 除日期时间源外三路素材全空——只在「无实质输入」规则上挂。 */
    data object SubstantiveInputEmpty : ResponseCondition
}

/** 同义多变体组：[linesRes] 指向 `opening_fallbacks.xml` 的 string-array。 */
data class ResponseGroup(
    @ArrayRes val linesRes: Int,
)

/**
 * 单句元数据（实际文案在 string-array 里，这里只放非文案的挑选参数）。
 * 注意：文案走 `@ArrayRes` 整组，故 weight/cooldown 按**组内下标**记，不绑具体句子。
 */
data class ResponseLineMeta(
    val weight: Int = 1,
    val onceOnly: Boolean = false,
    val cooldownDays: Int = 0,
)

/** 日历事实：选句的 criteria 输入。 */
data class CalendarFacts(
    val date: LocalDate,
    /** 当天命中的节日 id（最具体一层），null = 非节日。 */
    val festivalId: String?,
    val phase: Phase?,
    val weekday: DayOfWeek,
    val period: DayPeriod,
    val season: Season,
)

enum class Season { SPRING, SUMMER, AUTUMN, WINTER }
