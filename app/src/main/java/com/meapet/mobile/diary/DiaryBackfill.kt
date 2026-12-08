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

package com.meapet.mobile.diary

import android.util.Log
import com.meapet.mobile.knowledge.DayTone
import com.meapet.mobile.knowledge.EventActivity
import com.meapet.mobile.knowledge.KnowledgeCard
import com.meapet.mobile.knowledge.KnowledgeEvent
import com.meapet.mobile.knowledge.KnowledgeStore
import com.meapet.mobile.knowledge.knowledgeContentHash
import java.time.LocalDate
import java.time.temporal.ChronoUnit

/** 补记一轮的结局。[NeedsAck] 与 [Failed] 都不打断已落盘的进度——下次打开从断点继续。 */
sealed interface DiaryBackfillOutcome {
    /** 没有缺日（含"今天已经补过"）——日常打开的常态，调用侧无事可做。 */
    data object Idle : DiaryBackfillOutcome

    /** 补完了：含生成日与预制「今日无事」日。 */
    data class Done(val days: List<LocalDate>) : DiaryBackfillOutcome

    /** 生成侧知情未确认：整个区间一个都没发（闸在生成器），UI 接弹窗，确认后重跑。 */
    data object NeedsAck : DiaryBackfillOutcome

    /** 某天生成失败（网络/契约）：断在那一天，已成功的天不回滚。 */
    data class Failed(val day: LocalDate, val error: Throwable) : DiaryBackfillOutcome
}

/**
 * 日切补记触发器（diary④）：当天首次打开应用时，把「上一次总结到现在」的日记补齐。
 *
 * 三条人裁（voice 2026-11-16）在这里兑现：
 * - **补「从上一次总结到现在」，不是死盯昨天**（03:33:39）——锚点是库里最后一条天记录
 *   的次日；天天打开时它恰好就是昨天（昨天＝N-1 可能没有交互，同样要有一条「无事」）。
 * - **区间跨多天 ⇒ 拆成按日的多条：一篇有内容 + 其余预制的「今日无事」**（03:38:56）
 *   ——空日不是跳过不写，是有一条写着「无事」的记录，且事件面也预制一条
 *   （天记录没事件检索面就整个消失，见 [KnowledgeCard.toEventUnits]）。
 * - **今天不记**：「逻辑上讲不可能早上记今天的日记，但是可以今天早上记昨天的日记」
 *   ——区间的右端永远是昨天，今天的事等明天补。
 *
 * 不引 WorkManager（全仓零定时依赖，`START_NOT_STICKY` 悬浮窗服务）：
 * 「当天首次打开」不需要额外记账——缺日区间为空时 [run] 自然是 [DiaryBackfillOutcome.Idle]，
 * 补过就没有缺日；某天失败也不记账，下次打开那个区间还在，从断点接着补。
 *
 * 空库引导（人裁 2026-11-16「请重新定位，这是只此一次的初始化」）：库里一条都没有时
 * 「上一次总结」不存在，区间从**最早有素材的那天**补到昨天，不设上限——
 * 开应用一次发上百个请求的情况存在，但那是一次性成本，补完之后日常打开永远只欠昨天。
 * 两源全空（全新安装）则起点取昨天本身，预制一条「无事」把日切节奏立起来。
 * 7 天窗口的旧案被否（「不是死盯昨天」要解决的正是这个，别把死盯昨天换成死盯最近 7 天）。
 *
 * @param today 今天（注入以便测试钉日期）；区间的右端是它的昨天。
 */
