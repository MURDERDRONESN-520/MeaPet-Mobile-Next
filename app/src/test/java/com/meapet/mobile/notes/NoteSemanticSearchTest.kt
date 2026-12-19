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
import com.meapet.mobile.knowledge.RetrievalPolicy
import com.meapet.mobile.knowledge.SemanticPath
import com.meapet.mobile.knowledge.SemanticSearchFault
import com.meapet.mobile.knowledge.SemanticSearchFailure
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 记事本语义检索：复用 SemanticPath、条目投影、不可用降级。 */
class NoteSemanticSearchTest {

    private class FakePath(
        override val available: Boolean,
        private val score: Float,
    ) : SemanticPath {
        override suspend fun score(question: String, candidates: List<EventUnit>): List<RetrievalPolicy.Hit> =
            candidates.map { RetrievalPolicy.Hit(it.id, score, RetrievalPolicy.Via.SEMANTIC) }
    }

    @Test
    fun `无可用语义路返回空_由关键词降级`() = runTest {
        val store = InMemoryNoteStore()
        store.write(NoteItem("", "测试", NoteItem.Kind.BOOLEAN))
        val result = NoteSemanticSearch(store, listOf(FakePath(available = false, score = 1f))).search("测")
        assertTrue(result.hits.isEmpty())
        assertNull("档位缺席不是故障", result.fault)
    }

    @Test
    fun `语义路可用时按分数返回note`() = runTest {
        val store = InMemoryNoteStore()
        val n = store.write(NoteItem("", "明天去海边散步", NoteItem.Kind.BOOLEAN))
        val result = NoteSemanticSearch(store, listOf(FakePath(available = true, score = 0.8f))).search("海边")
        assertEquals(1, result.hits.size)
        assertEquals(n.id, result.hits[0].first.id)
        assertEquals(0.8f, result.hits[0].second)
        assertNull(result.fault)
    }

    /** VM 的 semanticSearchResult 必须把 fault 带到 UI（此前 semanticSearch 只取 .hits，fault 被吞）。 */
    @Test
    fun `VM语义检索结果带出故障供UI呈现`() = runTest {
        val store = InMemoryNoteStore()
        store.write(NoteItem("", "测试", NoteItem.Kind.BOOLEAN))
        val broken = object : SemanticPath {
            override val available = true
            override suspend fun score(question: String, candidates: List<EventUnit>): List<RetrievalPolicy.Hit> =
                throw SemanticSearchFailure(
                    SemanticSearchFault(
                        SemanticSearchFault.Kind.NETWORK,
                        detail = "quota exceeded",
                        status = 429,
                    ),
                )
        }
        val vm = com.meapet.mobile.viewmodel.NotesViewModel(store, NoteSemanticSearch(store, listOf(broken)))
        val result = vm.semanticSearchResult("测")
        assertTrue(result.hits.isEmpty())
        assertEquals(429, result.fault?.status)
        assertEquals("quota exceeded", result.fault?.detail)
        assertEquals("旧形状 semanticSearch 仍只给 hits", 0, vm.semanticSearch("测").size)
    }

    /** 路可用却运行时失败（A8）：不炸调用方（关键词降级照走），但 fault 带因——被吞与降级区别就在这一格。 */
    @Test
    fun `语义路运行时故障不炸调用方且带因`() = runTest {
        val store = InMemoryNoteStore()
        store.write(NoteItem("", "测试", NoteItem.Kind.BOOLEAN))
        val broken = object : SemanticPath {
            override val available = true
            override suspend fun score(question: String, candidates: List<EventUnit>): List<RetrievalPolicy.Hit> =
                throw SemanticSearchFailure(
                    SemanticSearchFault(SemanticSearchFault.Kind.NETWORK, detail = "connection refused"),
                )
        }
        val result = NoteSemanticSearch(store, listOf(broken)).search("测")
        assertTrue(result.hits.isEmpty())
        assertEquals(SemanticSearchFault.Kind.NETWORK, result.fault?.kind)
        assertEquals("connection refused", result.fault?.detail)
    }
}
