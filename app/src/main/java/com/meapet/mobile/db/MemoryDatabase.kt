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
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RoomDatabase
import com.meapet.mobile.dataconv.DataFormatRegistry
import com.meapet.mobile.memory.MemoryItem
import com.meapet.mobile.memory.MemoryType

/**
 * 记忆一行。与 [MemoryItem] 一一对应，外加一列存储形态自己的东西：
 * [keywords] 是检索词列表的换行分隔文本——模型给的检索词是「用户聊相关话题时
 * 会说出口的词」，本身不含换行，分隔可靠；不需要为它养第二张表。
 *
 * 没有会话库那种 `seq`：记忆没有列表序语义，查阅一律按重要性/创建时间排。
 */
@Entity(tableName = "memories")
data class MemoryRow(
    @PrimaryKey val id: String,
    val content: String,
    val type: String,
    val importance: Float,
    val createdAt: Long,
    val lastAccessedAt: Long,
    val accessCount: Int,
    val sourceMessageId: String?,
    val keywords: String,
) {
    fun toItem(): MemoryItem = MemoryItem(
        id = id,
        content = content,
        type = MemoryType.valueOf(type),
        importance = importance,
        createdAt = createdAt,
        lastAccessedAt = lastAccessedAt,
        accessCount = accessCount,
        sourceMessageId = sourceMessageId,
        keywords = keywords.lines().filter { it.isNotBlank() },
    )

    companion object {
        fun of(item: MemoryItem): MemoryRow = MemoryRow(
            id = item.id,
            content = item.content,
            type = item.type.name,
            importance = item.importance,
            createdAt = item.createdAt,
            lastAccessedAt = item.lastAccessedAt,
            accessCount = item.accessCount,
            sourceMessageId = item.sourceMessageId,
            keywords = item.keywords.joinToString("\n"),
        )
    }
}

/** 迁移标记（key-value，当前只有一条 `migrated`）。 */
@Entity(tableName = "memory_meta")
data class MemoryMetaRow(
    @PrimaryKey val key: String,
    val value: String,
)

@Dao
interface MemoryDao {

    @Query("SELECT * FROM memories")
    suspend fun allRows(): List<MemoryRow>

    @Query("SELECT * FROM memories WHERE id = :id")
    suspend fun rowById(id: String): MemoryRow?

    @Query("SELECT COUNT(*) FROM memories")
    suspend fun countAll(): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertRows(rows: List<MemoryRow>)

    @Query("DELETE FROM memories WHERE id IN (:ids)")
    suspend fun deleteByIds(ids: Collection<String>): Int

    @Query("DELETE FROM memories")
    suspend fun deleteAllRows()

    /**
     * 容量淘汰：可淘汰类型（SHORT_TERM/LONG_TERM）里只保「重要性 × 访问次数」最高的
     * [keepCount] 条，其余整句删掉。事实/特质（FACTUAL/CORE_TRAIT）不在候选池，永不自动淘汰。
     * keepCount ≥ 现有可淘汰条数时一句都删不掉（子查询圈走全体），调用方不必先数一遍。
     */
    @Query(
        """DELETE FROM memories WHERE `type` IN ('SHORT_TERM','LONG_TERM') AND id NOT IN (
            SELECT id FROM memories WHERE `type` IN ('SHORT_TERM','LONG_TERM')
            ORDER BY importance * accessCount DESC LIMIT :keepCount)"""
    )
    suspend fun evictBeyond(keepCount: Int): Int

    /** 访问记账（LRU 权重）：找不到的 id 静默跳过，@return 实际更新条数。 */
    @Query("UPDATE memories SET accessCount = accessCount + 1, lastAccessedAt = :now WHERE id IN (:ids)")
    suspend fun markAccessed(ids: Collection<String>, now: Long): Int

    @Query("SELECT COUNT(*) FROM memory_meta WHERE `key` = 'migrated'")
    suspend fun migrationMarked(): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putMeta(row: MemoryMetaRow)
}

@Database(
    entities = [MemoryRow::class, MemoryMetaRow::class],
    version = DataFormatRegistry.ROOM_MEMORY,
    exportSchema = false,
)
abstract class MemoryDatabase : RoomDatabase() {
    abstract fun memoryDao(): MemoryDao

    companion object {
        const val NAME = "meapet_memory.db"
    }
}
