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

import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.launch
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.test.assertFailsWith

/** notes-todo 单入口写入 + 检索的契约测试。 */
class NoteStoreTest {

    @Test
    fun `单入口_新建不带id_更新带id`() = runTest {
        val store = InMemoryNoteStore()
        val created = store.write(NoteItem(id = "", content = "明天交报告", kind = NoteItem.Kind.BOOLEAN))
        assertTrue(created.id.isNotBlank())
        assertEquals("明天交报告", store.get(created.id)?.content)

        val updated = store.write(created.copy(content = "后天交报告", done = true))
        assertEquals("后天交报告", store.get(created.id)?.content)
        assertEquals(true, store.get(created.id)?.done)
        assertEquals(1, store.all().size)
    }

    @Test
    fun `写已有指定不存在的id被拒`() = runTest {
        val store = InMemoryNoteStore()
        assertFailsWith<IllegalArgumentException> {
            store.write(NoteItem(id = "not-exist", content = "x", kind = NoteItem.Kind.BOOLEAN))
        }
    }

    @Test
    fun `内容必填`() = runTest {
        assertFailsWith<IllegalArgumentException> {
            InMemoryNoteStore().write(NoteItem(id = "", content = "  ", kind = NoteItem.Kind.BOOLEAN))
        }
    }

    @Test
    fun `两种完成状态类型混排`() = runTest {
        val store = InMemoryNoteStore()
        val bool = store.write(NoteItem("", "布尔待办", NoteItem.Kind.BOOLEAN, done = false))
        val fill = store.write(NoteItem("", "回填待办", NoteItem.Kind.FILL, filled = null))
        assertEquals(2, store.all().size)
        assertEquals(false, bool.isDone)
        assertEquals(false, fill.isDone) // FILL 未回填 = 未完成
        val filled = store.write(fill.copy(filled = "已经做了"))
        assertEquals(true, filled.isDone)
    }

    @Test
    fun `双主体并发写同一条不丢失覆盖`() = runTest {
        val store = InMemoryNoteStore()
        val n = store.write(NoteItem("", "原始", NoteItem.Kind.BOOLEAN))
        // UI 侧与 AI 工具侧并发改同一条（不同字段），单入口 + 锁保证不打架
        val jobs = listOf(
            async { store.write(n.copy(content = "UI改")) },
            async { store.write(n.copy(done = true)) }
        )
        jobs.awaitAll()
        assertEquals(1, store.all().size) // 没有多出幽灵条目
        // 两次全量替换必有先后，结果是其中一个完整版本，不会出现半新半旧的损坏态
        val final = store.get(n.id)!!
        assertTrue(final.content == "UI改" || final.done)
    }

    @Test
    fun `检索_关键词_时间_分类`() = runTest {
        val store = InMemoryNoteStore()
        val n = store.write(NoteItem("", "取快递", NoteItem.Kind.BOOLEAN, remindAt = 1000L, category = "生活"))
        assertEquals(n.id, store.search("快递").single().id)
        assertEquals(n.id, store.inRange(500L, 1500L).single().id)
        assertEquals(n.id, store.byCategory("生活").single().id)
        assertTrue(store.inRange(2000L, 3000L).isEmpty())
        assertNull(store.get("missing"))
        assertNotNull(n.id)
    }
}
