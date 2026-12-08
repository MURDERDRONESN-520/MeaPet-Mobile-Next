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

package com.meapet.mobile.opening

import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.TextStyle

/**
 * 日期时间源（最早裁定的基础源）：本地日期、星期、时段。
 *
 * 它是开场白的「锚」——哪怕其它源全空，这一条也在，生成退化为纯问好式开场而不是空素材。
 */
class DateTimeSource(
    private val clock: () -> LocalTime = { LocalTime.now() },
) : OpeningContextSource {

    override val id: String = ID

    override suspend fun contribute(date: LocalDate, zone: ZoneId): List<OpeningSnippet> {
        val weekday = date.dayOfWeek.getDisplayName(TextStyle.FULL, java.util.Locale.getDefault())
        return listOf(
            OpeningSnippet(
                label = "日期时间",
                text = buildString {
                    append("$date（$weekday）")
                    append(' ')
                    append(periodOf(clock()))
                },
            ),
        )
    }

    /** 时段词按本地时钟粗分——够模型措辞用，不做精确作息判定。 */
    private fun periodOf(time: LocalTime): String = when (time.hour) {
        in 5..7 -> "清晨"
        in 8..11 -> "上午"
        in 12..13 -> "中午"
        in 14..17 -> "下午"
        in 18..22 -> "晚上"
        else -> "深夜"
    }

    companion object {
        const val ID = "date-time"
    }
}
