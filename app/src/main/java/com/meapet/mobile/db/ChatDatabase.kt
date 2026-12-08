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

import androidx.room.Dao
import androidx.room.Database
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RoomDatabase
import com.meapet.mobile.chat.AttachmentRef
import com.meapet.mobile.chat.ChatMessage
import com.meapet.mobile.chat.ChatRole
import com.meapet.mobile.chat.tools.ToolCall
import com.meapet.mobile.dataconv.DataFormatRegistry
import kotlinx.serialization.json.Json
import java.time.Instant
import java.time.YearMonth
import java.time.ZoneId

/**
 * 会话历史一行。与 [ChatMessage] 一一对应，外加两列存储形态自己的东西：
 * - [seq]：**列表序**，不是 rowid——compact 的中段插入要把尾部整体平移，rowid 做不到；
 * - [period]：写入时算好的 `yyyy-MM`，归档翻阅按它查（「片名即索引」的列形态继任）。
 *
 * seq 允许出现空洞（删除不重排，保序即可），也允许与归档行交错——归档是水位
 * `archivedThroughSeq` 之前的行，活动段永远整体在水位之后。
 */
@Entity(
    tableName = "chat_messages",
    indices = [Index("seq"), Index("period")],
)
data class ChatMessageRow(
    @PrimaryKey val id: String,
    val seq: Int,
    val role: String,
    val content: String,
    val ts: Long,
    val period: String,
    val failed: Boolean,
    val injected: Boolean,
    val summary: Boolean,
    val memoryOpsBlock: String?,
    /** 助手消息的思考内容（折叠展示用；nullable，旧行为 null）。 */
    val reasoning: String? = null,
    /** 发送时的 provider/model（会话归属元数据）。 */
    val provider: String? = null,
    val model: String? = null,
    /**
     * 附件引用（attachment-input，6→7）：[AttachmentRef] 序列化成 JSON 存这一列。
     * 解耦的形状——每个附件一条独立 ChatMessage，字段必须随消息一起持久化，
     * 否则重启后 ref 丢失、消息退化成纯文件名文字、图片成孤儿（2026-12-03 修）。
     */
    val attachment: String? = null,
    /**
     * assistant 的工具调用（7→8）：[ToolCall] 列表序列化成 JSON 存这一列。
     * 必须与 tool 消息成对持久化，否则重建请求时 tool 找不到配对 assistant → 400。
     */
    val toolCalls: String? = null,
    /** 同轮正文锚点（source-audit-fixes / MP-S01，8→9）：历史库升级后，无法确认归属的旧行保留 null。 */
    val turnId: String? = null,
    /** 打断保留的半截回复标记（cancel-interrupted-transcript，9→10）：仅 assistant，旧行恒 0。 */
    val interrupted: Boolean = false,
) {
    companion object {
        fun periodOf(ts: Long, zone: ZoneId = ZoneId.systemDefault()): String =
            YearMonth.from(Instant.ofEpochMilli(ts).atZone(zone)).toString()
    }
}

fun ChatMessage.toRow(seq: Int): ChatMessageRow = ChatMessageRow(
    id = id,
    seq = seq,
    role = role.name,
    content = content,
    ts = timestamp,
    period = ChatMessageRow.periodOf(timestamp),
    failed = failed,
    injected = injected,
    summary = summary,
    memoryOpsBlock = memoryOpsBlock,
    reasoning = reasoning,
    provider = provider,
    model = model,
    attachment = attachment?.let { attachmentJson.encodeToString(AttachmentRef.serializer(), it) },
    toolCalls = toolCalls?.let { toolCallsJson.encodeToString(kotlinx.serialization.builtins.ListSerializer(ToolCall.serializer()), it) },
    turnId = turnId,
    interrupted = interrupted,
)

fun ChatMessageRow.toMessage(): ChatMessage = ChatMessage(
    role = ChatRole.valueOf(role),
    content = content,
    memoryOpsBlock = memoryOpsBlock,
    id = id,
    timestamp = ts,
    failed = failed,
    injected = injected,
    summary = summary,
    reasoning = reasoning,
    provider = provider,
    model = model,
    attachment = attachment?.let { raw ->
        runCatching { attachmentJson.decodeFromString(AttachmentRef.serializer(), raw) }.getOrNull()
    },
    toolCalls = toolCalls?.let { raw ->
        runCatching { toolCallsJson.decodeFromString(kotlinx.serialization.builtins.ListSerializer(ToolCall.serializer()), raw) }.getOrNull()
    },
    turnId = turnId,
    interrupted = interrupted,
)

