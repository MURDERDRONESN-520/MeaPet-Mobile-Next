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

package com.meapet.mobile.notes

import com.meapet.mobile.knowledge.EventUnit
import com.meapet.mobile.knowledge.SemanticPath

/**
 * 记事本语义检索（提案"多套检索"的语义路）。
 *
 * 复用已有的 [SemanticPath]（端侧 embedding 主路 + 云端逐条翻回退）——notes 不是新造一套
 * 语义实现，而是把自己的条目投影成 [EventUnit] 交给同一条语义路打分。
 *
 * 不可用（默认档无端侧嵌入且云端回退关闭）时 hits 为空，由调用方降级关键词检索。
 * 语义路**运行时故障**（A8）不炸调用方：照样降级，但带因放进 [SearchResult.fault]——
 * 被吞与降级区别就在这一格。notes 页是否呈现该故障不在本轮裁定范围（裁的是聊天错误卡），
 * 现场只留读数不接线。
 */
class NoteSemanticSearch(
    private val store: NoteStore,
    private val semanticPaths: List<SemanticPath>,
) {

    /** 命中 + 本次语义路的运行时故障（null = 没坏；档位缺席不算坏）。 */
    data class SearchResult(
        val hits: List<Pair<NoteItem, Float>>,
        val fault: com.meapet.mobile.knowledge.SemanticSearchFault? = null,
    )

    /** @return 按语义分数降序的命中（score 0..1）与故障；无可用语义路或空库返回空。 */
    suspend fun search(question: String): SearchResult {
        val paths = semanticPaths.filter { it.available }
        if (paths.isEmpty()) return SearchResult(emptyList())
        val notes = store.all()
        if (notes.isEmpty()) return SearchResult(emptyList())
        val units = notes.map { note ->
            EventUnit(
                id = note.id,
                date = java.time.Instant.ofEpochMilli(note.createdAt)
                    .atZone(java.time.ZoneId.systemDefault()).toLocalDate().toString(),
                content = listOfNotNull(note.content, note.filled).joinToString(" "),
                occurredAt = note.createdAt,
                tags = note.category?.let { listOf(it) } ?: emptyList(),
            )
        }
        val byId = notes.associateBy { it.id }
        var fault: com.meapet.mobile.knowledge.SemanticSearchFault? = null
        val hits = paths.flatMap { path ->
            // 一条路坏了不炸整次搜索：接住、记下 fault、继续降级（关键词腿在调用方）。
            // 非契约的意外不在这里兜——它不是本轮裁的「被吞点」，不给它编判语。
            val scored = try {
                path.score(question, units)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: com.meapet.mobile.knowledge.SemanticSearchFailure) {
                fault = e.fault
                emptyList()
            }
            scored.mapNotNull { hit -> byId[hit.eventId]?.to(hit.score) }
        }
            .groupBy({ it.first.id }, { it.second })
            .map { (id, scores) -> byId[id]!! to scores.maxOrNull()!! }
            .sortedByDescending { it.second }
        return SearchResult(hits, fault)
    }
}
