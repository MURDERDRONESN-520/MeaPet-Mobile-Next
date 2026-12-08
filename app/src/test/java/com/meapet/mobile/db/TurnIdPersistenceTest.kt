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
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * 同轮 turnId 随消息持久化（source-audit-fixes / MP-S01）。
 *
 * 旧库升级后无法可靠确认归属的附件行留 null，重试侧不猜、不把旧附件当独立 user 发。
 */
@RunWith(RobolectricTestRunner::class)
class TurnIdPersistenceTest {

    @Test
    fun `turnId随Room行往返不丢`() {
        val msg = ChatMessage(role = ChatRole.user, content = "狼和哈士奇.jpg", turnId = "turn-1")
        assertEquals("turn-1", msg.toRow(0).toMessage().turnId)
    }

    @Test
    fun `旧行没有turnId时为null不猜归属`() {
        val row = ChatMessageRow(
            id = "old-1", seq = 0, role = "user", content = "旧附件", ts = 0,
            period = "2026-12", failed = false, injected = false, summary = false,
            memoryOpsBlock = null,
        )
        assertNull(row.toMessage().turnId)
    }

    @Test
    fun `迁移8到9加turnId列且旧行完好`() {
        val config = SupportSQLiteOpenHelper.Configuration.builder(RuntimeEnvironment.getApplication())
            .name("chat_turnid_migration_test.db")
            .callback(object : SupportSQLiteOpenHelper.Callback(8) {
                override fun onCreate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                    db.execSQL(
                        "CREATE TABLE `chat_messages` (" +
                            "`id` TEXT NOT NULL, `seq` INTEGER NOT NULL, `role` TEXT NOT NULL, " +
                            "`content` TEXT NOT NULL, `ts` INTEGER NOT NULL, `period` TEXT NOT NULL, " +
                            "`failed` INTEGER NOT NULL, `injected` INTEGER NOT NULL, `summary` INTEGER NOT NULL, " +
                            "`memoryOpsBlock` TEXT, `reasoning` TEXT, `provider` TEXT, `model` TEXT, " +
                            "`attachment` TEXT, `toolCalls` TEXT, PRIMARY KEY(`id`))"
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
                put("id", "old-row"); put("seq", 0); put("role", "user")
                put("content", "迁移前的话"); put("ts", 0); put("period", "2026-12")
                put("failed", 0); put("injected", 0); put("summary", 0)
            },
        )

        ChatDatabase.MIGRATION_8_9.migrate(db)

        val cursor = db.query("SELECT `content`, `turnId` FROM `chat_messages` WHERE `id` = 'old-row'")
        assertTrue("旧行必须还在", cursor.moveToFirst())
        assertEquals("迁移前的话", cursor.getString(0))
        assertTrue("turnId 列必须存在（老行为 null）", cursor.isNull(1))
        cursor.close()
        db.close()
    }
}
