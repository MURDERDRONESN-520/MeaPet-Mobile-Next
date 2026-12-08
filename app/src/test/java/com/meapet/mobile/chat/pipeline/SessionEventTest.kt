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

package com.meapet.mobile.chat.pipeline

import com.meapet.mobile.chat.ChatMessage
import com.meapet.mobile.chat.ChatRole
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** SessionEvent append-only log + deriveMessages 投影的独立验收（对齐 DSH core/session）。 */
class SessionEventTest {

    private class FakeStore : SessionEventStore {
        val events = mutableListOf<SessionEvent>()
        override suspend fun append(event: SessionEvent) { events += event }
        override suspend fun eventsForTurn(turnId: String) = events.filter { it.turnId == turnId }
        override suspend fun allEvents() = events.toList()
        override suspend fun latestRequestHeader() =
            events.lastOrNull { it.kind == SessionEventKind.REQUEST_HEADER }
        override suspend fun nextSeq() = (events.maxOfOrNull { it.seq } ?: 0L) + 1
    }

    private fun msg(role: ChatRole, text: String, turnId: String? = null) = ChatMessage(
        role = role, content = text, turnId = turnId,
    )

    @Test
    fun `模型可见事件按seq投影为历史_attempt与header被排除`() {
        val events = listOf(
            SessionEvent("1", 1, "t1", SessionEventKind.SYSTEM_MESSAGE, SessionEventProjector.encode(msg(ChatRole.system, "人设"))),
            SessionEvent("2", 2, "t1", SessionEventKind.USER_MESSAGE, SessionEventProjector.encode(msg(ChatRole.user, "你好", "t1"))),
            SessionEvent("3", 3, "t1", SessionEventKind.REQUEST_HEADER, "人设", "p", "m"),
            SessionEvent("4", 4, "t1", SessionEventKind.ATTEMPT, "Success"),
            SessionEvent("5", 5, "t1", SessionEventKind.ASSISTANT_MESSAGE, SessionEventProjector.encode(msg(ChatRole.assistant, "你好呀", "t1"))),
        )
        val derived = SessionEventProjector.derive(events)
        assertEquals(listOf("人设", "你好", "你好呀"), derived.map { it.content })
        assertEquals(listOf(ChatRole.system, ChatRole.user, ChatRole.assistant), derived.map { it.role })
    }

    @Test
    fun `replay重建一次请求含system与provider且不混入attempt`() = runTest {
        val store = FakeStore()
        fun append(seq: Long, kind: SessionEventKind, payload: String, p: String? = null, m: String? = null) =
            SessionEvent("e$seq", seq, "t1", kind, payload, p, m)
        store.append(append(1, SessionEventKind.SYSTEM_MESSAGE, SessionEventProjector.encode(msg(ChatRole.system, "人设"))))
        store.append(append(2, SessionEventKind.USER_MESSAGE, SessionEventProjector.encode(msg(ChatRole.user, "问题"))))
        store.append(append(3, SessionEventKind.REQUEST_HEADER, "人设", "provider-x", "model-y"))
        store.append(append(4, SessionEventKind.ATTEMPT, "Success"))

        val replayed = SessionEventProjector.replay(store.allEvents(), "t1")
        assertEquals("人设", replayed.systemPrompt)
        assertEquals("provider-x", replayed.provider)
        assertEquals("model-y", replayed.model)
        assertEquals(listOf("人设", "问题"), replayed.messages.map { it.content })
    }

    @Test
    fun `压缩事务括号配对_crash留孤儿锁`() {
        fun c(seq: Long, kind: SessionEventKind) = SessionEvent("c$seq", seq, null, kind, "")
        // 正常事务：start/summary/end 配对后无孤儿
        val complete = listOf(
            c(1, SessionEventKind.COMPACTION_START),
            c(2, SessionEventKind.COMPACTION_SUMMARY),
            c(3, SessionEventKind.COMPACTION_END),
        )
        assertTrue(SessionEventProjector.orphanedCompactionLocks(complete).isEmpty())
        // crash：只有 start → 可检测孤儿锁
        assertEquals(
            listOf(4L),
            SessionEventProjector.orphanedCompactionLocks(complete + c(4, SessionEventKind.COMPACTION_START)),
        )
    }

    @Test
    fun `压缩summary是log-only不进模型历史`() {
        val events = listOf(
            SessionEvent("s", 1, null, SessionEventKind.COMPACTION_SUMMARY, """{"summary":"摘要"}"""),
            SessionEvent("m", 2, null, SessionEventKind.ASSISTANT_MESSAGE, SessionEventProjector.encode(msg(ChatRole.assistant, "可见摘要"))),
        )
        assertEquals(1, SessionEventProjector.derive(events).size)
        assertEquals("可见摘要", SessionEventProjector.derive(events).single().content)
    }

    @Test
    fun `跨路由恢复只接受provider仍存在的header`() = runTest {
        val header = SessionEvent("h", 9, "t1", SessionEventKind.REQUEST_HEADER, "system", "provider-x", "model-y")
        assertEquals(
            ResumedSelection("provider-x", "model-y"),
            SessionEventProjector.resumeSelection(header, setOf("provider-x")),
        )
        // 路由变（provider 已删）→ 丢弃不透明 id
        assertEquals(null, SessionEventProjector.resumeSelection(header, setOf("provider-z")))
        assertEquals(null, SessionEventProjector.resumeSelection(null, setOf("provider-x")))
    }

    @Test
    fun `事件顺序错乱时按seq重排_append-only不改写旧事件`() {
        val events = listOf(
            SessionEvent("a", 2, "t1", SessionEventKind.USER_MESSAGE, SessionEventProjector.encode(msg(ChatRole.user, "第二句"))),
            SessionEvent("b", 1, "t1", SessionEventKind.USER_MESSAGE, SessionEventProjector.encode(msg(ChatRole.user, "第一句"))),
        )
        assertEquals(listOf("第一句", "第二句"), SessionEventProjector.derive(events).map { it.content })
        assertTrue(events[0].seq > events[1].seq) // 原列表顺序未被改写（append-only）
    }
}
