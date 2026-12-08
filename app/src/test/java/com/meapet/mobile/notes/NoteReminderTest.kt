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
import org.junit.Assert.assertTrue
import org.junit.Test

/** 到点提醒注入：判定 / 去重 / 完成豁免。 */
class NoteReminderTest {

    @Test
    fun `未到点不注入_到点注入且只注入一次`() = runTest {
        val store = InMemoryNoteStore()
        store.write(NoteItem("", "3点开会", NoteItem.Kind.BOOLEAN, remindAt = 1000L))
        val reminder = NoteReminder(store)

        assertTrue("未到点不注入", reminder.inject(now = 999L).isEmpty())
        val text = reminder.inject(now = 1000L)
        assertTrue("到点应注入", text.contains("3点开会"))

        // 已注入过 → 同轮/后续不再重复
        assertTrue("去重", reminder.inject(now = 1001L).isEmpty())
    }

    @Test
    fun `已完成的不注入_无提醒时间的不注入`() = runTest {
        val store = InMemoryNoteStore()
        store.write(NoteItem("", "做完了", NoteItem.Kind.BOOLEAN, remindAt = 1000L, done = true))
        store.write(NoteItem("", "无提醒", NoteItem.Kind.BOOLEAN, remindAt = null))
        val reminder = NoteReminder(store)
        assertTrue(reminder.inject(now = 2000L).isEmpty())
    }

    @Test
    fun `开放回填型未回填视为未完成_到点也注入`() = runTest {
        val store = InMemoryNoteStore()
        store.write(NoteItem("", "交周报", NoteItem.Kind.FILL, remindAt = 1000L, filled = null))
        val text = NoteReminder(store).inject(now = 1500L)
        assertTrue(text.contains("交周报"))
    }
}