/** 附件引用的 JSON 编解码：只存最小字段，坏数据当作缺席（不连累整条消息加载）。 */
private val attachmentJson = Json { encodeDefaults = true }

/** assistant 工具调用的 JSON 编解码：与附件同口径，坏单元格当缺席。 */
private val toolCallsJson = Json { encodeDefaults = true }

/**
 * 单行状态（id 恒 0）。信封四件套里除消息外的全部：
 * 游标/边界/锚点是信封语义的原样存储，水位是 SQLite 形态才有的归档边界。
 *
 * [contextStart] 存**活跃段内的下标**（与信封同义），不存绝对 seq——
 * 归档推进水位时它跟着减 cut，与 JSON 形态的游标平移同一套算术。
 */
@Entity(tableName = "chat_state")
data class ChatStateRow(
    @PrimaryKey val id: Int = 0,
    val contextStart: Int,
    val compactSummaryId: String?,
    val displayAfterId: String?,
    val archivedThroughSeq: Int,
)

/** 迁移标记（key-value，当前只有一条 `migrated`）。 */
@Entity(tableName = "chat_meta")
data class ChatMetaRow(
    @PrimaryKey val key: String,
    val value: String,
)

/**
 * 请求快照最小集（multi-provider 提案）：每次请求记一条，使 Provider ID 永久在本地成立。
 * 范围止于快照——不做 attempt stream/replay/resume/跨路由恢复。
 */
@Entity(tableName = "request_snapshots", indices = [Index("turnId")])
data class RequestSnapshotRow(
    @PrimaryKey val id: String,
    val turnId: String,
    val provider: String,
    val model: String,
    val effort: String,
    val maxTokens: Int?,
    val systemPrompt: String,
    /** 工具 schema 数组 JSON（不记结果）。 */
    val tools: String,
    val createdAt: Long,
)

/**
 * 请求尝试（对齐 DSH assistant/attempt）：每次请求一条，含成功/失败/取消/超时，
 * **不进模型历史**（deriveMessages 不投影它），只供排错与追溯。
 */
@Entity(tableName = "request_attempts", indices = [Index("turnId")])
data class RequestAttemptRow(
    @PrimaryKey val id: String,
    val turnId: String,
    /** 结果分类：Success / Failure:HTTP_4XX / Failure:NETWORK_TIMEOUT / Cancelled ... */
    val outcome: String,
    val statusCode: Int?,
    val message: String?,
    val elapsedMs: Long,
    val createdAt: Long,
)

/**
 * append-only 会话事件（session-event-sourcing 提案，对齐 DSH `SessionEvent`）。
 * 与 chat_messages 并存：消息历史是 UI 投影，事件日志是模型可见事实的真相源。
 */
@Entity(
    tableName = "session_events",
    indices = [Index("turnId"), Index("seq")],
)
data class SessionEventRow(
    @PrimaryKey val id: String,
    val seq: Long,
    val turnId: String?,
    /** [com.meapet.mobile.chat.pipeline.SessionEventKind] 的 name。 */
    val kind: String,
    val payload: String,
    val provider: String?,
    val model: String?,
    val createdAt: Long,
)

@Dao
interface SessionEventDao {
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(row: SessionEventRow)

    @Query("SELECT * FROM session_events ORDER BY seq ASC")
    suspend fun all(): List<SessionEventRow>

    @Query("SELECT * FROM session_events WHERE turnId = :turnId ORDER BY seq ASC")
    suspend fun forTurn(turnId: String): List<SessionEventRow>

    @Query("SELECT COALESCE(MAX(seq), 0) FROM session_events")
    suspend fun maxSeq(): Long

    @Query("SELECT * FROM session_events WHERE kind = 'REQUEST_HEADER' ORDER BY seq DESC LIMIT 1")
    suspend fun latestRequestHeader(): SessionEventRow?

    /**
     * 整库清空（data-category-clear：聊天数据连带事件日志一并归零，人裁 2026-12-04）。
     *
     * append-only 是**写路**纪律，不是"永不删"——写路照旧只 append；这条是数据管理出口，
     * 事件 payload 里存着每轮消息正文副本，清聊天若不动它，"聊天数据已清除"在盘上就假。
     */
    @Query("DELETE FROM session_events")
    suspend fun deleteAllEvents(): Int
}

@Dao
interface ChatDao {

    @Query("SELECT * FROM chat_messages WHERE seq > :watermark ORDER BY seq ASC")
    suspend fun activeRows(watermark: Int): List<ChatMessageRow>

