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

import android.content.Context
import android.util.Log
import androidx.room.Room
import androidx.room.withTransaction
import androidx.sqlite.db.SupportSQLiteOpenHelper
import com.meapet.mobile.chat.ChatMessage
import com.meapet.mobile.chat.ConversationEnvelope
import com.meapet.mobile.chat.ConversationFormat
import com.meapet.mobile.chat.ConversationShards
import com.meapet.mobile.chat.ConversationStore
import com.meapet.mobile.chat.ConversationTooNewException
import com.meapet.mobile.chat.JsonConversationStore
import com.meapet.mobile.chat.LegacyConversationRead
import com.meapet.mobile.security.KeyUnavailableException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.time.YearMonth
import kotlin.jvm.Volatile

/**
 * 会话历史持久化存储（SQLite/Room 形态：`meapet_chat.db` 三表 + 水位归档）。
 *
 * ## 归档即水位
 * JSON 形态的「归档 = 搬进月片文件」在库形态里退化为一条线：`archivedThroughSeq`
 * 之前的行就是归档段，之后是活跃段——行**不挪窝**，`loadEnvelope` 只发水位之后的，
 * 翻阅/删除/改写只认水位之前的。「启动切割」就是推进一次水位。
 *
 * ## 写路是差分不是全量
 * [applyDiffLocked] 每次从事务里**现读现算**（不养内存基线）：与库中活跃段比公共
 * 前缀/后缀，中段删旧插新、尾部平移 seq。库本身即真值，内存怎么漂都写不错。
 *
 * ## 旧 JSON 的迁移
 * 库空且盘上有旧文件时，首访触发一次整体迁移（单事务，见 [ensureMigratedLocked]）。
 * 比应用新或密钥解不开 → 整趟放弃、原文件不动，下次启动再试。
 *
 * ## 加密
 * 开库形态跟盘走（库头优先，与记忆库同一套）：库体在 = 头 16 字节定形态，
 * 口令 blob 只当钥源不当形态信号，读侧不问开关。每次重开连接时现估
 * （[factoryProvider]，加密开关库级转换后按新形态重建）；库不在时按
 * `blob 在 || crypto.enabled` 定建库形态。密钥不在场 →
 * [RefusingOpenHelperFactory]：开库即明确异常，读按空处置、写如实失败。
 *
 * ## 互斥
 * 全部公开读写路都持 [mutex]（方法入口），转换独占窗口 [quiescedForRekey]
 * 用同一把锁——连接关闭不得与在途操作并发。[archivedMonths] 是唯一例外：
 * 非挂起没法等锁，拿不到就吃缓存/按空（转换期间的月列表宁可空一下）。
 *
 * @param factoryProvider 每次开/重开库时现估的开库工厂；null = 明文库
 * @param legacy 迁移读源（旧 JSON 形态的读取与解析都在它那里）
 * @param keyBlobFile 口令 blob 档（钥源；仅用于「库不在时建什么形态」与密态判断）；null = 明文库
 */
