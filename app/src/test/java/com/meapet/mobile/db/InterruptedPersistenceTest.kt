/*
 * Copyright (c) 2026 FlexiAtom
 * Copyright (c) 2026 MuXue
 *
 * SPDX-License-Identifier: MIT
 *
 * Permission is hereby granted, free of charge, to any person obtaining a copy
 * of this software and associated documentation files (the "Software"), to deal
 * in the Software without restriction, including without limitation the rights
 * to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
 * copies of the Software, and to permit persons to whom the Software is
 * furnished to do so, subject to the following conditions:
 *
 * The above copyright notice and this permission notice shall be included in all
 * copies or substantial portions of the Software.
 *
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
 * IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
 * FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
 * AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
 * LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
 * OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
 * SOFTWARE.
*/

package com.meapet.mobile.db

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import com.meapet.mobile.chat.ChatMessage
import com.meapet.mobile.chat.ChatRole
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * 打断标记随消息持久化（cancel-interrupted-transcript，9→10）。
 *
 * 钉三件事（对齐 DSH assistant/message 的 interrupted:true）：
 * toRow/toMessage 往返保字段；旧行默认不是打断；
 * 9→10 迁移纯加列、NOT NULL 默认 0 且旧行完好。
 */
@RunWith(RobolectricTestRunner::class)
class InterruptedPersistenceTest {

    @Test
    fun `interrupted标记随Room行往返不丢`() {
        val msg = ChatMessage(
            role = ChatRole.assistant, content = "从前有座山，山上有",
            interrupted = true, turnId = "turn-1",
        )

        val restored = msg.toRow(0).toMessage()

        assertTrue(restored.interrupted)
        assertEquals("从前有座山，山上有", restored.content)
        assertEquals("turn-1", restored.turnId)
    }

    @Test
    fun `普通回复往返不带interrupted`() {
        val restored = ChatMessage(role = ChatRole.assistant, content = "完整回复").toRow(0).toMessage()
        assertFalse(restored.interrupted)
    }

    @Test
    fun `迁移9到10加interrupted列且旧行完好`() {
        val config = SupportSQLiteOpenHelper.Configuration.builder(RuntimeEnvironment.getApplication())
            .name("chat_interrupted_migration_test.db")
            .callback(object : SupportSQLiteOpenHelper.Callback(9) {
                override fun onCreate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                    db.execSQL(
                        "CREATE TABLE `chat_messages` (" +
                            "`id` TEXT NOT NULL, `seq` INTEGER NOT NULL, `role` TEXT NOT NULL, " +
                            "`content` TEXT NOT NULL, `ts` INTEGER NOT NULL, `period` TEXT NOT NULL, " +
                            "`failed` INTEGER NOT NULL, `injected` INTEGER NOT NULL, `summary` INTEGER NOT NULL, " +
                            "`memoryOpsBlock` TEXT, `reasoning` TEXT, `provider` TEXT, `model` TEXT, " +
                            "`attachment` TEXT, `toolCalls` TEXT, `turnId` TEXT, PRIMARY KEY(`id`))"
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

        ChatDatabase.MIGRATION_9_10.migrate(db)

        val cursor = db.query("SELECT `content`, `interrupted` FROM `chat_messages` WHERE `id` = 'old-row'")
        assertTrue("旧行必须还在", cursor.moveToFirst())
        assertEquals("迁移前的话", cursor.getString(0))
        assertEquals("旧行不是打断回复（NOT NULL 默认 0）", 0, cursor.getInt(1))
        cursor.close()
        db.close()
    }
}
