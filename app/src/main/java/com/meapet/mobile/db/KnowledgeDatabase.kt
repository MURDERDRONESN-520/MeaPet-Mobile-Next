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

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.meapet.mobile.dataconv.DataFormatRegistry
import com.meapet.mobile.knowledge.CardOrigin
import com.meapet.mobile.knowledge.CardSource
import com.meapet.mobile.knowledge.CardStatus
import com.meapet.mobile.knowledge.DayTone
import com.meapet.mobile.knowledge.KnowledgeCard
import com.meapet.mobile.knowledge.KnowledgeSerialization

/**
 * 知识库一行＝一条**天记录**。与 [KnowledgeCard] 一一对应，外加一列存储形态自己的东西：
 * [events] 是事件列表的 JSON 文本——事件不单独落盘（人裁 2026-11-16：落盘单位＝天，
 * 事件住在天记录里），Room 行内给它一列 JSON 就是这份真值的库形态，不为它养第二张表。
 *
 * `date` 只建索引**不设唯一**：JSON 形态的 `save()` 本就允许同日不同 id 的两条并存
 * （按 id 覆盖），按日唯一只是 `saveForDate` 的行为不是库的约束——把行为铸成约束
 * 会让合法的 `save()` 在库里炸。同日多条时 [KnowledgeDao.rowByDate] 取哪条与
 * JSON 形态的"取头一条"一样不作承诺。
 *
 * `private` 是 Kotlin 关键字，列名照写、属性名让位成 [isPrivate]。
 */
@Entity(
    tableName = "knowledge_cards",
    indices = [Index("date")],
)
data class KnowledgeCardRow(
    @PrimaryKey val id: String,
    val date: String,
    val content: String,
    val summary: String,
    val events: String,
    val source: String,
    val origin: String,
    val status: String,
    val contentHash: String,
    @ColumnInfo(name = "private") val isPrivate: Boolean,
    val updatedAt: Long,
    /** 天基调（预留面，人裁 2026-11-20）：存枚举名，UNKNOWN＝未标注（迁移旧行的落点）。 */
    @ColumnInfo(defaultValue = "UNKNOWN")
    val tone: String = DayTone.UNKNOWN.name,
    /** 当天好感度增减 b（人裁 2026-11-26）：默认 0＝未标注，旧行语义不动。 */
    @ColumnInfo(defaultValue = "0")
    val affection: Int = 0,
    /** 人改痕迹埋点（展示/编辑外壳刀，2026-11-20）：0＝正文没被人改过。 */
    @ColumnInfo(defaultValue = "0")
    val editedAt: Long = 0L,
    /** 正文的人类改前基准（首次人改时记下，此后不动）；空＝没改过。 */
    @ColumnInfo(defaultValue = "")
    val originalContent: String = "",
) {
    fun toCard(): KnowledgeCard = KnowledgeCard(
        id = id,
        date = date,
        content = content,
        summary = summary,
        events = KnowledgeSerialization.decodeEvents(events),
        source = CardSource.valueOf(source),
        origin = CardOrigin.valueOf(origin),
        status = CardStatus.valueOf(status),
        contentHash = contentHash,
        private = isPrivate,
        updatedAt = updatedAt,
        tone = runCatching { DayTone.valueOf(tone) }.getOrDefault(DayTone.UNKNOWN),
        affection = affection,
        editedAt = editedAt,
        originalContent = originalContent,
    )

    companion object {
        fun of(card: KnowledgeCard): KnowledgeCardRow = KnowledgeCardRow(
            id = card.id,
            date = card.date,
            content = card.content,
            summary = card.summary,
            events = KnowledgeSerialization.encodeEvents(card.events),
            source = card.source.name,
            origin = card.origin.name,
            status = card.status.name,
            contentHash = card.contentHash,
            isPrivate = card.private,
            updatedAt = card.updatedAt,
            tone = card.tone.name,
            affection = card.affection,
            editedAt = card.editedAt,
            originalContent = card.originalContent,
        )
    }
}

/**
 * 空日区间：一段连续「今日无事」的日期（闭区间，ISO yyyy-MM-dd）。
 * 空日不再落完整 KnowledgeCard——只在这里记一段，省掉正文/事件/向量一整行。
 * 检索/显示先过这张表；用户补录某日时从区间移除（可能拆成两段）并建真实卡。
 */