class RoomConversationStore(
    private val context: Context,
    scope: CoroutineScope,
    private val factoryProvider: () -> SupportSQLiteOpenHelper.Factory?,
    private val legacy: JsonConversationStore,
    private val keyBlobFile: File?,
    /** 周期线取哪个月。生产用当月；测试要能造出"跨月"的场景而不等一个月。 */
    private val nowMonth: () -> YearMonth = { YearMonth.now() },
    /** 落盘 collector 的调度器。生产走 IO；测试注入 TestDispatcher 才能驱动写时序。 */
    private val writeDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : ConversationStore, com.meapet.mobile.chat.pipeline.SessionEventStore {

    companion object {
        private const val TAG = "RoomConvStore"
        private const val META_MIGRATED = "migrated"
    }

    private val mutex = Mutex()

    /**
     * 连接可拆可重建（加密开关库级转换时关掉重开）。取用点全部在 [mutex] 内；
     * close 后由 [openDatabase] 按盘上形态（库头）重建。
     */
    @Volatile
    private var db: ChatDatabase? = null

    private val dao: ChatDao
        get() = openDatabase().chatDao()

    private fun openDatabase(): ChatDatabase =
        db ?: Room.databaseBuilder(context, ChatDatabase::class.java, ChatDatabase.NAME)
            .addMigrations(ChatDatabase.MIGRATION_1_2, ChatDatabase.MIGRATION_2_3, ChatDatabase.MIGRATION_3_4, ChatDatabase.MIGRATION_4_5, ChatDatabase.MIGRATION_5_6, ChatDatabase.MIGRATION_6_7, ChatDatabase.MIGRATION_7_8, ChatDatabase.MIGRATION_8_9, ChatDatabase.MIGRATION_9_10)
            .apply { factoryProvider()?.let { openHelperFactory(it) } }
            .build()
            .also { db = it }

    /**
     * 库级转换独占窗口（[com.meapet.mobile.security.DbRekeyGate] 的实现侧）：
     * 拿互斥 → 关连接 → block 独占跑文件手术 → 返回；期间一切读写被挡在锁外，
     * 之后的首次访问按新形态重建连接。
     */
    suspend fun quiescedForRekey(block: suspend () -> Unit) = mutex.withLock {
        db?.close()
        db = null
        block()
    }

    /** 只做缓存加速，正确性不依赖它：写路每次从事务里现读。 */
    @Volatile
    private var cachedWatermark = 0

    @Volatile
    private var cachedPeriods: List<YearMonth>? = null

    /** 迁移只在进程内做一次盘查；Refused 不置位，下次启动再试。 */
    private var migratedDone = false

    /** 待落盘信号流。replay=1 + DROP_OLDEST = 天然 conflate；写的内容永远取最新信封。 */
    private val pending = MutableSharedFlow<Unit>(
        replay = 1,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )

    /** 最近一次记录的信封；writer 只写它（与 JSON 形态同一套防倒灌设计）。 */
    @Volatile
    private var latestEnvelope: ConversationEnvelope? = null

    private val persistJob = scope.launch(writeDispatcher) {
        pending.collect {
            writeLatest()
        }
    }

    // ── 读路 ──────────────────────────────────────────

    override suspend fun loadEnvelope(): ConversationEnvelope {
        return try {
            mutex.withLock {
                ensureMigratedLocked()
                rollArchiveLocked()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // 打不开就按空信封处置，库原样留着：毁库不可逆，空信封下次还能再来
            Log.e(TAG, "Chat DB unreadable; returning empty envelope (data preserved)", e)
            ConversationEnvelope(messages = emptyList())
        }
    }

    /**
     * 启动时把「比本月更早、且在压缩边界/游标之前」的活跃行推进水位。
     * 判据与 JSON 形态共用 [ConversationShards.archiveCut]——切多少条的规矩只有一份。
     */
    private suspend fun rollArchiveLocked(): ConversationEnvelope {
        val state = dao.state()
        val watermark = state?.archivedThroughSeq ?: 0
        val messages = dao.activeRows(watermark).map { it.toMessage() }
        val envelope = ConversationEnvelope(
            messages = messages,
            contextStart = state?.contextStart ?: 0,
            compactSummaryId = state?.compactSummaryId,
            displayAfterId = state?.displayAfterId,
        )
        cachedWatermark = watermark
        if (messages.isEmpty()) return envelope
        val boundaryIndex = envelope.compactSummaryId?.let { id ->
            messages.indexOfFirst { it.id == id }.takeIf { it >= 0 }
        } ?: messages.size
        val cut = ConversationShards.archiveCut(messages, nowMonth(), boundaryIndex, envelope.contextStart)
        if (cut <= 0) return envelope

        val newWatermark = watermark + cut
        dao.upsertState(
            (state ?: ChatStateRow(
                contextStart = 0,
                compactSummaryId = null,
                displayAfterId = null,
                archivedThroughSeq = 0,
            )).copy(
                archivedThroughSeq = newWatermark,
                contextStart = (envelope.contextStart - cut).coerceAtLeast(0),
            )
        )
        cachedWatermark = newWatermark
        cachedPeriods = null
        Log.i(TAG, "Archived $cut older messages (watermark=$newWatermark); active now ${messages.size - cut}")
        return envelope.copy(
            messages = messages.drop(cut),
            contextStart = (envelope.contextStart - cut).coerceAtLeast(0),
        )
    }

    override suspend fun loadArchived(month: YearMonth): ConversationEnvelope? {
        return try {
            mutex.withLock {
                val rows = dao.archivedRowsInPeriod(currentWatermark(), month.toString())
                // 没有行的月份就是 null（与 JSON 形态「片不在」同义），空信封会把"不存在"和"存在但空"搅混
                if (rows.isEmpty()) null else ConversationEnvelope(messages = rows.map { it.toMessage() })
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Archived month $month is not readable", e)
            null
        }
    }

    override suspend fun loadArchivedPool(): List<ChatMessage> {
        return try {
            mutex.withLock {
                dao.archivedRows(currentWatermark()).map { it.toMessage() }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Archived pool is not readable", e)
            emptyList()
        }
    }

    /** 索引窗查：period 两端用写侧同一个 [ChatMessageRow.periodOf] 算，收窄不漏行（见 DAO 注）。 */
    override suspend fun messagesBetween(fromInclusive: Long, toExclusive: Long): List<ChatMessage> {
        return try {
            mutex.withLock {
                dao.rowsBetween(
                    fromInclusive = fromInclusive,
                    toExclusive = toExclusive,
                    periodFrom = ChatMessageRow.periodOf(fromInclusive),
                    periodTo = ChatMessageRow.periodOf(toExclusive - 1),
                ).map { it.toMessage() }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Messages between $fromInclusive..$toExclusive are not readable", e)
            emptyList()
        }
    }

    /**
     * 归档段的时间段（月份），从新到旧。**非挂起**（调用链在主线程起步）：
     * 先吃缓存；没缓存且库里有归档行时才短暂阻塞查一次（包在 IO 调度器上），
     * 锁被占（转换独占进行中）就吃缓存/按空。库打不开按空处理——与 JSON
     * 形态「列不出片就当没有」同一口径。
     */
    override fun archivedMonths(): List<YearMonth> {
        cachedPeriods?.let { return it }
        if (cachedWatermark == 0) return emptyList()
        // 非挂起没法等锁：宁可这轮空一下，也不阻塞主线程干等转换
        if (!mutex.tryLock()) return cachedPeriods ?: emptyList()
        try {
            val periods = runCatching {
                runBlocking {
                    withContext(Dispatchers.IO) { dao.archivedPeriods(cachedWatermark) }
                }.mapNotNull { runCatching { YearMonth.parse(it) }.getOrNull() }
            }.getOrNull() ?: return emptyList()
            cachedPeriods = periods
            return periods
        } finally {
            mutex.unlock()
        }
    }

    // ── 写路 ──────────────────────────────────────────

    override fun persistAsync(snapshot: ConversationEnvelope) {
        record(snapshot)
        // scope 已取消时 collector 不在，emit 会静默丢弃——至少告警暴露问题
        if (!persistJob.isActive) {
            Log.w(TAG, "Persist collector inactive (scope cancelled?); dropping snapshot of ${snapshot.messages.size} messages")
            return
        }
        pending.tryEmit(Unit)
    }

    /** 只记录「最新信封」，不请求落盘。写路只有 [writeLatest] 一条。 */
    fun record(snapshot: ConversationEnvelope) {
        latestEnvelope = snapshot
    }

    /** 记一条请求快照（最小集：provider/model/effort/maxTokens/systemPrompt/tools，关联 turnId）。 */
    override suspend fun recordRequestSnapshot(snapshot: com.meapet.mobile.chat.RequestSnapshot) = withContext(Dispatchers.IO) {
        ensureMigratedLocked()
        openDatabase().chatDao().insertSnapshot(RequestSnapshotRow(
            id = java.util.UUID.randomUUID().toString(),
            turnId = snapshot.turnId,
            provider = snapshot.provider,
            model = snapshot.model,
            effort = snapshot.effort,
            maxTokens = snapshot.maxTokens,
            systemPrompt = snapshot.systemPrompt,
            tools = snapshot.tools,
            createdAt = System.currentTimeMillis(),
        ))
    }

    /** 记一条请求尝试（对齐 DSH assistant/attempt，不进模型历史）。 */
    suspend fun recordRequestAttempt(
        turnId: String,
        outcome: String,
        statusCode: Int?,
        message: String?,
        elapsedMs: Long,
    ) = withContext(Dispatchers.IO) {
        ensureMigratedLocked()
        openDatabase().chatDao().insertAttempt(RequestAttemptRow(
            id = java.util.UUID.randomUUID().toString(),
            turnId = turnId,
            outcome = outcome,
            statusCode = statusCode,
            message = message?.take(200),
            elapsedMs = elapsedMs,
            createdAt = System.currentTimeMillis(),
        ))
    }

    override suspend fun persist(snapshot: ConversationEnvelope) {
        record(snapshot)
        writeLatest()
    }

    private suspend fun writeLatest() {
        mutex.withLock {
            val snapshot = latestEnvelope ?: return@withLock
            try {
                ensureMigratedLocked()
                applyDiffLocked(snapshot)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Failed to persist conversation to DB", e)
            }
        }
    }

    /**
     * 差分写：库中活跃段与目标信封比公共前缀/后缀，中段删旧插新、尾部平移。
     * 全程一个事务；水位原样保留（归档行不动）。游标/边界/锚点每次全量写状态行——
     * 它们是三个标量，不值得再做差分。
     *
     * 比较键是 `(id, content, failed)` 而不是裸 id：管理器有**同 id 改写**两条路
     * （[com.meapet.mobile.chat.ConversationManager.replaceContent] 修改重发、
     * [com.meapet.mobile.chat.ConversationManager.markFailed] 失败标记），
     * 只看 id 会把这类改写静默吞掉。其余字段（时间戳/角色/区块）创建后不再变。
     */
    private suspend fun applyDiffLocked(target: ConversationEnvelope) {
        openDatabase().withTransaction {
            val state = dao.state()
            val watermark = state?.archivedThroughSeq ?: 0
            val currentRows = dao.activeRows(watermark)
            val currentKeys = currentRows.map { StoreKey(it.id, it.content, it.failed, it.turnId, it.interrupted) }
            val targetKeys = target.messages.map { StoreKey(it.id, it.content, it.failed, it.turnId, it.interrupted) }

            var p = 0
            val prefixLimit = minOf(currentKeys.size, targetKeys.size)
            while (p < prefixLimit && currentKeys[p] == targetKeys[p]) p++
            var s = 0
            val suffixLimit = prefixLimit - p
            while (s < suffixLimit && currentKeys[currentKeys.size - 1 - s] == targetKeys[targetKeys.size - 1 - s]) s++

            val removedMid = currentRows.subList(p, currentRows.size - s).map { it.id }
            val addedMid = target.messages.subList(p, target.messages.size - s)
            val delta = addedMid.size - removedMid.size

            if (removedMid.isNotEmpty()) dao.deleteActiveByIds(removedMid, watermark)
            if (delta != 0) {
                dao.shiftSeqFrom(watermark + 1 + p + removedMid.size, delta, watermark)
            }
            if (addedMid.isNotEmpty()) {
                dao.insertRows(addedMid.mapIndexed { i, m -> m.toRow(watermark + 1 + p + i) })
            }
            dao.upsertState(
                ChatStateRow(
                    contextStart = target.contextStart.coerceIn(0, target.messages.size),
                    compactSummaryId = target.compactSummaryId,
                    displayAfterId = target.displayAfterId,
                    archivedThroughSeq = watermark,
                )
            )
        }
    }

    // ── 归档段的删改 ──────────────────────────────────

    override suspend fun removeFromShards(ids: Set<String>): Int {
        if (ids.isEmpty()) return 0
        return try {
            val removed = mutex.withLock {
                openDatabase().withTransaction {
                    dao.deleteByIds(ids, currentWatermark())
                }
            }
            if (removed > 0) cachedPeriods = null
            removed
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Failed to delete archived messages", e)
            0
        }
    }

    override suspend fun editInShard(id: String, content: String): Boolean {
        return try {
            mutex.withLock {
                openDatabase().withTransaction {
                    dao.editArchived(id, content, currentWatermark())
                }
            } > 0
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Failed to edit archived message", e)
            false
        }
    }

    /**
     * 归档段整体清空（data-category-clear）。库形态的「归档」就是水位这条线，
     * 所以清空 = 删掉水位之前的行 **并把水位归零**——只删行不动线，剩余活跃行的
     * seq 仍在水位之上，后续差分写会按旧水位把它们当归档段漏掉。
     */
    override suspend fun clearArchivedShards(): Int {
        return try {
            mutex.withLock {
                openDatabase().withTransaction {
                    val watermark = currentWatermark()
                    if (watermark == 0) 0 else {
                        val removed = dao.deleteArchivedAll(watermark)
                        val state = dao.state()
                        dao.upsertState(
                            ChatStateRow(
                                contextStart = state?.contextStart ?: 0,
                                compactSummaryId = state?.compactSummaryId,
                                displayAfterId = state?.displayAfterId,
                                archivedThroughSeq = 0,
                            )
                        )
                        cachedWatermark = 0
                        removed
                    }
                }
            }.also { if (it > 0) cachedPeriods = null }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Failed to clear archived messages", e)
            0
        }
    }

    /**
     * 清空会话诊断数据（data-category-clear：聊天数据连带事件日志一并归零，人裁 2026-12-04）。
     *
     * 三张表随聊天归零：`session_events`（payload 存着每轮消息正文副本——清聊天不动它，
     * 「已清除」在盘上就假）、`request_snapshots` / `request_attempts`（每轮请求的诊断副本）。
     * 新一轮照旧 append；append-only 是写路纪律，不是「永不删」。
     */
    suspend fun clearAllSessionLogs(): Int {
        return try {
            mutex.withLock {
                openDatabase().withTransaction {
                    val events = openDatabase().sessionEventDao().deleteAllEvents()
                    dao.deleteAllRequestSnapshots()
                    dao.deleteAllRequestAttempts()
                    events
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Failed to clear session logs", e)
            0
        }
    }

    // ── 导入导出与密态判断 ────────────────────────────

    override fun parseSnapshot(text: String): List<ChatMessage>? = try {
        ConversationFormat.read(text).envelope.messages
    } catch (e: com.meapet.mobile.dataconv.DataConversionException) {
        // 转换失败（含比应用新）不是"包解不动"：不许洗成 null（那会被归为普通导入失败），
        // 如实外抛交 BackupImporter 挂 cause，UI 按异常形态分类弹窗
        throw e
    } catch (e: Exception) {
        Log.w(TAG, "Import payload not parseable as conversation: ${e.javaClass.simpleName}")
        null
    }

    /**
     * 生成式导出：活跃段信封按当前版本序列化（归档段与 JSON 形态一样不进导出包）。
     * 库里一条都没有返回 null；库打不开（密钥档/损坏）如实抛错。
     */
    override suspend fun exportText(): String? {
        return try {
            mutex.withLock {
                if (dao.countAll() == 0) return@withLock null
                val state = dao.state()
                val watermark = state?.archivedThroughSeq ?: 0
                ConversationFormat.write(
                    ConversationEnvelope(
                        messages = dao.activeRows(watermark).map { it.toMessage() },
                        contextStart = state?.contextStart ?: 0,
                        compactSummaryId = state?.compactSummaryId,
                        displayAfterId = state?.displayAfterId,
                    )
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            throw KeyUnavailableException("会话库打不开，无法导出：${e.message ?: e.javaClass.simpleName}")
        }
    }

    /** 盘上是否密态的钥匙可寻判据：口令 blob 在。密态库必有 blob（钥源），明库无——keyMissing 判据用。 */
    override fun hasCipherStoredData(): Boolean = keyBlobFile?.isFile == true

    // ── 迁移 ──────────────────────────────────────────

    /**
     * 库空且盘上有旧 JSON 时做一次整体迁移。必须持有 [mutex]。
     * 与记忆库同一套守卫：标记在 / 库里有行 → 不再迁；读源 Refused（密钥档或
     * 转换失败，读源自报）→ 原文件不动、下次再试。
     *
     * seq 布局：归档行 1..A、活跃行 A+1..A+M，水位=A——归档/活跃的相对次序原样保留。
     * 单事务：四张表（消息、状态、标记）要么全进要么全不进；事务提交后才把旧文件
     * 改名 `.migrated.bak`（尽力而为，失败只留文件在原地，库里的 countAll 守着不会重复迁）。
     */
    private suspend fun ensureMigratedLocked() {
        if (migratedDone) return
        if (dao.migrationMarked() > 0 || dao.countAll() > 0) {
            migratedDone = true
            return
        }
        when (val read = legacy.readForMigration()) {
            is LegacyConversationRead.Refused -> {
                Log.w(TAG, "Legacy conversation not safe to migrate (newer than build or key unavailable); files kept untouched")
            }
            is LegacyConversationRead.Ready -> {
                val archived = read.shards.flatMap { it.second }
                val active = read.active.messages
                if (archived.isEmpty() && active.isEmpty()) return
                openDatabase().withTransaction {
                    dao.insertRows((archived + active).mapIndexed { i, m -> m.toRow(i + 1) })
                    dao.upsertState(
                        ChatStateRow(
                            contextStart = read.active.contextStart.coerceIn(0, active.size),
                            compactSummaryId = read.active.compactSummaryId,
                            displayAfterId = read.active.displayAfterId,
                            archivedThroughSeq = archived.size,
                        )
                    )
                    dao.putMeta(ChatMetaRow(META_MIGRATED, java.time.Instant.now().toString()))
                }
                migratedDone = true
                cachedWatermark = archived.size
                cachedPeriods = null
                renameLegacyFilesAfterMigration(read)
                Log.i(TAG, "Migrated legacy JSON into DB: ${archived.size} archived + ${active.size} active messages")
            }
        }
    }

    /** 旧 JSON 已完整入库后的留档改名（尽力而为；失败不回滚库）。 */
    private fun renameLegacyFilesAfterMigration(read: LegacyConversationRead.Ready) {
        try {
            val dir = legacy.shardDir
            val activeFile = File(dir, ConversationShards.ACTIVE_NAME)
            if (activeFile.isFile) renameToBackup(activeFile)
            read.shards.forEach { (month, _) ->
                val shard = File(dir, ConversationShards.shardName(month))
                if (shard.isFile) renameToBackup(shard)
            }
        } catch (e: Exception) {
            Log.w(TAG, "Legacy rename after migration failed; files kept in place", e)
        }
    }

    private fun renameToBackup(file: File) {
        val bak = File(requireNotNull(file.parentFile), file.name + ".migrated.bak")
        if (bak.exists() && !bak.delete()) {
            Log.w(TAG, "Stale backup ${bak.name} could not be removed; original kept in place")
            return
        }
        if (!file.renameTo(bak)) {
            Log.w(TAG, "Legacy file kept in place (rename to ${bak.name} failed): ${file.name}")
        }
    }

    // ── SessionEventStore（session-event-sourcing：append-only 事件日志）──

    private val eventDao: SessionEventDao get() = openDatabase().sessionEventDao()

    override suspend fun append(event: com.meapet.mobile.chat.pipeline.SessionEvent) = withContext(Dispatchers.IO) {
        eventDao.insert(SessionEventRow(
            id = event.id,
            seq = event.seq,
            turnId = event.turnId,
            kind = event.kind.name,
            payload = event.payload,
            provider = event.provider,
            model = event.model,
            createdAt = event.createdAt,
        ))
    }

    override suspend fun eventsForTurn(turnId: String): List<com.meapet.mobile.chat.pipeline.SessionEvent> =
        eventDao.forTurn(turnId).map { it.toEvent() }

    override suspend fun allEvents(): List<com.meapet.mobile.chat.pipeline.SessionEvent> =
        eventDao.all().map { it.toEvent() }

    override suspend fun latestRequestHeader(): com.meapet.mobile.chat.pipeline.SessionEvent? =
        eventDao.latestRequestHeader()?.toEvent()

    override suspend fun nextSeq(): Long = eventDao.maxSeq() + 1

    private fun SessionEventRow.toEvent() = com.meapet.mobile.chat.pipeline.SessionEvent(
        id = id, seq = seq, turnId = turnId,
        kind = runCatching { com.meapet.mobile.chat.pipeline.SessionEventKind.valueOf(kind) }
            .getOrDefault(com.meapet.mobile.chat.pipeline.SessionEventKind.ATTEMPT),
        payload = payload, provider = provider, model = model, createdAt = createdAt,
    )

    private suspend fun currentWatermark(): Int = dao.state()?.archivedThroughSeq ?: 0

    /** 差分比较键：id + 会后被同 id 改写的两个字段（正文、失败标记）。 */
    private data class StoreKey(val id: String, val content: String, val failed: Boolean, val turnId: String?, val interrupted: Boolean)
}
