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
import com.meapet.mobile.memory.LegacyMemoryRead
import com.meapet.mobile.memory.MemoryItem
import com.meapet.mobile.memory.MemoryRepository
import com.meapet.mobile.memory.MemorySerialization
import com.meapet.mobile.memory.MemoryStats
import com.meapet.mobile.memory.MemoryStore
import com.meapet.mobile.memory.MemoryType
import com.meapet.mobile.security.KeyUnavailableException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.time.Instant
import kotlin.math.max

/**
 * 记忆持久化存储（SQLite/Room 形态：`meapet_memory.db` 两表）。
 *
 * ## 写路是语句级不是全量
 * JSON 形态每存一条就全量重写整份记忆文件；这里每笔变更是单条 INSERT/UPDATE/DELETE，
 * 批量变更包在一个事务里一次落盘。读路整表取回后在内存里排序筛选——记忆总量有
 * [maxItems] 封顶（事实/特质除外），语义与 JSON 形态完全同一套，规模有界所以不亏。
 *
 * ## 旧 JSON 的迁移
 * 库空且盘上有旧文件时，首访触发一次整体迁移（单事务，见 [ensureMigrated]）。
 * 密钥解不开 → 整趟放弃、原文件不动，下次启动再试。
 *
 * ## 加密
 * 开库形态跟盘走（库头优先）：库体在 = 头 16 字节定形态（明文魔数即明态），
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
 * @param maxItems 可淘汰类型（SHORT_TERM/LONG_TERM）的容量上限，超限自动淘汰
 */
