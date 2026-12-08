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
import android.util.Log
import androidx.room.Room
import androidx.room.withTransaction
import androidx.sqlite.db.SupportSQLiteOpenHelper
import com.meapet.mobile.knowledge.CardStatus
import com.meapet.mobile.knowledge.KnowledgeCard
import com.meapet.mobile.knowledge.KnowledgeRepository
import com.meapet.mobile.knowledge.KnowledgeSerialization
import com.meapet.mobile.knowledge.KnowledgeStore
import com.meapet.mobile.knowledge.LegacyKnowledgeRead
import com.meapet.mobile.security.KeyUnavailableException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.time.Instant

/**
 * 知识库持久化存储（SQLite/Room 形态：`meapet_knowledge.db` 两表）。
 *
 * ## 写路是语句级不是全量
 * JSON 形态每存一条就全量重写整份知识文件；这里每笔变更是单条 INSERT/UPDATE/DELETE，
 * 批量变更包在一个事务里一次落盘。读路整表取回——一年 365 条天记录的量级，不亏。
 *
 * ## 不做淘汰
 * 知识库的既定裁定：自动删用户的历史事件不是容量问题该背的债，没有 maxItems；
 * 删除是覆写不是状态（`DISCARDED` 已摘除，人裁 2026-11-21），行数只随天数走。
 *
 * ## 旧 JSON 的迁移
 * 库空且盘上有旧文件时，首访触发一次整体迁移（单事务，见 [ensureMigrated]）。
 * 密钥解不开 → 整趟放弃、原文件不动，下次启动再试。
 *
 * ## 加密
 * 开库形态跟盘走（库头优先，与记忆库同一套）：库体在 = 头 16 字节定形态，
 * 口令 blob 只当钥源不当形态信号，读侧不问开关。每次重开连接时现估
 * （[factoryProvider]，加密开关库级转换后按新形态重建）；库不在时按
 * `blob 在 || crypto.enabled` 定建库形态。密钥不在场 →
 * [RefusingOpenHelperFactory]：开库即明确异常，读按空处置、写如实失败。
 *
 * ## 互斥
 * 全部公开读写路都持 [mutex]（读写 helper 内），转换独占窗口 [quiescedForRekey]
 * 用同一把锁——连接关闭不得与在途操作并发。
 *
 * @param factoryProvider 每次开/重开库时现估的开库工厂；null = 明文库
 * @param legacy 迁移读源（旧 JSON 形态的读取、损坏处置与留档改名都在它那里）
 * @param keyBlobFile 口令 blob 档（钥源；仅用于「库不在时建什么形态」与密态判断）；null = 明文库
 */
