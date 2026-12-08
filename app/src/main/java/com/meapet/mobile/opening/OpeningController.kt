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

import android.util.Log
import com.meapet.mobile.chat.ChatMessage
import com.meapet.mobile.chat.ChatRole
import com.meapet.mobile.chat.ConversationManager
import com.meapet.mobile.opening.fallback.FestivalCalendar
import com.meapet.mobile.opening.fallback.ResponseSelector
import java.time.LocalDate

/** 一次开场白运行的结局（null = 今天不该运行，什么都不弹）。 */
sealed interface OpeningOutcome {
    /** API 产出的开场白，已作为 assistant 角色消息进对话历史。 */
    data class Generated(val text: String) : OpeningOutcome

    /**
     * 本地兜底问好（人裁 2026-12-02「兜底=简单问好、不静默跳过、不给重试按钮」）。
     * 两种来路：① 无实质输入（dynamic-opening-fallback，不发 API）；② 生成失败。
     * 文案由 [ResponseSelector] 按日期/节日选出，**不进对话历史**（人裁 2026-12-03「仅成功场景算通过」）。
     */
    data class Fallback(val text: String) : OpeningOutcome

    /** 运行时闸（enabled && notified）未开 → 交回统一知情页（防御路径，新口径下正常走不到）。 */
    data object NeedsAck : OpeningOutcome
}

/**
 * 开场白的编排：守卫（一天一次）→ 聚合注册源 → 判定实质输入 → 生成/本地兜底 → 落对话历史。
 *
 * 与日记补记的关系（人裁 2026-12-02「共用触发时机，两次独立 API 调用」）：调用侧保证
 * 本方法在日记补记 settle **之后**跑，这样 [YesterdayDiarySource] 读得到刚落库的那张卡；
 * 本方法自己不关心日记的成败（失败隔离）。
 */
class OpeningController(
    private val guard: DailyOpeningRunGuard,
    private val registry: OpeningSourceRegistry,
    private val generator: OpeningGenerator,
    private val conversationManager: ConversationManager,
    /** 功能启用真值（运行时闸）：关着不聚合、不请求。 */
    private val enabled: () -> Boolean,
    /** 兜底响应选择器（dynamic-opening-fallback）：无实质输入时不发请求、按日期/节日选句。 */
    private val fallbackSelector: ResponseSelector,
    /** 当前小时（构造 CalendarFacts 的时段）；注入以便单测钉死。 */
    private val hourProvider: () -> Int = { java.time.LocalTime.now().hour },
) {
    suspend fun runIfNeeded(): OpeningOutcome? {
        if (!enabled()) return null
        val date = guard.acquireToday() ?: return null

        val material = registry.collect(date)
        val festival = FestivalCalendar.festivalOn(date)
        val facts = com.meapet.mobile.opening.fallback.CalendarFacts(
            date = date,
            festivalId = festival?.first,
            phase = festival?.second,
            weekday = date.dayOfWeek,
            period = FestivalCalendar.periodOf(hourProvider()),
            season = FestivalCalendar.seasonOf(date),
        )

        // 无实质输入（除 DateTimeSource 外三路全空）→ 不发请求，直接本地兜底（人裁 2026-12-03）
        if (!hasSubstantiveInput(material)) {
            Log.i(TAG, "开场白无实质输入，跳过 API 走本地兜底")
            return OpeningOutcome.Fallback(fallbackSelector.pick(facts, date, material))
        }

        return when (val generation = generator.generate(material)) {
            is OpeningGeneration.Generated -> {
                // 角色消息进历史：assistant 天然 isVisibleInUi（ChatMessage.kt），
                // 于是聊天页看得见、后续对话能引用（人裁 2026-12-02 第二轮：不用 ChatRole.system）。
                conversationManager.addMessage(ChatMessage(role = ChatRole.assistant, content = generation.text))
                OpeningOutcome.Generated(generation.text)
            }

            OpeningGeneration.NeedsAck -> OpeningOutcome.NeedsAck

            is OpeningGeneration.Failed -> {
                Log.w(TAG, "开场白生成失败，走本地兜底", generation.error)
                OpeningOutcome.Fallback(fallbackSelector.pick(facts, date, material))
            }
        }
    }

    /** 除 DateTimeSource（label="日期时间"）外是否有内容。 */
    private fun hasSubstantiveInput(material: com.meapet.mobile.opening.OpeningMaterial): Boolean =
        material.sections.any { section -> section.any { it.label != "日期时间" } }

    private companion object {
        const val TAG = "OpeningController"
    }
}