class RoomMemoryStore(
    private val context: Context,
    private val factoryProvider: () -> SupportSQLiteOpenHelper.Factory?,
    private val legacy: MemoryRepository,
    private val keyBlobFile: File?,
    private val maxItems: Int = 500,
) : MemoryStore {

    companion object {
        private const val TAG = "RoomMemStore"
        private const val META_MIGRATED = "migrated"

        private fun isPermanent(item: MemoryItem) =
            item.type == MemoryType.FACTUAL || item.type == MemoryType.CORE_TRAIT
    }

    private val mutex = Mutex()

    /**
     * 连接可拆可重建（加密开关库级转换时关掉重开）。取用点全部在 [mutex] 内；
     * close 后由 [openDatabase] 按盘上形态（库头）重建。
     */
    @Volatile
    private var db: MemoryDatabase? = null

    private val dao: MemoryDao
        get() = openDatabase().memoryDao()

    private fun openDatabase(): MemoryDatabase =
        db ?: Room.databaseBuilder(context, MemoryDatabase::class.java, MemoryDatabase.NAME)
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

    // ── 写路 ──────────────────────────────────────────

    override suspend fun save(item: MemoryItem): MemoryItem {
        write("save") {
            dao.upsertRows(listOf(MemoryRow.of(item)))
            dao.evictBeyond(maxItems)
        }
        return item
    }

    override suspend fun saveAll(items: List<MemoryItem>) {
        if (items.isEmpty()) return
        write("saveAll") {
            dao.upsertRows(items.map { MemoryRow.of(it) })
            dao.evictBeyond(maxItems)
        }
    }

    override suspend fun applyChanges(upserts: List<MemoryItem>, deleteIds: Collection<String>) {
        if (upserts.isEmpty() && deleteIds.isEmpty()) return
        write("applyChanges") {
            if (upserts.isNotEmpty()) dao.upsertRows(upserts.map { MemoryRow.of(it) })
            if (deleteIds.isNotEmpty()) dao.deleteByIds(deleteIds)
            dao.evictBeyond(maxItems)
        }
    }

    override suspend fun markAccessed(ids: Collection<String>) {
        if (ids.isEmpty()) return
        write("markAccessed") { dao.markAccessed(ids, System.currentTimeMillis()) }
    }

    override suspend fun delete(id: String) {
        write("delete") { dao.deleteByIds(listOf(id)) }
    }

    override suspend fun deleteAll(ids: Collection<String>) {
        if (ids.isEmpty()) return
        write("deleteAll") { dao.deleteByIds(ids) }
    }

    override suspend fun clear() {
        write("clear") { dao.deleteAllRows() }
    }

    override suspend fun trimCache() {
        write("trimCache") { dao.evictBeyond(max(100, maxItems / 3)) }
    }

    /**
     * 导入用（决策③）：先校验后替换——解码在碰库之前，解不动返回 null 且什么都没动；
     * 校验通过后单事务整替换（读旧 → 清 → 装新 → 容量），替换前内容整份交出供回滚。
     * 库打不开（密钥档等）如实抛，现状未动。
     */
    override suspend fun replaceWith(text: String): List<MemoryItem>? = mutex.withLock {
        val items = try {
            MemorySerialization.decode(text)
        } catch (e: CancellationException) {
            throw e
        } catch (e: com.meapet.mobile.dataconv.DataConversionException) {
            // 转换失败不是"包解不动"：不许洗成 null（那会被归为普通导入失败），
            // 如实外抛交 BackupImporter 挂 cause，UI 按异常形态分类弹窗
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Import payload not parseable as memories: ${e.javaClass.simpleName}")
            return@withLock null
        }
        ensureMigrated()
        return@withLock try {
            openDatabase().withTransaction {
                val previous = dao.allRows().map { it.toItem() }
                dao.deleteAllRows()
                dao.upsertRows(items.map { MemoryRow.of(it) })
                dao.evictBeyond(maxItems)
                previous
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            throw KeyUnavailableException("记忆库打不开，无法导入：${e.message ?: e.javaClass.simpleName}")
        }
    }

    /**
     * 回滚用：把 [replaceWith] 交还原样装回（单事务整替换）。失败如实抛——
     * 回滚静默失败会让人以为已还原，比导入失败更糟；调用方（BackupImporter 的
     * runRollback）会接住并把真实原因挂进回执。
     */
    override suspend fun restoreAll(items: List<MemoryItem>) = mutex.withLock {
        openDatabase().withTransaction {
            dao.deleteAllRows()
            dao.upsertRows(items.map { MemoryRow.of(it) })
        }
    }

    // ── 读路 ──────────────────────────────────────────

    override suspend fun findById(id: String): MemoryItem? = read("findById", null) {
        dao.rowById(id)?.toItem()
    }

    override suspend fun getAll(): List<MemoryItem> = read("getAll", emptyList()) {
        dao.allRows().map { it.toItem() }.sortedByDescending { it.importance }
    }

    override suspend fun getByType(type: MemoryType): List<MemoryItem> = read("getByType", emptyList()) {
        dao.allRows().map { it.toItem() }
            .filter { it.type == type }
            .sortedByDescending { it.importance }
    }

    /**
     * 事实（FACTUAL）+ 特质（CORE_TRAIT），供每轮注入 system prompt。
     * 超过 [maxCount] 按重要性取前 N（只影响注入，存储与「查看记忆」界面仍是全量）；
     * 返回按 [MemoryItem.createdAt] 升序——注入内容越稳定，prefix cache 越容易命中。
     */
    override suspend fun getPersonaFacts(maxCount: Int): List<MemoryItem> = read("getPersonaFacts", emptyList()) {
        val all = dao.allRows().map { it.toItem() }.filter { isPermanent(it) }
        val kept = if (all.size <= maxCount) all else {
            Log.d(TAG, "Persona facts capped: ${all.size} -> $maxCount for injection")
            all.sortedByDescending { it.importance }.take(maxCount)
        }
        kept.sortedBy { it.createdAt }
    }

    override suspend fun search(query: String): List<MemoryItem> = read("search", emptyList()) {
        val q = query.lowercase()
        dao.allRows().map { it.toItem() }
            .filter {
                it.content.lowercase().contains(q) ||
                    it.keywords.any { kw -> kw.lowercase().contains(q) }
            }
            .sortedByDescending { it.importance }
    }

    /** 相关回忆：只匹配 [MemoryItem.keywords]，纯读不产生副作用（记账归 [markAccessed]）。 */
    override suspend fun getRelevant(userInput: String, maxCount: Int): List<MemoryItem> =
        read("getRelevant", emptyList()) {
            val input = userInput.lowercase()
            dao.allRows().map { it.toItem() }
                .filter { it.type == MemoryType.SHORT_TERM || it.type == MemoryType.LONG_TERM }
                .mapNotNull { item ->
                    if (item.keywords.isEmpty()) return@mapNotNull null
                    val matched = item.keywords.count { kw -> kw.isNotBlank() && input.contains(kw.lowercase()) }
                    if (matched == 0) return@mapNotNull null
                    item to (matched.toFloat() / item.keywords.size * item.importance)
                }
                .sortedByDescending { it.second }
                .take(maxCount)
                .map { it.first }
        }

    override suspend fun getStats(): MemoryStats = read("getStats", MemoryStats()) {
        val items = dao.allRows().map { it.toItem() }
        MemoryStats(
            totalCount = items.size,
            shortTermCount = items.count { it.type == MemoryType.SHORT_TERM },
            longTermCount = items.count { it.type == MemoryType.LONG_TERM },
            coreTraitsCount = items.count { it.type == MemoryType.CORE_TRAIT },
            factualsCount = items.count { it.type == MemoryType.FACTUAL },
            averageImportance = items.map { it.importance }.let { scores ->
                if (scores.isEmpty()) 0f else scores.sum() / scores.size
            },
        )
    }

    /** 启动预热：提前触发同一套「首访迁移」。库打不开只报错，不毁库。 */
    override suspend fun loadFromDisk() {
        mutex.withLock {
            try {
                ensureMigrated()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Memory DB warm-up failed (data preserved)", e)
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
            if (rows.isEmpty()) null else MemorySerialization.encode(rows.map { it.toItem() })
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            throw KeyUnavailableException("记忆库打不开，无法导出：${e.message ?: e.javaClass.simpleName}")
        }
    }

    /** 盘上是否密态的钥匙可寻判据：口令 blob 在。密态库必有 blob（钥源），明库无——keyMissing 判据用。 */
    override fun hasCipherStoredData(): Boolean = keyBlobFile?.isFile == true

    // ── 迁移与统一错误口径 ────────────────────────────

    /**
     * 库空且盘上有旧 JSON 时做一次整体迁移。与会话库同一套守卫：
     * 标记在 / 库里有行 → 不再迁；读源 Refused（密钥档）→ 原文件不动、下次再试；
     * 旧档没内容 → 不标也不改名（下次启动的盘查很便宜）。必须先于一切读写调用。
     */
    /**
     * 库空且盘上有旧 JSON 时做一次整体迁移。与会话库同一套守卫：
     * 标记在 / 库里有行 → 不再迁；读源 Refused（密钥档或转换失败，读源自报）→
     * 原文件不动、下次再试；旧档没内容 → 不标也不改名（下次启动的盘查很便宜）。
     * 必须先于一切读写调用。
     */
    private suspend fun ensureMigrated() {
        if (migratedDone) return
        if (dao.migrationMarked() > 0 || dao.countAll() > 0) {
            migratedDone = true
            return
        }
        when (val read = legacy.readForMigration()) {
            is LegacyMemoryRead.Refused -> {
                Log.w(TAG, "Legacy memories not safe to migrate (key unavailable); file kept untouched")
            }
            is LegacyMemoryRead.Ready -> {
                if (read.items.isEmpty()) return
                openDatabase().withTransaction {
                    dao.upsertRows(read.items.map { MemoryRow.of(it) })
                    dao.evictBeyond(maxItems)
                    dao.putMeta(MemoryMetaRow(META_MIGRATED, Instant.now().toString()))
                }
                migratedDone = true
                legacy.retireLegacyFile()
                Log.i(TAG, "Migrated legacy JSON into DB: ${read.items.size} memories")
            }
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
                Log.e(TAG, "Memory DB unreadable for $label; answering empty (data preserved)", e)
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
                Log.e(TAG, "Failed to $label in memory DB (write skipped, data preserved)", e)
            }
        }
    }
}