@Entity(tableName = "knowledge_idle_ranges")
data class IdleRangeRow(
    @PrimaryKey val startDate: String,
    val endDate: String,
) {
    fun contains(isoDate: String): Boolean = isoDate in startDate..endDate

    companion object {
        /**
         * 从区间中挖掉某日后的剩余段（闭区间）。日不在区间内返回原段；
         * 挖中间返回两段；挖端点返回一段；挖唯一一天返回空。
         */
        fun minusDay(range: IdleRangeRow, isoDate: String): List<IdleRangeRow> {
            if (!range.contains(isoDate)) return listOf(range)
            val start = java.time.LocalDate.parse(range.startDate)
            val day = java.time.LocalDate.parse(isoDate)
            val end = java.time.LocalDate.parse(range.endDate)
            val out = mutableListOf<IdleRangeRow>()
            if (start < day) out += IdleRangeRow(range.startDate, day.minusDays(1).toString())
            if (day < end) out += IdleRangeRow(day.plusDays(1).toString(), range.endDate)
            return out
        }

        /** 把一组日期合并成连续闭区间（已排序去重）。 */
        fun merge(dates: List<String>): List<IdleRangeRow> {
            if (dates.isEmpty()) return emptyList()
            val sorted = dates.distinct().sorted()
            val out = mutableListOf<IdleRangeRow>()
            var start = sorted[0]
            var prev = sorted[0]
            for (d in sorted.drop(1)) {
                if (d == java.time.LocalDate.parse(prev).plusDays(1).toString()) {
                    prev = d
                } else {
                    out += IdleRangeRow(start, prev)
                    start = d; prev = d
                }
            }
            out += IdleRangeRow(start, prev)
            return out
        }
    }
}

/** 迁移标记（key-value，当前只有一条 `migrated`）。 */
@Entity(tableName = "knowledge_meta")
data class KnowledgeMetaRow(
    @PrimaryKey val key: String,
    val value: String,
)

/**
 * 旁挂向量表一行＝**一个事件的嵌入向量**（同库表落位，三选一裁决见
 * rag-embedding-sidecar-probe finished 2026-11-19）。纯派生物（D5 可重算）：
 * 删了不丢内容、随时全量重建，所以不与 knowledge_cards 建外键——天记录被
 * 替换时旧向量成为孤儿也无害（检索按候选事件 id 取，孤儿只在重嵌时剪除）。
 *
 * `dim` 进列（ragflow q_<dim>_vec 同款惯例）：换嵌入模型＝维度换，旧维度的向量
 * 不会冒充新维度的语义；检索侧按 `dim` 与当前模型维度一致才入索引。
 */
@Entity(tableName = "knowledge_vec")
data class KnowledgeVecRow(
    @PrimaryKey
    @ColumnInfo(name = "event_id") val eventId: String,
    val dim: Int,
    val vec: ByteArray,
) {
    override fun equals(other: Any?): Boolean =
        other is KnowledgeVecRow && other.eventId == eventId && other.dim == dim && other.vec.contentEquals(vec)

    override fun hashCode(): Int = eventId.hashCode() * 31 + dim
}

@Dao
interface KnowledgeDao {

    @Query("SELECT * FROM knowledge_cards")
    suspend fun allRows(): List<KnowledgeCardRow>

    @Query("SELECT * FROM knowledge_cards WHERE id = :id")
    suspend fun rowById(id: String): KnowledgeCardRow?

    /** 按日取（日记列表与「补记今天有没有写过」都走它）。 */
    @Query("SELECT * FROM knowledge_cards WHERE date = :date LIMIT 1")
    suspend fun rowByDate(date: String): KnowledgeCardRow?

    /** 按日取不论状态（[saveForDate] 拿"被换下的旧记录"专用）。 */
    @Query("SELECT * FROM knowledge_cards WHERE date = :date LIMIT 1")
    suspend fun rowByDateAny(date: String): KnowledgeCardRow?

    /** 时间主路的过滤窗口：ISO 日期定长，字典序即时间序，BETWEEN 两端都含。 */
    @Query(
        "SELECT * FROM knowledge_cards WHERE status = 'ACTIVE' " +
            "AND date BETWEEN :from AND :to ORDER BY date"
    )
    suspend fun activeRowsInRange(from: String, to: String): List<KnowledgeCardRow>

    // ── 空日区间 ──
    @Query("SELECT * FROM knowledge_idle_ranges ORDER BY startDate")
    suspend fun allIdleRanges(): List<IdleRangeRow>

    @Query("SELECT * FROM knowledge_idle_ranges WHERE startDate <= :date AND endDate >= :date")
    suspend fun idleRangesCovering(date: String): List<IdleRangeRow>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertIdleRanges(rows: List<IdleRangeRow>)

    @Query("DELETE FROM knowledge_idle_ranges WHERE startDate = :startDate")
    suspend fun deleteIdleRange(startDate: String)

    @Query("DELETE FROM knowledge_idle_ranges")
    suspend fun deleteAllIdleRanges()

    @Query("SELECT COUNT(*) FROM knowledge_idle_ranges")
    suspend fun countIdleRanges(): Int

    @Query("SELECT value FROM knowledge_meta WHERE `key` = :key")
    suspend fun metaValue(key: String): String?

    @Query("DELETE FROM knowledge_cards WHERE date = :date")
    suspend fun deleteCardsByDate(date: String): Int

    @Query("SELECT COUNT(*) FROM knowledge_cards")
    suspend fun countAll(): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertRows(rows: List<KnowledgeCardRow>)

