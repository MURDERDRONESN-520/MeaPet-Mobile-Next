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

import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RoomDatabase
import com.meapet.mobile.dataconv.DataFormatRegistry
import com.meapet.mobile.notes.NoteItem

/**
 * 记事本一行（notes-todo）。与 [NoteItem] 一一对应：
 * - [kind] = BOOLEAN / FILL（创建时二选一）；
 * - [done] 仅 BOOLEAN 有效、[filled] 仅 FILL 有效；
 * - [remindAt] 可空 = 不提醒，请求时比对它决定是否注入 prompt。
 */
@Entity(tableName = "notes", indices = [Index("createdAt"), Index("remindAt")])
data class NoteRow(
    @PrimaryKey val id: String,
    val content: String,
    val kind: String,
    val done: Boolean,
    val filled: String?,
    val remindAt: Long?,
    val promptInjectedAt: Long?,
    val createdAt: Long,
    val category: String?,
) {
    fun toItem(): NoteItem = NoteItem(
        id = id, content = content, kind = NoteItem.Kind.valueOf(kind),
        done = done, filled = filled, remindAt = remindAt,
        promptInjectedAt = promptInjectedAt,
        createdAt = createdAt, category = category,
    )

    companion object {
        fun of(item: NoteItem): NoteRow = NoteRow(
            id = item.id, content = item.content, kind = item.kind.name,
            done = item.done, filled = item.filled, remindAt = item.remindAt,
            promptInjectedAt = item.promptInjectedAt,
            createdAt = item.createdAt, category = item.category,
        )
    }
}

@Dao
interface NoteDao {
    @Query("SELECT * FROM notes ORDER BY createdAt ASC")
    suspend fun allRows(): List<NoteRow>

    @Query("SELECT * FROM notes WHERE id = :id")
    suspend fun rowById(id: String): NoteRow?

    @Query("SELECT COUNT(*) FROM notes WHERE id = :id")
    suspend fun countById(id: String): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(row: NoteRow)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertRows(rows: List<NoteRow>)

    @Query("DELETE FROM notes")
    suspend fun deleteAllRows()

    @Query("SELECT COUNT(*) FROM notes")
    suspend fun countAll(): Int

    @Query("DELETE FROM notes WHERE id = :id")
    suspend fun deleteById(id: String)

    @Query("SELECT * FROM notes WHERE (remindAt IS NOT NULL AND remindAt BETWEEN :from AND :to) OR (createdAt BETWEEN :from AND :to)")
    suspend fun rowsInRange(from: Long, to: Long): List<NoteRow>

    @Query("SELECT * FROM notes WHERE category = :category")
    suspend fun rowsByCategory(category: String): List<NoteRow>
}

@Database(entities = [NoteRow::class], version = DataFormatRegistry.ROOM_NOTES, exportSchema = false)
abstract class NoteDatabase : RoomDatabase() {
    abstract fun noteDao(): NoteDao

    companion object {
        const val NAME = "meapet_notes.db"
    }
}
