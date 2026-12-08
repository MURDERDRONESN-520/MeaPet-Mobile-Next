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
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 记事本备份导出/导入/回滚与序列化 round-trip。 */
class NoteBackupTest {

    @Test
    fun `序列化_含特殊字符无损`() {
        val notes = listOf(
            NoteItem("n1", "开会\"带引号\"\n换行 😀", NoteItem.Kind.BOOLEAN, done = true, remindAt = 123L, category = "工作"),
            NoteItem("n2", "回填", NoteItem.Kind.FILL, filled = "做了什么"),
        )
        val decoded = NoteSerialization.decode(NoteSerialization.encode(notes))
        assertEquals(notes, decoded)
    }

    @Test
    fun `导出_替换_回滚`() = runTest {
        val store = InMemoryNoteStore()
        store.write(NoteItem("", "原始", NoteItem.Kind.BOOLEAN))
        val exported = store.exportText()!!

        val foreign = InMemoryNoteStore()
        foreign.write(NoteItem("", "外来", NoteItem.Kind.BOOLEAN))
        val foreignText = foreign.exportText()!!

        val before = store.replaceWith(foreignText)!!
        assertEquals(1, before.size)
        assertEquals("外来", store.all().single().content) // 已替换

        store.restoreAll(before)
        assertEquals("原始", store.all().single().content) // 回滚

        assertNull("非法文本应返回 null 且不改动", store.replaceWith("not json"))
        assertEquals("原始", store.all().single().content)
    }
}
