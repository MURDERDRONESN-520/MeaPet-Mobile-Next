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

import java.time.LocalDate

/**
 * 知识库检索编排：**时间先收窄，字面与语义再排序**，最后交 [RetrievalPolicy] 定档。
 *
 * 入口处有一层**薄投影**（v3 人裁折中：调取以事件为单位，落盘以天为单位）：
 * 仓库里的天记录经 [KnowledgeCard.toEventUnits] 投影成 [EventUnit] 才进三腿——
 * 时间窗过滤、打分、候选、注入都跑在事件上，天记录只在这个函数里露面。
 *
 * 三层的次序不是排版需要，是各自的能力形状决定的：
 * - **时间路**是确定性计算，且"上周三"这种问法主键就是日期——所以它是**过滤器**不是打分器，
 *   窗口内事件不多于 top-k 时直接就是答案，不该让措辞重合度去判它低分；
 * - **字面路**端侧零依赖、零出端，专名与别名靠它兜；
 * - **语义路**是可插拔的（[SemanticPath]）：端侧嵌入是主路，没装嵌入时云端逐条翻作回退。
 *   语义这个细分上 embedding 更优，云端的优势在 Agent 型任务——分工按能力划。
 *
 * 本类不碰网络、不碰 Android 组件，注入的 [semanticPaths] 在单测里换成假实现就能整条跑通。
 */
class KnowledgeRetriever(
    val repository: KnowledgeStore,
    private val semanticPaths: List<SemanticPath>,
    private val today: () -> LocalDate = { LocalDate.now() },
) {

    data class Outcome(
        val hits: List<RetrievalPolicy.Hit>,
        val route: RetrievalPolicy.Route,
        /** 解析到的时间短语，注入块要写"你问的是上周三"，澄清文案也要用它。 */
        val timePhrase: String? = null,
        /** 命中的事件单元（按事件 id 取），注入块直接渲染用；检索器手里现成，不必调用方再查一次库。 */
        val units: Map<String, EventUnit> = emptyMap(),
        /**
         * 本次语义路的**运行时故障**（error-passthrough A8，人裁 2026-12-18）。
         *
         * 有故障时检索照跑（字面腿兜底、route 照判）——这是"不拦"，但故障不蒸发：
         * 消费方据此给可见信号。null 可能是"语义路正常"也可能是"压根没跑语义腿"（空库/短路），
         * 所以它只回答"这次语义路坏在哪"，不回答"语义路在不在"——后者是档位，不是故障。
         */
        val fault: SemanticSearchFault? = null,
    )

    suspend fun retrieve(question: String): Outcome {
        val window = TimePhraseResolver.findWindow(question, today())
        // 时间窗解析出来 → 日期谓词下推进库（Room 走 date 索引）；无窗才全量取回。
        val records = if (window == null) repository.retrievable()
        else repository.inDateRange(window.isoFrom, window.isoTo)

        if (records.isEmpty()) {
            // 空窗≠空库：窗里解析出了日子但那几天没记，与库里压根没内容是两句话，
            // 出口也不同。区分靠一次全量读——只发生在本来就要空手而归的路上，
            // 命中路径永远不多读这一趟。
            if (window == null || repository.retrievable().isEmpty()) {
                return Outcome(emptyList(), RetrievalPolicy.Route.EMPTY_LIBRARY)
            }
            return Outcome(emptyList(), RetrievalPolicy.Route.NO_ENTRY_IN_WINDOW, window.label)
        }

        // 薄投影：检索面以事件为单位。有窗时记录已在窗内（下推过滤）；记了天却没事件的
        // 天投影不出单元——那也属于"那几天没记"，见上同款出口。
        val units = records.flatMap { it.toEventUnits() }
        if (window != null && units.isEmpty()) {
            return Outcome(emptyList(), RetrievalPolicy.Route.NO_ENTRY_IN_WINDOW, window.label)
        }

        RetrievalPolicy.timeShortCircuit(window, units)?.let { shortcut ->
            val byId = units.associateBy { it.id }
            return Outcome(shortcut, RetrievalPolicy.Route.INJECT, window?.label, byId.filterKeys { id ->
                shortcut.any { it.eventId == id }
            })
        }

        val lexical = LexicalPath.hits(question, units)
        // 语义腿**只跑第一条可用的**：端侧嵌入是主路，装了它就不该再白跑一次云端回退——
        // 回退的存在理由正是"没导入 embedding"，不是"多一路投票"。
        // 运行时故障（A8）在这里**接住但不吞**：分数按缺席处理、字面腿照常兜底，
        // 原因带进 Outcome.fault 交给消费方呈现——此前这里是"断了"与"没查到"塌成同一个空列表。
        var fault: SemanticSearchFault? = null
        val semantic: List<RetrievalPolicy.Hit> = try {
            semanticPaths.firstOrNull { it.available }?.score(question, units).orEmpty()
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: SemanticSearchFailure) {
            fault = e.fault
            emptyList()
        }
        // 非契约的意外（实现自己的 bug）不在这里兜：它照旧落调用方既有的 runCatching
        // （ChatService 记日志、这一轮当没查到）。在这里按 EMBED 档硬套判语，等于给一个
        // Room 之类的 bug 编一句「嵌入模型没能算出向量」——判语不准，剪掉。
        val fused = RetrievalPolicy.fuse(lexical, semantic)
        val byId = units.associateBy { it.id }
        return Outcome(
            fused,
            RetrievalPolicy.route(fused, hasCandidates = true),
            window?.label,
            byId.filterKeys { id -> fused.any { it.eventId == id } },
            fault,
        )
    }

    /** 命中埋点：落**事件**上（ChatService 事后转后台调，写盘走仓库同一条 persist）。 */
    suspend fun recordEventHits(eventIds: List<String>) {
        val now = System.currentTimeMillis()
        eventIds.forEach { repository.touchEventHit(it, now) }
    }
}