    @Query("DELETE FROM knowledge_cards WHERE id = :id")
    suspend fun deleteById(id: String): Int

    @Query("DELETE FROM knowledge_cards")
    suspend fun deleteAllRows()

    /** 命中埋点只动事件列：埋点是检索元数据，不 bump 天记录的 `updatedAt`。 */
    @Query("UPDATE knowledge_cards SET events = :events WHERE id = :id")
    suspend fun updateEvents(id: String, events: String): Int

    @Query("SELECT COUNT(*) FROM knowledge_meta WHERE `key` = 'migrated'")
    suspend fun migrationMarked(): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putMeta(row: KnowledgeMetaRow)

    /** 备份导入用：删一条 meta（清除锚点恢复"从未清除"时）。 */
    @Query("DELETE FROM knowledge_meta WHERE `key` = :key")
    suspend fun deleteMeta(key: String)

    // ── 旁挂向量（dense 腿用；形状见 [KnowledgeVecRow]）────────

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertVecs(rows: List<KnowledgeVecRow>)

    @Query("SELECT * FROM knowledge_vec")
    suspend fun allVecs(): List<KnowledgeVecRow>

    @Query("SELECT * FROM knowledge_vec WHERE event_id = :eventId")
    suspend fun vecById(eventId: String): KnowledgeVecRow?

    @Query("DELETE FROM knowledge_vec WHERE event_id IN (:eventIds)")
    suspend fun deleteVecs(eventIds: List<String>): Int

    @Query("DELETE FROM knowledge_vec")
    suspend fun deleteAllVecs(): Int

    @Query("SELECT COUNT(*) FROM knowledge_vec")
    suspend fun countVecs(): Int
}

@Database(
    entities = [KnowledgeCardRow::class, KnowledgeMetaRow::class, KnowledgeVecRow::class, IdleRangeRow::class],
    version = DataFormatRegistry.ROOM_KNOWLEDGE,
    exportSchema = false,
)
abstract class KnowledgeDatabase : RoomDatabase() {
    abstract fun knowledgeDao(): KnowledgeDao

    companion object {
        const val NAME = "meapet_knowledge.db"

        /**
         * 1→2：旁挂向量表加入同库（sidecar-probe 三选一裁决的落位形状）。
         * 纯加表：不动旧表旧行，加密形态不受影响（迁移跑在 SupportSQLiteDatabase 上，
         * SQLCipher 底座透明）。
         */
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `knowledge_vec` " +
                        "(`event_id` TEXT NOT NULL, `dim` INTEGER NOT NULL, `vec` BLOB NOT NULL, " +
                        "PRIMARY KEY(`event_id`))",
                )
            }
        }

        /**
         * 2→3：天记录加 `tone` 列（affection 预留面，人裁 2026-11-20）。纯加列：
         * NOT NULL 带默认 UNKNOWN＝「未标注」，旧行语义不动；事件侧的 `activity` 不占列，
         * 它住在 events 的 JSON 里，随序列化默认值自然补齐，无迁移可言。
         * `@ColumnInfo(defaultValue)` 与 ALTER 的 DEFAULT 必须成对——Room 开库校验按
         * 声明的 default 比对实际 schema，少一边就是「迁移没正确处理」报错。
         */
        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "ALTER TABLE `knowledge_cards` ADD COLUMN `tone` TEXT NOT NULL " +
                        "DEFAULT '${DayTone.UNKNOWN.name}'",
                )
            }
        }

        /**
         * 3→4：天记录加人改痕迹埋点两列（展示/编辑外壳刀，人裁 2026-11-20）。纯加列：
         * editedAt 默认 0＝没被人改过、originalContent 默认空＝无基准，旧行语义不动
         * （老记录由首次人改经 applyHumanEdit 补基准）。`@ColumnInfo(defaultValue)`
         * 与 ALTER 的 DEFAULT 成对，口径同 [MIGRATION_2_3]。
         */
        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `knowledge_cards` ADD COLUMN `editedAt` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE `knowledge_cards` ADD COLUMN `originalContent` TEXT NOT NULL DEFAULT ''")
            }
        }

        /** 4→5：新增空日区间表（纯加表，不动旧表旧行）。空卡→区间的搬移在代码层首访迁移做。 */
        val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `knowledge_idle_ranges` " +
                        "(`startDate` TEXT NOT NULL, `endDate` TEXT NOT NULL, PRIMARY KEY(`startDate`))",
                )
            }
        }

        /**
         * 5→6：天记录加 `affection` 列（当天好感度增减 b，人裁 2026-11-26）。纯加列：
         * NOT NULL DEFAULT 0＝未标注，旧行 b=0 语义不动（守恒式 a=a₀+Σb 对旧数据自动成立）。
         * `@ColumnInfo(defaultValue)` 与 ALTER 的 DEFAULT 成对，口径同 MIGRATION_2_3。
         */
        val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `knowledge_cards` ADD COLUMN `affection` INTEGER NOT NULL DEFAULT 0")
            }
        }
    }
}
