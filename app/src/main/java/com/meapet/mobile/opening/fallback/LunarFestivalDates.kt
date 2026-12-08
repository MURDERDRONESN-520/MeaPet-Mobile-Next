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

import java.time.LocalDate

/**
 * 农历节日的公历日期静态表（2026–2035，人裁 2026-12-03「农历必选纳入」）。
 *
 * 表是**离线生成、运行时零依赖**：用 `lunardate` 按农历节日当天换算成公历，
 * 结果写死在这里；App 运行时不引任何农历库。加一年 = 加一段数据，不碰选择逻辑。
 * 超出表范围的年份：农历节日不命中 → 走更低优先级的规则（固定/浮动节日或通用池），不崩。
 */
internal object LunarFestivalDates {

    /** 公历日期 ISO 串 → 节日 id。 */
    private val BY_DATE: Map<String, String> = buildMap {
        // 2026
        put("2026-02-17", "spring_festival")
        put("2026-03-03", "lantern")
        put("2026-06-19", "dragon_boat")
        put("2026-08-19", "qixi")
        put("2026-09-25", "mid_autumn")
        // 2027
        put("2027-02-06", "spring_festival")
        put("2027-02-20", "lantern")
        put("2027-06-09", "dragon_boat")
        put("2027-08-08", "qixi")
        put("2027-09-15", "mid_autumn")
        // 2028
        put("2028-01-26", "spring_festival")
        put("2028-02-09", "lantern")
        put("2028-05-28", "dragon_boat")
        put("2028-08-26", "qixi")
        put("2028-10-03", "mid_autumn")
        // 2029
        put("2029-02-13", "spring_festival")
        put("2029-02-27", "lantern")
        put("2029-06-16", "dragon_boat")
        put("2029-08-16", "qixi")
        put("2029-09-22", "mid_autumn")
        // 2030
        put("2030-02-03", "spring_festival")
        put("2030-02-17", "lantern")
        put("2030-06-05", "dragon_boat")
        put("2030-08-05", "qixi")
        put("2030-09-12", "mid_autumn")
        // 2031
        put("2031-01-23", "spring_festival")
        put("2031-02-06", "lantern")
        put("2031-06-24", "dragon_boat")
        put("2031-08-24", "qixi")
        put("2031-10-01", "mid_autumn")
        // 2032
        put("2032-02-11", "spring_festival")
        put("2032-02-25", "lantern")
        put("2032-06-12", "dragon_boat")
        put("2032-08-12", "qixi")
        put("2032-09-19", "mid_autumn")
        // 2033
        put("2033-01-31", "spring_festival")
        put("2033-02-14", "lantern")
        put("2033-06-01", "dragon_boat")
        put("2033-08-01", "qixi")
        put("2033-09-08", "mid_autumn")
        // 2034
        put("2034-02-19", "spring_festival")
        put("2034-03-05", "lantern")
        put("2034-06-20", "dragon_boat")
        put("2034-08-20", "qixi")
        put("2034-09-27", "mid_autumn")
        // 2035
        put("2035-02-08", "spring_festival")
        put("2035-02-22", "lantern")
        put("2035-06-10", "dragon_boat")
        put("2035-08-10", "qixi")
        put("2035-09-16", "mid_autumn")
    }

    /** 公历日期 → 节日 id（表内命中）。 */
    fun festivalOn(date: LocalDate): String? = BY_DATE[date.toString()]
}