    @Query("SELECT * FROM chat_messages WHERE seq <= :watermark ORDER BY seq ASC")
    suspend fun archivedRows(watermark: Int): List<ChatMessageRow>

    @Query("SELECT * FROM chat_messages WHERE seq <= :watermark AND period = :period ORDER BY seq ASC")
    suspend fun archivedRowsInPeriod(watermark: Int, period: String): List<ChatMessageRow>

    /**
     * 时间窗取行，**不分水位**（素材采集按日取，窗口跨归档边界是常态）。
     * period 收窄是超集谓词——period 由 [ChatMessageRow.periodOf]（systemDefault）从 ts 算出，
     * 对 ts 单调、写读同源，BETWEEN 两端张到月界也不会漏行；真正卡窗的是 ts 谓词。
     */
    @Query(
        "SELECT * FROM chat_messages WHERE ts >= :fromInclusive AND ts < :toExclusive " +
            "AND period BETWEEN :periodFrom AND :periodTo ORDER BY seq ASC"
    )
    suspend fun rowsBetween(
        fromInclusive: Long,
        toExclusive: Long,
        periodFrom: String,
        periodTo: String,
    ): List<ChatMessageRow>

    @Query("SELECT DISTINCT period FROM chat_messages WHERE seq <= :watermark ORDER BY period DESC")
    suspend fun archivedPeriods(watermark: Int): List<String>

    /** 归档段的删除。只够得着水位之前的行——活跃段的删除走管理器，不该从存储侧绕过。 */
    @Query("DELETE FROM chat_messages WHERE id IN (:ids) AND seq <= :watermark")
    suspend fun deleteByIds(ids: Collection<String>, watermark: Int): Int

    /**
     * 差分写路的中段删除：只够得着水位**之后**的活跃行（归档行不动）。
     * 与 [deleteByIds] 是同一守卫的两个方向，共用一个方法会把两侧语义搅在一起。
     */
    @Query("DELETE FROM chat_messages WHERE id IN (:ids) AND seq > :watermark")
    suspend fun deleteActiveByIds(ids: Collection<String>, watermark: Int): Int

    /** 归档段的改写。只够得着水位之前的行——活跃段的改写走管理器，不该从存储侧绕过。 */
    @Query("UPDATE chat_messages SET content = :content, failed = 0 WHERE id = :id AND seq <= :watermark")
    suspend fun editArchived(id: String, content: String, watermark: Int): Int

    /** 归档段整体清空（data-category-clear）：水位之前的行一次归零。 */
    @Query("DELETE FROM chat_messages WHERE seq <= :watermark")
    suspend fun deleteArchivedAll(watermark: Int): Int

    @Query("SELECT MAX(seq) FROM chat_messages")
    suspend fun maxSeq(): Int?

    @Query("SELECT COUNT(*) FROM chat_messages")
    suspend fun countAll(): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertRows(rows: List<ChatMessageRow>)

    @Query("SELECT * FROM chat_state WHERE id = 0")
    suspend fun state(): ChatStateRow?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertState(row: ChatStateRow)

    @Query("SELECT COUNT(*) FROM chat_meta WHERE `key` = 'migrated'")
    suspend fun migrationMarked(): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putMeta(row: ChatMetaRow)

    /**
     * 中段插入/删除后的尾部平移：把 `fromSeq` 起的活跃行整体挪 [delta] 格。
     * seq 索引非唯一，先挪后插不需要回避撞号。
     */
    @Query("UPDATE chat_messages SET seq = seq + :delta WHERE seq >= :fromSeq AND seq > :watermark")
    suspend fun shiftSeqFrom(fromSeq: Int, delta: Int, watermark: Int): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertSnapshot(row: RequestSnapshotRow)

    @Query("SELECT * FROM request_snapshots WHERE turnId = :turnId ORDER BY createdAt ASC")
    suspend fun snapshotsForTurn(turnId: String): List<RequestSnapshotRow>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAttempt(row: RequestAttemptRow)

    @Query("SELECT * FROM request_attempts WHERE turnId = :turnId ORDER BY createdAt ASC")
    suspend fun attemptsForTurn(turnId: String): List<RequestAttemptRow>

    /** 整库清空（data-category-clear）：请求快照随聊天一并归零。 */
    @Query("DELETE FROM request_snapshots")
    suspend fun deleteAllRequestSnapshots(): Int

    /** 整库清空（data-category-clear）：请求尝试随聊天一并归零。 */
    @Query("DELETE FROM request_attempts")
    suspend fun deleteAllRequestAttempts(): Int
}

