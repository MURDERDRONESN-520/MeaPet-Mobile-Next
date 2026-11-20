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
            editedAt = card.editedAt,
            originalContent = card.originalContent,
        )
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
 * 替换/软删时旧向量成为孤儿也无害（检索按候选事件 id 取，孤儿只在重嵌时剪除）。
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

    // ── 旁挂向量（dense 腿用；形状见 [KnowledgeVecRow]）────────

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertVecs(rows: List<KnowledgeVecRow>)

    @Query("SELECT * FROM knowledge_vec")
    suspend fun allVecs(): List<KnowledgeVecRow>

    @Query("SELECT * FROM knowledge_vec WHERE event_id = :eventId")
    suspend fun vecById(eventId: String): KnowledgeVecRow?

    @Query("DELETE FROM knowledge_vec WHERE event_id IN (:eventIds)")
    suspend fun deleteVecs(eventIds: List<String>): Int

    @Query("SELECT COUNT(*) FROM knowledge_vec")
    suspend fun countVecs(): Int
}

@Database(
    entities = [KnowledgeCardRow::class, KnowledgeMetaRow::class, KnowledgeVecRow::class],
    version = 4,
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
    }
}
