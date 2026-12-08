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

package com.meapet.mobile.db

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import com.meapet.mobile.chat.ChatMessage
import com.meapet.mobile.chat.ChatRole
import com.meapet.mobile.chat.tools.ToolCall
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * assistant 的 tool_calls 随消息持久化（tool-call-history-pairing）。
 *
 * 旧版本只存 tool 消息、不存 assistant 的 tool_calls，重建请求时 tool 找不到配对
 * assistant → 端点 400。钉三件事：toRow/toMessage 往返保字段；坏 JSON 当缺席；
 * 7→8 迁移纯加列且旧行完好。
 */
@RunWith(RobolectricTestRunner::class)
class ToolCallsPersistenceTest {

    @Test
    fun `assistant工具调用随Room行往返不丢`() {
        val calls = listOf(
            ToolCall("call-1", "web_search", "{\"q\":\"天气\"}"),
            ToolCall("call-2", "memory_add", "{\"text\":\"记住\"}"),
        )
        val msg = ChatMessage(role = ChatRole.assistant, content = "我先查一下", toolCalls = calls)

        val restored = msg.toRow(0).toMessage()

        assertEquals(calls, restored.toolCalls)
        assertEquals("call-1", restored.toolCalls?.first()?.id)
        assertEquals("{\"q\":\"天气\"}", restored.toolCalls?.first()?.argumentsJson)
    }

    @Test
    fun `坏JSON的toolCalls当缺席且不连累消息加载`() {
        val row = ChatMessageRow(
            id = "bad-1", seq = 0, role = "assistant", content = "正文还在", ts = 0,
            period = "2026-12", failed = false, injected = false, summary = false,
            memoryOpsBlock = null, toolCalls = "{not json",
        )

        val restored = row.toMessage()
        assertNull(restored.toolCalls)
        assertEquals("正文还在", restored.content)
    }

    @Test
    fun `旧行没有toolCalls时字段缺席`() {
        val row = ChatMessageRow(
            id = "old-1", seq = 0, role = "assistant", content = "旧消息", ts = 0,
            period = "2026-12", failed = false, injected = false, summary = false,
            memoryOpsBlock = null,
        )
        assertNull(row.toMessage().toolCalls)
    }

    @Test
    fun `迁移7到8加toolCalls列且旧行完好`() {
        val config = SupportSQLiteOpenHelper.Configuration.builder(RuntimeEnvironment.getApplication())
            .name("chat_toolcalls_migration_test.db")
            .callback(object : SupportSQLiteOpenHelper.Callback(7) {
                override fun onCreate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                    db.execSQL(
                        "CREATE TABLE `chat_messages` (" +
                            "`id` TEXT NOT NULL, `seq` INTEGER NOT NULL, `role` TEXT NOT NULL, " +
                            "`content` TEXT NOT NULL, `ts` INTEGER NOT NULL, `period` TEXT NOT NULL, " +
                            "`failed` INTEGER NOT NULL, `injected` INTEGER NOT NULL, `summary` INTEGER NOT NULL, " +
                            "`memoryOpsBlock` TEXT, `reasoning` TEXT, `provider` TEXT, `model` TEXT, " +
                            "`attachment` TEXT, PRIMARY KEY(`id`))"
                    )
                }

                override fun onUpgrade(
                    db: androidx.sqlite.db.SupportSQLiteDatabase, oldVersion: Int, newVersion: Int
                ) = Unit
            })
            .build()
        val db = FrameworkSQLiteOpenHelperFactory().create(config).writableDatabase
        db.insert(
            "chat_messages", SQLiteDatabase.CONFLICT_REPLACE,
            ContentValues().apply {
                put("id", "old-row"); put("seq", 0); put("role", "assistant")
                put("content", "迁移前的话"); put("ts", 0); put("period", "2026-12")
                put("failed", 0); put("injected", 0); put("summary", 0)
            },
        )

        ChatDatabase.MIGRATION_7_8.migrate(db)

        val cursor = db.query("SELECT `content`, `toolCalls` FROM `chat_messages` WHERE `id` = 'old-row'")
        assertTrue("旧行必须还在", cursor.moveToFirst())
        assertEquals("迁移前的话", cursor.getString(0))
        assertTrue("toolCalls 列必须存在（老行为 null）", cursor.isNull(1))
        cursor.close()
        db.close()
    }
}