@Database(
    entities = [ChatMessageRow::class, ChatStateRow::class, ChatMetaRow::class, RequestSnapshotRow::class, RequestAttemptRow::class, SessionEventRow::class],
    version = DataFormatRegistry.ROOM_CHAT,
    exportSchema = false,
)
abstract class ChatDatabase : RoomDatabase() {
    abstract fun chatDao(): ChatDao
    abstract fun sessionEventDao(): SessionEventDao

    companion object {
        const val NAME = "meapet_chat.db"

        /**
         * 1→2：助手消息加 `reasoning` 列（思考内容折叠展示，人裁 2026-11-29）。
         * 纯加列、nullable 无默认——旧行的思考内容缺席即 null，不动其余列/行。
         */
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `chat_messages` ADD COLUMN `reasoning` TEXT")
            }
        }

        /** 2→3：请求快照最小集表（Provider ID 永久的本地依据）。纯加表。 */
        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `request_snapshots` (" +
                        "`id` TEXT NOT NULL, `turnId` TEXT NOT NULL, `provider` TEXT NOT NULL, " +
                        "`model` TEXT NOT NULL, `effort` TEXT NOT NULL, `maxTokens` INTEGER, " +
                        "`systemPrompt` TEXT NOT NULL, `tools` TEXT NOT NULL, `createdAt` INTEGER NOT NULL, " +
                        "PRIMARY KEY(`id`))"
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_request_snapshots_turnId` ON `request_snapshots` (`turnId`)")
            }
        }

        /** 3→4：消息加 provider/model 归属列（已发消息保留自身模型）。纯加列。 */
        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `chat_messages` ADD COLUMN `provider` TEXT")
                db.execSQL("ALTER TABLE `chat_messages` ADD COLUMN `model` TEXT")
            }
        }

        /** 4→5：请求尝试表（对齐 DSH assistant/attempt，不进模型历史）。纯加表。 */
        val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `request_attempts` (" +
                        "`id` TEXT NOT NULL, `turnId` TEXT NOT NULL, `outcome` TEXT NOT NULL, " +
                        "`statusCode` INTEGER, `message` TEXT, `elapsedMs` INTEGER NOT NULL, " +
                        "`createdAt` INTEGER NOT NULL, PRIMARY KEY(`id`))"
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_request_attempts_turnId` ON `request_attempts` (`turnId`)")
            }
        }

        /** 5→6：append-only 会话事件表（session-event-sourcing，对齐 DSH SessionEvent）。纯加表。 */
        val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `session_events` (" +
                        "`id` TEXT NOT NULL, `seq` INTEGER NOT NULL, `turnId` TEXT, `kind` TEXT NOT NULL, " +
                        "`payload` TEXT NOT NULL, `provider` TEXT, `model` TEXT, `createdAt` INTEGER NOT NULL, " +
                        "PRIMARY KEY(`id`))"
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_session_events_turnId` ON `session_events` (`turnId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_session_events_seq` ON `session_events` (`seq`)")
            }
        }

        /**
         * 6→7：消息加 `attachment` 列（attachment-input 解耦形状，2026-12-03）。
         * 纯加列、nullable——旧行缺席即 null，旧消息自然没有附件。
         */
        val MIGRATION_6_7 = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `chat_messages` ADD COLUMN `attachment` TEXT")
            }
        }

        /**
         * 7→8：消息加 `toolCalls` 列（assistant 的 tool_calls 随消息持久化，修请求 400）。
         * 纯加列、nullable——旧行缺席即 null；旧历史的孤立 tool 消息由启动清理兜底。
         */
        val MIGRATION_7_8 = object : Migration(7, 8) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `chat_messages` ADD COLUMN `toolCalls` TEXT")
            }
        }

        /**
         * 8→9：消息加 `turnId` 列（source-audit-fixes / MP-S01，附件按同轮正文锚点重试）。
         * 纯加列、nullable——旧行归属无法可靠确认，留 null 不猜（selectRetryTurn 会拒）。
         */
        val MIGRATION_8_9 = object : Migration(8, 9) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `chat_messages` ADD COLUMN `turnId` TEXT")
            }
        }

        /**
         * 9→10：消息加 `interrupted` 列（cancel-interrupted-transcript：打断保留的半截回复标记，
         * 对齐 DSH assistant/message 的 interrupted:true）。纯加列、NOT NULL 默认 0——旧行不是打断回复。
         */
        val MIGRATION_9_10 = object : Migration(9, 10) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `chat_messages` ADD COLUMN `interrupted` INTEGER NOT NULL DEFAULT 0")
            }
        }
    }
}
