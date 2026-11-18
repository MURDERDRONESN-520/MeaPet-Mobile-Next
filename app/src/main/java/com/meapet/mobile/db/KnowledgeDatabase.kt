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
import com.meapet.mobile.knowledge.CardOrigin
import com.meapet.mobile.knowledge.CardSource
import com.meapet.mobile.knowledge.CardStatus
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
        )
    }
}

/** 迁移标记（key-value，当前只有一条 `migrated`）。 */
@Entity(tableName = "knowledge_meta")
data class KnowledgeMetaRow(
    @PrimaryKey val key: String,
    val value: String,
)

@Dao
interface KnowledgeDao {

    @Query("SELECT * FROM knowledge_cards")
    suspend fun allRows(): List<KnowledgeCardRow>

    @Query("SELECT * FROM knowledge_cards WHERE id = :id")
    suspend fun rowById(id: String): KnowledgeCardRow?

    /** 按日取（日记列表与「补记今天有没有写过」都走它）：废掉的不算存在。 */
    @Query("SELECT * FROM knowledge_cards WHERE date = :date AND status != 'DISCARDED' LIMIT 1")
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

    @Query("SELECT COUNT(*) FROM knowledge_cards")
    suspend fun countAll(): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertRows(rows: List<KnowledgeCardRow>)

    @Query("DELETE FROM knowledge_cards WHERE id = :id")
    suspend fun deleteById(id: String): Int

    @Query("DELETE FROM knowledge_cards")
    suspend fun deleteAllRows()

    /** 软删除：只改状态不删行——历史保留是知识库的既定裁定，没有淘汰。 */
    @Query("UPDATE knowledge_cards SET status = :status WHERE id = :id")
    suspend fun updateStatus(id: String, status: String): Int

    /** 命中埋点只动事件列：埋点是检索元数据，不 bump 天记录的 `updatedAt`。 */
    @Query("UPDATE knowledge_cards SET events = :events WHERE id = :id")
    suspend fun updateEvents(id: String, events: String): Int

    @Query("SELECT COUNT(*) FROM knowledge_meta WHERE `key` = 'migrated'")
    suspend fun migrationMarked(): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putMeta(row: KnowledgeMetaRow)
}

@Database(
    entities = [KnowledgeCardRow::class, KnowledgeMetaRow::class],
    version = 1,
    exportSchema = false,
)
abstract class KnowledgeDatabase : RoomDatabase() {
    abstract fun knowledgeDao(): KnowledgeDao

    companion object {
        const val NAME = "meapet_knowledge.db"
    }
}
