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

import android.content.Context
import androidx.room.Room
import androidx.room.withTransaction
import androidx.sqlite.db.SupportSQLiteOpenHelper
import com.meapet.mobile.notes.NoteItem
import com.meapet.mobile.notes.NoteStore

/**
 * [NoteStore] 的 Room 实现：独立库 meapet_notes.db（不动 MemoryStore/会话库）。
 *
 * @param factoryProvider 开库工厂；null = 明文库（与 RoomConversationStore 同口径，生产由加密开关注入）。
 */
class RoomNoteStore(
    context: Context,
    factoryProvider: () -> SupportSQLiteOpenHelper.Factory?,
) : NoteStore {
    private val db: NoteDatabase = Room.databaseBuilder(context, NoteDatabase::class.java, NoteDatabase.NAME)
        .apply { factoryProvider()?.let { openHelperFactory(it) } }
        .build()

    private val dao get() = db.noteDao()

    override suspend fun write(note: NoteItem): NoteItem {
        require(note.content.isNotBlank()) { "内容必填" }
        val saved = if (note.id.isBlank()) note.copy(id = NoteItem.newId()) else note
        if (note.id.isNotBlank()) require(dao.countById(saved.id) > 0) { "写已有必须指定已存在的 id：${note.id}" }
        dao.upsert(NoteRow.of(saved))
        return saved
    }

    override suspend fun get(id: String): NoteItem? = dao.rowById(id)?.toItem()

    override suspend fun all(): List<NoteItem> = dao.allRows().map { it.toItem() }

    override suspend fun delete(id: String) = dao.deleteById(id)

    override suspend fun clearAll(): Int = db.withTransaction {
        val n = dao.countAll()
        dao.deleteAllRows()
        n
    }

    override suspend fun search(query: String): List<NoteItem> {
        val notes = all()
        val docs = notes.map { it.id to listOfNotNull(it.content, it.filled, it.category).joinToString(" ") }
        return com.meapet.mobile.knowledge.TextSearch.search(docs, query).map { notes[it.index] }
    }

    override suspend fun inRange(from: Long, to: Long): List<NoteItem> = dao.rowsInRange(from, to).map { it.toItem() }

    override suspend fun byCategory(category: String): List<NoteItem> = dao.rowsByCategory(category).map { it.toItem() }

    override suspend fun exportText(): String? {
        val rows = dao.allRows()
        return if (rows.isEmpty()) null else com.meapet.mobile.notes.NoteSerialization.encode(rows.map { it.toItem() })
    }

    override suspend fun replaceWith(text: String): List<NoteItem>? {
        val items = try {
            com.meapet.mobile.notes.NoteSerialization.decode(text)
        } catch (e: Exception) {
            return null // 解不动：原样不动，交调用方按"不可解析"处置
        }
        return db.withTransaction {
            val previous = dao.allRows().map { it.toItem() }
            dao.deleteAllRows()
            dao.upsertRows(items.map { NoteRow.of(it) })
            previous
        }
    }

    override suspend fun restoreAll(items: List<NoteItem>) = db.withTransaction {
        dao.deleteAllRows()
        dao.upsertRows(items.map { NoteRow.of(it) })
    }
}