class RoomKnowledgeStore(
    private val context: Context,
    private val factoryProvider: () -> SupportSQLiteOpenHelper.Factory?,
    private val legacy: KnowledgeRepository,
    private val keyBlobFile: File?,
) : KnowledgeStore {

    companion object {
        private const val TAG = "RoomKnlStore"
        private const val META_MIGRATED = "migrated"
        /** 空卡→区间的一次性迁移标记（独立于 JSON→DB 迁移：老库已有卡也要跑）。 */
        private const val META_IDLE_MIGRATED = "idle_ranges_migrated"
        /** 残留清理标记：区间已建立后，清掉补记又塞回来的空卡（一次性）。 */
        private const val META_IDLE_RESIDUE_CLEANED = "idle_residue_cleaned"
        /** 数据管理清除锚点（data-category-clear）：最近一次 clearAll 发生在哪一天。 */
        private const val META_CLEARED = "data_cleared_on"
    }

    private val mutex = Mutex()

    /**
     * 连接可拆可重建（加密开关库级转换时关掉重开）。取用点全部在 [mutex] 内；
     * close 后由 [openDatabase] 按盘上形态（库头）重建。
     */
    @Volatile
    private var db: KnowledgeDatabase? = null

    private val dao: KnowledgeDao
        get() = openDatabase().knowledgeDao()

    private fun openDatabase(): KnowledgeDatabase =
        db ?: Room.databaseBuilder(context, KnowledgeDatabase::class.java, KnowledgeDatabase.NAME)
            .addMigrations(
                KnowledgeDatabase.MIGRATION_1_2,
                KnowledgeDatabase.MIGRATION_2_3,
                KnowledgeDatabase.MIGRATION_3_4,
                KnowledgeDatabase.MIGRATION_4_5,
                KnowledgeDatabase.MIGRATION_5_6,
            )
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

    /** 迁移只在进程内做一次盘查；Refused 不置位，下次启动再试。 */
    private var migratedDone = false

    // ── 读路 ──────────────────────────────────────────

    /**
     * 空日卡一旦有区间标记，就以区间为唯一真值：即使迁移删除失败残留了空卡，
     * 也不能让它们再冒出来（否则区间展开的虚拟卡 + 残留空卡会翻倍）。
     */
    private suspend fun List<KnowledgeCard>.excludingIdleCoveredByRanges(): List<KnowledgeCard> {
        val ranges = dao.allIdleRanges()
        if (ranges.isEmpty()) return this
        return filter { card ->
            !(com.meapet.mobile.diary.DiaryBackfill.isIdle(card) &&
                ranges.any { it.contains(card.date) })
        }
    }

    override suspend fun retrievable(): List<KnowledgeCard> = read("retrievable", emptyList()) {
        dao.allRows().map { it.toCard() }
            .filter { it.status == CardStatus.ACTIVE }
            .excludingIdleCoveredByRanges()
    }

    override suspend fun all(): List<KnowledgeCard> = read("all", emptyList()) {
        dao.allRows().map { it.toCard() }
    }

    override suspend fun findById(id: String): KnowledgeCard? = read("findById", null) {
        dao.rowById(id)?.toCard()
    }

    override suspend fun byDate(isoDate: String): KnowledgeCard? = read("byDate", null) {
        dao.rowByDate(isoDate)?.toCard()
    }

    override suspend fun inDateRange(fromInclusive: String, toInclusive: String): List<KnowledgeCard> =
        read("inDateRange", emptyList()) {
            dao.activeRowsInRange(fromInclusive, toInclusive).map { it.toCard() }
        }

    // ── 写路 ──────────────────────────────────────────

    override suspend fun save(card: KnowledgeCard) {
        write("save") { dao.upsertRows(listOf(KnowledgeCardRow.of(card))) }
    }

    /** 按日整条替换：先取不论状态的旧行（JSON 形态只换头一条，按 id 删保持同一语义）。 */
    override suspend fun saveForDate(card: KnowledgeCard): KnowledgeCard? {
        // 补记写入的空卡若落在已建立区间里，就不落盘——区间才是这天的真值。
        // 否则补记（后台自动跑，不受 UI 编辑约束）会往已迁移的区间重新塞空卡，
        // 造成"区间 + 残留空卡"双份（真机踩过：迁移后又冒出 131 张空卡）。
        var previous: KnowledgeCard? = null
        var skip = false
        write("saveForDate") {
            if (com.meapet.mobile.diary.DiaryBackfill.isIdle(card) &&
                dao.idleRangesCovering(card.date).isNotEmpty()
            ) {
                skip = true
                Log.i(TAG, "saveForDate skipped idle ${card.date} (covered by idle range)")
                return@write
            }
            val prevRow = dao.rowByDateAny(card.date)
            previous = prevRow?.toCard()
            if (prevRow != null) dao.deleteById(prevRow.id)
            dao.upsertRows(listOf(KnowledgeCardRow.of(card)))
        }
        return if (skip) null else previous
    }

    /**
     * 命中埋点落事件上：全表扫出含该事件的行，重编事件列整列回写。
     * 找不到的 id 静默跳过；不动天记录的 `updatedAt`。
     */
    override suspend fun touchEventHit(eventId: String, nowMs: Long) {
        write("touchEventHit") {
            val hitRow = dao.allRows().firstOrNull { row ->
                KnowledgeSerialization.decodeEvents(row.events).any { it.id == eventId }
            } ?: return@write
            val updated = KnowledgeSerialization.decodeEvents(hitRow.events).map { e ->
                if (e.id == eventId) e.copy(lastHitAt = nowMs, hitCount = e.hitCount + 1) else e
            }
            dao.updateEvents(hitRow.id, KnowledgeSerialization.encodeEvents(updated))
        }
    }

    /**
     * 导入用（决策③）：先校验后替换——解码在碰库之前，解不动返回 null 且什么都没动；
     * 校验通过后单事务整替换，替换前内容整份交出供回滚。
     * 库打不开（密钥档等）如实抛，现状未动。
     */
    override suspend fun replaceWith(text: String): List<KnowledgeCard>? = mutex.withLock {
        val incoming = try {
            KnowledgeSerialization.decode(text)
        } catch (e: CancellationException) {
            throw e
        } catch (e: com.meapet.mobile.dataconv.DataConversionException) {
            // 转换失败不是"包解不动"：不许洗成 null（那会被归为普通导入失败），
            // 如实外抛交 BackupImporter 挂 cause，UI 按异常形态分类弹窗
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Import payload not parseable as knowledge: ${e.javaClass.simpleName}")
            return@withLock null
        }
        ensureMigrated()
        return@withLock try {
            openDatabase().withTransaction {
                val previous = dao.allRows().map { it.toCard() }
                dao.deleteAllRows()
                dao.upsertRows(incoming.map { KnowledgeCardRow.of(it) })
                previous
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            throw KeyUnavailableException("知识库打不开，无法导入：${e.message ?: e.javaClass.simpleName}")
        }
    }

    /**
     * 回滚用：把 [replaceWith] 交还原样装回（单事务整替换）。失败如实抛——
     * 回滚静默失败会让人以为已还原，比导入失败更糟。
     */
    override suspend fun restoreAll(items: List<KnowledgeCard>) = mutex.withLock {
        openDatabase().withTransaction {
            dao.deleteAllRows()
            dao.upsertRows(items.map { KnowledgeCardRow.of(it) })
        }
    }

    /**
     * 数据管理用（data-category-clear）：天记录与空日区间一次归零。
     *
     * 先跑 `ensureMigrated`：还没迁进库的旧 JSON 也是「这类数据」，清空必须先把它并进来
     * 再删（连同旧档退役），否则清完下次首访又把它捞回来。迁完置 migrated/idle 标记——
     * 清空的库是**已被确认过的空库**，不是"还没盘查过"，否则旧档残留会复活。
     * 派生向量不在这里动：那张表的写口归 [RoomEventVectorIndex]（含它的内存缓存），
     * 调用侧清完正身要一并清索引，只删表会让缓存里的旧向量继续冒充现值。
     */
    override suspend fun clearAll(): Int = mutex.withLock {
        try {
            ensureMigrated()
            openDatabase().withTransaction {
                val n = dao.countAll()
                dao.deleteAllRows()
                dao.deleteAllIdleRanges()
                val stamp = java.time.Instant.now().toString()
                dao.putMeta(KnowledgeMetaRow(META_MIGRATED, stamp))
                dao.putMeta(KnowledgeMetaRow(META_IDLE_MIGRATED, stamp))
                // 清除锚点（真机实测 2026-12-05）：没有它，补记把空库误认成全新安装引导，
                // 从最早素材日把刚清除的日记重新生成回来（12-03 那条还真发了 API 请求）。
                dao.putMeta(KnowledgeMetaRow(META_CLEARED, java.time.LocalDate.now().toString()))
                idleCompactDoneThisProcess = true
                Log.i(TAG, "Knowledge cleared: $n day records")
                n
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Failed to clear knowledge DB (data untouched)", e)
            0
        }
    }

    override suspend fun clearedOn(): java.time.LocalDate? = read("clearedOn", null) {
        dao.metaValue(META_CLEARED)?.let { runCatching { java.time.LocalDate.parse(it) }.getOrNull() }
    }

    /** 备份导入用：写清除锚点（null=删 meta 行，恢复"从未清除"）。 */
    override suspend fun setClearedOn(day: java.time.LocalDate?) = write("setClearedOn") {
        if (day == null) dao.deleteMeta(META_CLEARED)
        else dao.putMeta(KnowledgeMetaRow(META_CLEARED, day.toString()))
    }

    /** 启动预热：提前触发同一套「首访迁移」。库打不开只报错，不毁库。 */
    override suspend fun loadFromDisk() {
        mutex.withLock {
            try {
                ensureMigrated()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Knowledge DB warm-up failed (data preserved)", e)
            }
        }
    }

    // ── 导入导出与密态判断 ────────────────────────────

    /**
     * 生成式导出（决策②）：从库里现算当前版本明文 JSON，不回读盘上文件字节。
     * 库里一条都没有返回 null；库打不开（密钥档/损坏）如实抛错。
     */
    override suspend fun exportText(): String? = mutex.withLock {
        try {
            ensureMigrated()
            val rows = dao.allRows()
            if (rows.isEmpty()) null else KnowledgeSerialization.encode(rows.map { it.toCard() })
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            throw KeyUnavailableException("知识库打不开，无法导出：${e.message ?: e.javaClass.simpleName}")
        }
    }

    /** 盘上是否密态的钥匙可寻判据：口令 blob 在。密态库必有 blob（钥源），明库无——keyMissing 判据用。 */
    override fun hasCipherStoredData(): Boolean = keyBlobFile?.isFile == true

    /**
     * 旁挂向量表的操作口（[com.meapet.mobile.knowledge.embedding.EventVectorIndex] 的 Room 底座）。
     * 走同一把 [mutex]——连接重建窗口（[quiescedForRekey]）不得与在途向量操作并发，
     * 与读写路同一套纪律；向量是纯派生物，打不开按如实失败处置，不按空答。
     */
    suspend fun <R> vecAccess(block: suspend (KnowledgeDao) -> R): R = mutex.withLock {
        block(openDatabase().knowledgeDao())
    }

    // ── 迁移与统一错误口径 ────────────────────────────

    /**
     * 库空且盘上有旧 JSON 时做一次整体迁移。与记忆库同一套守卫：
     * 标记在 / 库里有行 → 不再迁；读源 Refused（密钥档）→ 原文件不动、下次再试；
     * 旧档没内容 → 不标也不改名（下次启动的盘查很便宜）。必须先于一切读写调用。
     */
    /**
     * 库空且盘上有旧 JSON 时做一次整体迁移。与记忆库同一套守卫：
     * 标记在 / 库里有行 → 不再迁；读源 Refused（密钥档或转换失败，读源自报）→
     * 原文件不动、下次再试；旧档没内容 → 不标也不改名（下次启动的盘查很便宜）。
     * 必须先于一切读写调用。
     */
    private suspend fun ensureMigrated() {
        if (migratedDone) return
        // 空卡→区间迁移独立于 JSON→DB 迁移：老库已有卡也要跑一次（一次性标记）
        compactIdleCardsIntoRanges()
        if (dao.migrationMarked() > 0 || dao.countAll() > 0) {
            migratedDone = true
            return
        }
        when (val read = legacy.readForMigration()) {
            is LegacyKnowledgeRead.Refused -> {
                Log.w(TAG, "Legacy knowledge not safe to migrate (key unavailable); file kept untouched")
            }
            is LegacyKnowledgeRead.Ready -> {
                if (read.items.isEmpty()) return
                openDatabase().withTransaction {
                    dao.upsertRows(read.items.map { KnowledgeCardRow.of(it) })
                    dao.putMeta(KnowledgeMetaRow(META_MIGRATED, Instant.now().toString()))
                }
                migratedDone = true
                legacy.retireLegacyFile()
                Log.i(TAG, "Migrated legacy JSON into DB: ${read.items.size} knowledge day records")
            }
        }
    }

    /**
     * 一次性把已有的「今日无事」完整卡折成区间标记并删卡（真省存储）。
     * 连续日期合并成一段；人改过的（editedAt>0）不算空卡，保留。
     * 标记独立置位——即使 JSON→DB 迁移早跑过，老库这次也会执行。
     */
    /** 进程内只扫一次。区间表一旦建立就是真值，不再重扫（重扫会把已物化的日子又算回去）。 */
    private var idleCompactDoneThisProcess = false

    private suspend fun compactIdleCardsIntoRanges() {
        if (idleCompactDoneThisProcess) return
        // meta 已置位 = 区间表已建立，不再重折（否则重启会把补录物化的日子又折回区间）；
        // 但要做一次残留清理：补记可能在迁移后往区间里塞了空卡（真机踩过 131 张）。
        if (dao.metaValue(META_IDLE_MIGRATED) != null) {
            purgeIdleResidueOnce()
            idleCompactDoneThisProcess = true
            return
        }
        val idleDates = dao.allRows()
            .filter { com.meapet.mobile.diary.DiaryBackfill.isIdle(it.toCard()) }
            .map { it.date }
        val ranges = IdleRangeRow.merge(idleDates)
        if (ranges.isEmpty()) {
            // 没有空卡：进程内置位即可（冷启动再扫一次，能捡回上次没删净的残留）
            idleCompactDoneThisProcess = true
            return
        }
        val database = openDatabase()
        val localDao = database.knowledgeDao()
        var deleted = 0
        database.withTransaction {
            localDao.upsertIdleRanges(ranges)
            // 逐条删并记录实际删除数——之前 meta 写了但卡没删，这里必须确认返回值
            idleDates.forEach { deleted += localDao.deleteCardsByDate(it) }
            localDao.putMeta(KnowledgeMetaRow(META_IDLE_MIGRATED, Instant.now().toString()))
        }
        idleCompactDoneThisProcess = true
        Log.i(TAG, "Compacted ${idleDates.size} idle cards into ${ranges.size} ranges; deleted=$deleted rows")
        // 首次折区间后也清理一次残留（补记可能与迁移并发塞入空卡）
        purgeIdleResidueOnce()
    }

    /**
     * 一次性清理：删掉被区间覆盖的空卡残留（区间已是这些日子的真值）。
     * 用独立 meta 标记，只跑一次；不重新折区间——已物化的卡（editedAt>0）不受影响。
     */
    private suspend fun purgeIdleResidueOnce() {
        if (dao.metaValue(META_IDLE_RESIDUE_CLEANED) != null) return
        val ranges = dao.allIdleRanges()
        if (ranges.isEmpty()) return
        val residue = dao.allRows().filter { row ->
            val card = row.toCard()
            com.meapet.mobile.diary.DiaryBackfill.isIdle(card) &&
                ranges.any { it.contains(card.date) }
        }
        val database = openDatabase()
        val localDao = database.knowledgeDao()
        var deleted = 0
        database.withTransaction {
            residue.forEach { deleted += localDao.deleteById(it.id) }
            localDao.putMeta(KnowledgeMetaRow(META_IDLE_RESIDUE_CLEANED, Instant.now().toString()))
        }
        if (deleted > 0) Log.i(TAG, "Purged $deleted idle-card residue covered by ranges")
    }

    // ── 空日区间（生产侧；JSON 基座无此表，UI 降级到 isIdle 判定）──

    /** 当前所有空日区间（闭区间，ISO 日期）。 */
    suspend fun idleRanges(): List<Pair<String, String>> = read("idleRanges", emptyList()) {
        dao.allIdleRanges().map { it.startDate to it.endDate }
    }

    /** 某日是否落在空日区间（先过这张轻量表，再决定是否读/建卡）。 */
    suspend fun isIdleRange(isoDate: String): Boolean = read("isIdleRange", false) {
        dao.idleRangesCovering(isoDate).isNotEmpty()
    }

    /**
     * DEBUG 用：用 Room 活连接直读区间/卡真实状态并打日志。
     * 外部 pull .db 文件读不到 WAL 里的最新提交，历史验证因此产生"UI 两段 vs 库里一段"的矛盾——
     * 这里走 dao（活连接，WAL 正确应用）才是 app 看到的真值。仅调试期调用，之后可删。
     */
    suspend fun dumpDebugState(tag: String) = read("dumpDebugState", Unit) {
        val ranges = dao.allIdleRanges()
        val cards = dao.allRows().map { it.toCard() }
        val idle = cards.filter { com.meapet.mobile.diary.DiaryBackfill.isIdle(it) }
        Log.i("IdleRangeDump", "[$tag] ranges=${ranges.size}: ${ranges.map { "${it.startDate}..${it.endDate}" }}")
        Log.i("IdleRangeDump", "[$tag] cards=${cards.size} idle=${idle.size} meta=${dao.metaValue(META_IDLE_MIGRATED)}/${dao.metaValue(META_IDLE_RESIDUE_CLEANED)}")
        // 关键日期：11-20（最近补录的那天）
        Log.i("IdleRangeDump", "[$tag] 2026-11-20: coveredByRange=${ranges.any { it.contains("2026-11-20") }} cards=${cards.filter { it.date == "2026-11-20" }.map { "editedAt=${it.editedAt},content=${it.content.take(12)}" }}")
        Unit
    }

    /**
     * 用户补录某日：从区间表移除该日（必要时拆两段）并建真实卡。
     * @return true 表示确有区间被拆/删（供 UI 判断是否需要刷新合并行）。
     */
    suspend fun materializeIdleDay(card: com.meapet.mobile.knowledge.KnowledgeCard): Boolean =
        mutex.withLock {
            var changed = false
            try {
                dao.idleRangesCovering(card.date).forEach { range ->
                    dao.deleteIdleRange(range.startDate)
                    changed = true
                    // 拆段：挖掉补录那日，剩余段写回（纯函数 minusDay，与迁移共用判据）
                    dao.upsertIdleRanges(IdleRangeRow.minusDay(range, card.date))
                }
                dao.upsertRows(listOf(com.meapet.mobile.db.KnowledgeCardRow.of(card)))
                changed
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // 已在锁内：不能调 save()（会再拿 mutex 死锁），直接 upsert 兜底
                Log.e(TAG, "materializeIdleDay range surgery failed; card still saved", e)
                dao.upsertRows(listOf(com.meapet.mobile.db.KnowledgeCardRow.of(card)))
                changed
            }
        }

    /** 读路统一口径：库打不开按空处置、库原样留着——毁库不可逆，空答下次还能再来。互斥在这里（调用侧不再拿锁）。 */
    private suspend fun <T> read(label: String, fallback: T, block: suspend () -> T): T =
        mutex.withLock {
            try {
                ensureMigrated()
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Knowledge DB unreadable for $label; answering empty (data preserved)", e)
                fallback
            }
        }

    /** 写路统一口径：整块一个事务；失败只记日志不外抛（库原样留着），与 JSON 形态的落盘口径一致。互斥同 [read]。 */
    private suspend fun write(label: String, block: suspend () -> Unit) {
        mutex.withLock {
            try {
                ensureMigrated()
                openDatabase().withTransaction { block() }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Failed to $label in knowledge DB (write skipped, data preserved)", e)
            }
        }
    }
}
