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

/**
 * 「每天只跑一次」的守卫（daily-opening-story，人裁 2026-12-01：本地日期变更即算新的一天，
 * 只生成当天的、跨天没启动不补）。
 *
 * [acquireToday] 的语义是**领取**：放行即把今天的日期落盘。落盘发生在发起生成之前——
 * API 失败、进程崩溃都不当天重跑，不双花 API（与日记补记「失败不记账、下次接着补」相反：
 * 开场白失败的代价是钱与一次打扰，补记失败的代价是一天的记录缺失）。
 *
 * 注入点而非直连 DataStore：日期读取与写入各给一个函数，装配侧接 SettingsManager，
 * 单测给内存 fake 并注入 `today` 来验跨天行为。
 */
class DailyOpeningRunGuard(
    private val lastDate: () -> String,
    private val markRun: suspend (String) -> Unit,
    private val today: () -> LocalDate = { LocalDate.now() },
) {
    /**
     * @return 今天要跑则返回该日期（并已落盘「今天已跑」）；今天已跑过返回 null。
     */
    suspend fun acquireToday(): LocalDate? {
        val date = today()
        if (lastDate() == date.toString()) return null
        markRun(date.toString())
        return date
    }

    /** 只问不领（排查/测试用）。 */
    fun alreadyRanToday(): Boolean = lastDate() == today().toString()
}
