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
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** session projection seam 独立验收（对齐 DSH registry fold / unchanged reference / snapshot）。 */
class SessionProjectionTest {
    private fun msg(role: ChatRole, text: String) = ChatMessage(role = role, content = text)
    private fun event(seq: Long, kind: SessionEventKind, payload: String = "") =
        SessionEvent("e$seq", seq, "t1", kind, payload)

    @Test
    fun `多unit独立fold_无关事件返回同引用`() {
        val registry = SessionProjectionRegistry()
        val messages = registry.register(ModelVisibleMessagesProjection())
        var counterCalls = 0
        val counter = object : SessionProjection<Int> {
            override val key = "counter"
            override val stateVersion = 1
            override fun initial() = 0
            override fun apply(state: Int, event: SessionEvent): Int {
                counterCalls++
                return if (event.kind == SessionEventKind.USER_MESSAGE) state + 1 else state
            }
        }
        val counterHandle = registry.register(counter)

        val before = registry.snapshot<List<com.meapet.mobile.chat.ChatMessage>>("modelVisibleMessages")!!.state
        registry.drive(event(1, SessionEventKind.ATTEMPT, "Success")) // 无关事件
        val after = registry.snapshot<List<com.meapet.mobile.chat.ChatMessage>>("modelVisibleMessages")!!.state
        assertSame(before, after) // 零下游工作
        assertEquals(1, counterCalls) // 另一 unit 仍被驱动

        registry.drive(event(2, SessionEventKind.USER_MESSAGE, SessionEventProjector.encode(msg(ChatRole.user, "你好"))))
        assertEquals(1, registry.snapshot<Int>("counter")!!.state)
        assertTrue(registry.snapshot<List<com.meapet.mobile.chat.ChatMessage>>("modelVisibleMessages")!!.state.size == 1)
        assertEquals(1, counterHandle.stateOf()) // dispose 前 reader 直接读当前状态
    }

    @Test
    fun `snapshot带lastSeq_dispose后handle仍可读`() {
        val registry = SessionProjectionRegistry()
        val handle = registry.register(ModelVisibleMessagesProjection())
        registry.drive(event(7, SessionEventKind.USER_MESSAGE, SessionEventProjector.encode(msg(ChatRole.user, "一"))))
        val snap = registry.snapshot<List<com.meapet.mobile.chat.ChatMessage>>("modelVisibleMessages")!!
        assertEquals(7L, snap.lastSeq)
        assertEquals(1, snap.state.size)

        handle.dispose()
        assertEquals(null, registry.snapshot<List<com.meapet.mobile.chat.ChatMessage>>("modelVisibleMessages"))
        // dispose 后 handle 保留原 unit，仍可 fold（DSH ProjectionHandle.readerFor 语义）
        assertEquals(1, handle.stateOf().size)
        val reader = handle.readerFor { registry.committedEvents() }
        assertEquals(1, reader().size)
    }

    @Test
    fun `版本不兼容拒绝注册`() {
        val registry = SessionProjectionRegistry()
        registry.register(ModelVisibleMessagesProjection())
        val conflict = object : SessionProjection<Int> {
            override val key = "modelVisibleMessages"
            override val stateVersion = 2
            override fun initial() = 0
            override fun apply(state: Int, event: SessionEvent) = state
        }
        var rejected = false
        try { registry.register(conflict) } catch (e: IllegalArgumentException) { rejected = true }
        assertTrue(rejected)
    }
}