class DiaryBackfill(
    private val collector: DiaryMaterialCollector,
    private val generator: DiaryGenerator,
    private val repository: KnowledgeStore,
    /** 好感度守恒：每天生成一张卡（b=card.affection）后 `a += b`（人裁 2026-11-26）。 */
    private val onAffectionDelta: suspend (Int) -> Unit = {},
    private val today: () -> LocalDate = { LocalDate.now() },
) {

    /**
     * 进度源（首开强等待，人裁 2026-11-21）：先报总窗，再逐天报完成数；
     * 有素材日的生成请求出发前多报一次 [writingDay]≠null——「在等API」就算一个状态，
     * 等待窗不至整个请求期间停在「第 0 天」（人裁 2026-11-21 问题1）。
     * 预制日纯本地瞬时，不发 writingDay。
     */
    suspend fun run(
        onProgress: (done: Int, total: Int, writingDay: LocalDate?) -> Unit = { _, _, _ -> },
    ): DiaryBackfillOutcome {
        val yesterday = today().minusDays(1)
        val lastRecorded = repository.all().maxOfOrNull { it.date }?.let { LocalDate.parse(it) }
        val start = when {
            // 锚点已到昨天（含更晚）：没有缺日，日常打开的常态
            lastRecorded != null && lastRecorded >= yesterday -> {
                Log.i(TAG, "idle: lastRecorded=$lastRecorded >= yesterday=$yesterday")
                return DiaryBackfillOutcome.Idle
            }
            lastRecorded != null -> lastRecorded.plusDays(1)
            // 空库 = 只此一次的初始化：从最早有素材的那天补起。
            // 素材最早是今天（首次安装当天就聊）→ 起点收在昨天，先立「无事」的锚；
            // 完全没有素材 → 也从昨天起一条，日切节奏从这条开始
            //
            // **数据管理清除过的空库不是全新安装**（真机实测 2026-12-05）：清除锚点之前
            // 不得回填，否则清完日记下次打开就从最早素材日把刚清除的日记重新生成回来
            // （12-03 那条还真发了 API 请求）。起点收在**清除日次日**——清除当天及其前的
            // 素材属于已清除时段，不得再成日记；清除日之后新产生的素材照常被补。
            else -> {
                val guided = collector.firstMaterialDay()?.coerceAtMost(yesterday) ?: yesterday
                val cleared = repository.clearedOn()
                if (cleared != null && guided < cleared.plusDays(1)) {
                    Log.i(TAG, "cleared anchor=$cleared: guided=$guided 不早于清除日次日回填")
                    cleared.plusDays(1)
                } else guided
            }
        }
        if (start > yesterday) {
            Log.i(TAG, "idle: start=$start > yesterday=$yesterday")
            return DiaryBackfillOutcome.Idle
        }
        Log.i(TAG, "window: lastRecorded=$lastRecorded, start=$start, yesterday=$yesterday")

        val total = ChronoUnit.DAYS.between(start, yesterday).toInt() + 1
        onProgress(0, total, null)
        val filled = mutableListOf<LocalDate>()
        var day = start
        while (day <= yesterday) {
            val material = collector.collect(day)
            val card = if (material.isEmpty) {
                idleDayRecord(day)
            } else {
                onProgress(filled.size, total, day)
                when (val outcome = generator.generate(material)) {
                    is DiaryGeneration.Generated -> outcome.card
                    DiaryGeneration.NeedsAck -> {
                        Log.i(TAG, "needs ack at $day (filled so far: $filled)")
                        return DiaryBackfillOutcome.NeedsAck
                    }
                    is DiaryGeneration.Failed -> {
                        Log.w(TAG, "failed at $day", outcome.error)
                        return DiaryBackfillOutcome.Failed(day, outcome.error)
                    }
                }
            }
            repository.saveForDate(card)
            // 守恒：这张卡的 b 计入当前值 a（空卡 b=0，自然无影响）。
            if (card.affection != 0) onAffectionDelta(card.affection)
            filled.add(day)
            onProgress(filled.size, total, null)
            day = day.plusDays(1)
        }
        Log.i(TAG, "done: $filled")
        return DiaryBackfillOutcome.Done(filled)
    }

    /**
     * 预制「今日无事」：不花 API，三个字面（正文/摘要/事件）都来自同一条裁定
     * （voice 03:38:56「有一条写着『无事』的记录」）。落库即 ACTIVE、来源桌宠自写，
     * 与生成日同一档——它就是一条日记，只是内容是"无事"。
     * 基调/大类显式写不靠默认：UNKNOWN 是「没标注」（给迁移旧行用的），无事日真有值——
     * 平静的一天、不属任何大类的一件事。
     *
     * 日记页删除顶替（人裁 2026-11-20「删除当场顶替」）也用它：同一份字面同一个出处，
     * 别长出第二份。
     */
    fun idleDayRecord(day: LocalDate) = KnowledgeCard(
        date = day.toString(),
        content = IDLE_PROSE,
        summary = IDLE_SUMMARY,
        events = listOf(KnowledgeEvent(text = IDLE_EVENT, activity = EventActivity.OTHER)),
        contentHash = knowledgeContentHash(IDLE_PROSE),
        tone = DayTone.NEUTRAL,
    )

    companion object {
        private const val TAG = "DiaryBackfill"
        /** 预制空日的字面三件套。UI 折叠判定复用它们——判据只此一份，不许两处各写。 */
        const val IDLE_PROSE = "今日无事。"
        const val IDLE_SUMMARY = "今日无事"
        const val IDLE_EVENT = "无事"

        /**
         * 是否预制空日（无人改过的"今日无事"卡）。
         * 人改过（editedAt>0）的即使内容仍是"今日无事"也算有内容——那是用户主动写的，不折叠。
         */
        fun isIdle(card: com.meapet.mobile.knowledge.KnowledgeCard): Boolean =
            card.origin == com.meapet.mobile.knowledge.CardOrigin.DAILY_AUTO &&
                card.editedAt == 0L &&
                card.content == IDLE_PROSE
    }
}
