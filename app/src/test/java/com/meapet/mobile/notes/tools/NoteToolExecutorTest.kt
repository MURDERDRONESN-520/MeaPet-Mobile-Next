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

package com.meapet.mobile.notes.tools

import com.meapet.mobile.notes.InMemoryNoteStore
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** AI 侧写入工具：信封协议 / 新建更新检索 / 参数错误。 */
class NoteToolExecutorTest {
    private val json = Json { ignoreUnknownKeys = true }
    private fun ok(result: String): Boolean = json.parseToJsonElement(result).jsonObject["ok"]!!.jsonPrimitive.content.toBoolean()

    @Test
    fun `新建再更新再检索`() = runTest {
        val store = InMemoryNoteStore()
        val exec = NoteToolExecutor(store)

        val created = exec.execute(NoteToolSchemas.CREATE_NOTE, """{"content":"明天交报告","kind":"boolean","category":"工作"}""")
        assertTrue(ok(created))
        val id = Regex("已记下：([^ ]+)").find(json.parseToJsonElement(created).jsonObject["message"]!!.jsonPrimitive.content)!!.groupValues[1]

        val updated = exec.execute(NoteToolSchemas.UPDATE_NOTE, """{"id":"$id","done":true}""")
        assertTrue(ok(updated))
        assertEquals(true, store.get(id)?.done)

        val found = exec.execute(NoteToolSchemas.SEARCH_NOTES, """{"query":"交报告"}""")
        assertTrue(ok(found))
        assertTrue(found.contains("交报告"))
    }

    @Test
    fun `提醒时间用日期时间字符串而非Unix时间戳`() = runTest {
        val store = InMemoryNoteStore()
        val exec = NoteToolExecutor(store)
        val ok = exec.execute(NoteToolSchemas.CREATE_NOTE,
            """{"content":"开会","kind":"boolean","remindAt":"2026-12-01 15:30"}""")
        assertTrue("日期时间字符串应被接受", json.parseToJsonElement(ok).jsonObject["ok"]!!.jsonPrimitive.content.toBoolean())
        val id = Regex("已记下：([^ ]+)").find(json.parseToJsonElement(ok).jsonObject["message"]!!.jsonPrimitive.content)!!.groupValues[1]
        val parsed = store.get(id)?.remindAt
        assertTrue("应解析出时间戳", parsed != null && parsed > 0)

        val bad = exec.execute(NoteToolSchemas.CREATE_NOTE,
            """{"content":"开会2","kind":"boolean","remindAt":"1730000000000"}""")
        assertTrue("Unix 时间戳应被拒绝", !json.parseToJsonElement(bad).jsonObject["ok"]!!.jsonPrimitive.content.toBoolean())
    }

    @Test
    fun `参数错误返回信封不抛`() = runTest {
        val exec = NoteToolExecutor(InMemoryNoteStore())
        assertTrue(!ok(exec.execute(NoteToolSchemas.CREATE_NOTE, """{"content":"x"}"""))) // 缺 kind
        assertTrue(!ok(exec.execute(NoteToolSchemas.UPDATE_NOTE, """{"id":"nope"}"""))) // 不存在
        assertTrue(!ok(exec.execute("unknown", "{}")))
    }
}
