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

package com.meapet.mobile.knowledge

import android.util.Log
import com.meapet.mobile.security.AtRestCrypto
import com.meapet.mobile.security.CipherFileFormat
import com.meapet.mobile.security.KeyUnavailableException
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** 迁移读源的一次读取结果。 */
sealed interface LegacyKnowledgeRead {
    /** 能读的都读到了（可能为空列表——旧档本来就没有天记录）。 */
    data class Ready(val items: List<KnowledgeCard>) : LegacyKnowledgeRead

    /**
     * 密钥解不开——迁移不得动手：把读不出的密文并进库再改名原文件，
     * 等于毁掉「钥匙回来那天还能打开」的可能。盘上原样保留，下次启动再试。
     */
    data object Refused : LegacyKnowledgeRead
}

/**
 * 知识库存储的 **JSON 文件形态**（[KnowledgeStore] 的两个实现之一；库形态在
 * `db` 包的 RoomKnowledgeStore）。一天一条 [KnowledgeCard]（天记录），事件列表在
 * 记录里；"天记录 → 事件单元"的检索面投影交 [KnowledgeRetriever] 在入口做，
 * 本类不碰。手写 JSON + mutex + tmp/rename 原子替换 + 可选静态加密；独立于
 * Android 组件，JVM 单测拿临时目录验。
 *
 * 2026-11-18 起生产接线换成库形态，本类留在原名的职责：迁移读源（Room 形态
 * 首访从它把旧 JSON 搬进库）与既有测试的基座。编解码统一走
 * [KnowledgeSerialization]——交换格式只有一套，库形态导出的字节形状才对得上。
 *
 * 容量：日记一年 365 条，比桌面几万张卡小两个数量级，**不做淘汰**——
 * 自动删用户的历史事件不是容量问题该背的债，真要收束由人来（出处 §9.6 同理）。
 *
 * @param dir 存储目录（应用 filesDir；JVM 测试传临时目录）
 * @param crypto 常驻加密接缝（null=明文时代的全部行为）
 */
class KnowledgeRepository(
    private val dir: File,
    private val crypto: AtRestCrypto? = null,
) : KnowledgeStore {
    private val mutex = Mutex()
    private val cards = mutableListOf<KnowledgeCard>()
    private var loaded = false

    private val file: File get() = File(dir, FILE_NAME)

    /** 数据管理清除锚点侧档（补记起点用；不是用户数据，不参与导出与加密）。 */
    private val clearedMarkerFile: File get() = File(dir, CLEARED_FILE_NAME)

    // ── 读 ──────────────────────────────────────────

    /** 参与检索的天记录（`DRAFT` 永不出现）。 */
    override suspend fun retrievable(): List<KnowledgeCard> = mutex.withLock {
        ensureLoadedLocked()
        cards.filter { it.status == CardStatus.ACTIVE }
    }

    override suspend fun all(): List<KnowledgeCard> = mutex.withLock {
        ensureLoadedLocked()
        cards.toList()
    }

    override suspend fun findById(id: String): KnowledgeCard? = mutex.withLock {
        ensureLoadedLocked()
        cards.firstOrNull { it.id == id }
    }

    /** 按日取（日记列表与"补记今天有没有写过"都走它；`date` 即天记录主键）。 */
    override suspend fun byDate(isoDate: String): KnowledgeCard? = mutex.withLock {
        ensureLoadedLocked()
        cards.firstOrNull { it.date == isoDate }
    }

    /** 时间主路的过滤窗口：`[fromInclusive, toInclusive]`，两端都是 ISO 日期。 */
    override suspend fun inDateRange(fromInclusive: String, toInclusive: String): List<KnowledgeCard> =
        mutex.withLock {
            ensureLoadedLocked()
            cards.filter { it.status == CardStatus.ACTIVE }
                // ISO 日期是定长 `yyyy-MM-dd`，字典序即时间序，所以直接比字符串
                .filter { it.date >= fromInclusive && it.date <= toInclusive }
                .sortedBy { it.date }
        }

    // ── 写 ──────────────────────────────────────────

    /** 直接落一条（编辑器改写正文、导入整库都走它）；同一 id 是覆盖语义。 */
    override suspend fun save(card: KnowledgeCard) {
        mutex.withLock {
            ensureLoadedLocked()
            val idx = cards.indexOfFirst { it.id == card.id }
            if (idx >= 0) cards[idx] = card else cards.add(card)
            persistLocked()
        }
    }

    /**
     * 按日保存：`date` 命中就整条替换（不看 id）。生成器一天只产一条，
     * 重跑/重生成不会把同一天叠成两条；返回被换下的旧记录，供上层判断"今天已有"。
     */
    override suspend fun saveForDate(card: KnowledgeCard): KnowledgeCard? = mutex.withLock {
        ensureLoadedLocked()
        val idx = cards.indexOfFirst { it.date == card.date }
        val previous = if (idx >= 0) cards.removeAt(idx) else null
        cards.add(card)
        persistLocked()
        previous
    }

    /**
     * 命中埋点：落**事件**上（事件自带 id，按事件定位），同一次写盘持久化。
     * 不 bump 天记录的 `updatedAt`——埋点是检索元数据，不是内容变更。
     */
    override suspend fun touchEventHit(eventId: String, nowMs: Long) {
        mutex.withLock {
            ensureLoadedLocked()
            val idx = cards.indexOfFirst { card -> card.events.any { it.id == eventId } }
            if (idx < 0) return
            val card = cards[idx]
            cards[idx] = card.copy(
                events = card.events.map { e ->
                    if (e.id == eventId) e.copy(lastHitAt = nowMs, hitCount = e.hitCount + 1) else e
                },
            )
            persistLocked()
        }
    }

    // ── 备份与导入（AppBackupApplier 用） ─────────────

    /** JSON 形态本身就是盘上一份文件：导出回源（不存在则 null）。落盘走 tmp+rename，读到的也是完整快照。 */
    fun backupFile(): File? = file.takeIf { it.isFile }

    /**
     * 迁移读源：把盘上旧 JSON 一次读齐，**不动盘上任何文件**（损坏处置除外，见下）。
     *
     * 「读不出来」的分流比普通读路更严：
     * - 密钥解不开 → [LegacyKnowledgeRead.Refused]，调用方必须整趟放弃；
     * - 文件真坏 → 照 [ensureLoadedLocked] 的口径挪进 `.corrupt`，按空内容继续。
     */
    fun readForMigration(): LegacyKnowledgeRead {
        if (!file.isFile) return LegacyKnowledgeRead.Ready(emptyList())
        val text = try {
            decodeTextLocked(file)
        } catch (e: KeyUnavailableException) {
            return LegacyKnowledgeRead.Refused
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Migration read: failed to load knowledge, backing up corrupted file", e)
            backupCorruptedFileLocked()
            return LegacyKnowledgeRead.Ready(emptyList())
        }
        return try {
            LegacyKnowledgeRead.Ready(KnowledgeSerialization.decode(text))
        } catch (e: CancellationException) {
            throw e
        } catch (e: com.meapet.mobile.dataconv.DataConversionException) {
            // 转换失败不属于"文件真坏"：不挪 .corrupt、不按空继续——原样留着，
            // 登记装配层弹窗（DataConversionNotice），库侧照 Refused 处置
            Log.e(TAG, "Legacy knowledge failed forward conversion; file kept untouched", e)
            com.meapet.mobile.dataconv.DataConversionNotice.post("日记")
            return LegacyKnowledgeRead.Refused
        } catch (e: Exception) {
            Log.e(TAG, "Migration read: failed to parse knowledge, backing up corrupted file", e)
            backupCorruptedFileLocked()
            LegacyKnowledgeRead.Ready(emptyList())
        }
    }

    /**
     * 迁移收尾：旧档改名留档（`.migrated.bak`），幂等守卫同会话线。
     * 尽力而为：失败只留文件在原地，库里的迁移标记守着不会重复迁。
     */
    fun retireLegacyFile() {
        try {
            if (!file.isFile) return
            val bak = File(requireNotNull(file.parentFile), "$FILE_NAME.migrated.bak")
            if (bak.exists() && !bak.delete()) {
                Log.w(TAG, "Stale backup ${bak.name} could not be removed; original kept in place")
                return
            }
            if (!file.renameTo(bak)) {
                Log.w(TAG, "Legacy file kept in place (rename to ${bak.name} failed): ${file.name}")
            }
        } catch (e: Exception) {
            Log.w(TAG, "Legacy rename after migration failed; file kept in place", e)
        }
    }

    /**
     * 导入用：整体替换（导入）。解析不动 → 返回 `null` 原地拒绝，在用数据一个字节不碰；
     * 解得动 → 交还原内容，撤销就是把它 [restoreAll] 回去。
     */
    override suspend fun replaceWith(text: String): List<KnowledgeCard>? = mutex.withLock {
        val incoming = try {
            KnowledgeSerialization.decode(text)
        } catch (e: Exception) {
            Log.w(TAG, "Import payload not parseable as knowledge: ${e.javaClass.simpleName}")
            return@withLock null
        }
        ensureLoadedLocked()
        val previous = cards.toList()
        cards.clear()
        cards.addAll(incoming)
        persistLocked()
        previous
    }

    /** 撤销导入：把 [replaceWith] 交回的原样装回并落盘。 */
    override suspend fun restoreAll(items: List<KnowledgeCard>) {
        mutex.withLock {
            ensureLoadedLocked()
            cards.clear()
            cards.addAll(items)
            persistLocked()
        }
    }

    /**
     * 数据管理用（data-category-clear）：清空全部天记录。
     * 与 [replaceWith] 的导入替换不同——不留回滚份，清完即终点。
     */
    override suspend fun clearAll(): Int {
        return mutex.withLock {
            // 即使还没加载也要清：标记已加载，防止之后惰性加载又把旧数据捞回来（MemoryRepository.clear 同口径）
            loaded = true
            val n = cards.size
            cards.clear()
            persistLocked()
            // 清除锚点（真机实测 2026-12-05）：没有它，日切补记把空库误认成全新安装引导，
            // 从最早素材日把刚清除的日记重新生成回来。锚点不是用户数据，明文落侧档即可。
            runCatching { clearedMarkerFile.writeText(java.time.LocalDate.now().toString()) }
                .onFailure { Log.w(TAG, "Failed to persist knowledge cleared marker", it) }
            n
        }
    }

    override suspend fun clearedOn(): java.time.LocalDate? = mutex.withLock {
        val raw = runCatching { clearedMarkerFile.takeIf { it.isFile }?.readText()?.trim() }.getOrNull()
        raw?.let { runCatching { java.time.LocalDate.parse(it) }.getOrNull() }
    }

    /** 把清除锚点钉到指定日（[clearAll] 用今天落它；单测注入固定日期）。 */
    internal suspend fun markClearedOn(day: java.time.LocalDate) = setClearedOn(day)

    /** 备份导入用：写入指定日；null=删锚点（恢复"从未清除"）。 */
    override suspend fun setClearedOn(day: java.time.LocalDate?) {
        mutex.withLock {
            runCatching {
                if (day == null) clearedMarkerFile.delete()
                else clearedMarkerFile.writeText(day.toString())
            }.onFailure { Log.w(TAG, "Failed to set knowledge cleared marker", it) }
        }
    }

    // ── 导出与密态判断 ───────────────────────────────

    /** 生成式导出：读盘上快照过一遍当前编码口径，与库形态产出的字节形状一致。
     * 读不出（密钥档 / 解不动）如实抛，不谎报"没数据"。
     */
    override suspend fun exportText(): String? {
        val source = backupFile() ?: return null
        val text = try {
            decodeTextLocked(source)
        } catch (e: KeyUnavailableException) {
            throw e
        } catch (e: Exception) {
            throw KeyUnavailableException("知识文件读不出来，无法导出：${e.message ?: e.javaClass.simpleName}")
        }
        return try {
            KnowledgeSerialization.encode(KnowledgeSerialization.decode(text))
        } catch (e: Exception) {
            throw KeyUnavailableException("知识文件解不动，无法导出：${e.message ?: e.javaClass.simpleName}")
        }
    }

    /** 盘上那份是不是密文，不看钥匙在不在。 */
    override fun hasCipherStoredData(): Boolean =
        backupFile()?.let { CipherFileFormat.isEncryptedFile(it) } ?: false

    // ── 磁盘 ────────────────────────────────────────

    /** 启动预热用；任何公共方法都会先惰性加载，这只是提前触发同一逻辑。 */
    override suspend fun loadFromDisk() {
        mutex.withLock {
            ensureLoadedLocked()
        }
    }

    /** 读侧解码：明文直读；密文走常驻解密（**密钥丢失抛 [KeyUnavailableException]**）。 */
    private fun decodeTextLocked(target: File): String {
        val encrypted = CipherFileFormat.isEncryptedFile(target)
        val crypto = this.crypto
        if (encrypted && crypto == null) {
            throw KeyUnavailableException("知识库文件是密文，但本机未接常驻解密")
        }
        if (encrypted) return requireNotNull(crypto).readPlain(target).decodeToString()
        return target.readText()
    }

    private fun ensureLoadedLocked() {
        if (loaded) return
        loaded = true
        val target = file
        if (!target.exists()) return
        val text = try {
            decodeTextLocked(target)
        } catch (e: KeyUnavailableException) {
            // 密钥档：改名 .corrupt 等于把唯一剩余数据判死——只报错不毁文件，
            // 回滚 loaded 让下次访问再试
            loaded = false
            Log.e(TAG, "Knowledge file is encrypted but key is unavailable; kept untouched", e)
            return
        } catch (e: Exception) {
            Log.e(TAG, "Failed to read knowledge file, backing up corrupted file", e)
            backupCorruptedFileLocked()
            return
        }
        val items = try {
            KnowledgeSerialization.decode(text)
        } catch (e: Exception) {
            Log.e(TAG, "Knowledge file corrupted, starting fresh (original backed up)", e)
            backupCorruptedFileLocked()
            return
        }
        cards.clear()
        cards.addAll(items)
        Log.i(TAG, "Loaded ${items.size} knowledge day records from disk")
    }

    /** 持久化当前列表。必须在持有 [mutex] 时调用，保证写入内容与内存状态一致。 */
    private fun persistLocked() {
        try {
            val json = KnowledgeSerialization.encode(cards.toList())
            dir.mkdirs()
            val crypto = this.crypto
            if (crypto != null && crypto.enabled) {
                // 密文写自带原子替换；tmp 名分态，与明文路互不踩
                val reason = crypto.tryWrite(file, "$FILE_NAME.enc.tmp", json.encodeToByteArray())
                if (reason != null) {
                    Log.e(TAG, "Failed to persist encrypted knowledge file: $reason")
                }
                return
            }
            // 先写临时文件再 rename，避免写入中途崩溃导致文件截断
            val tmp = File(dir, "$FILE_NAME.tmp")
            tmp.writeText(json)
            if (!tmp.renameTo(file)) {
                file.delete()
                if (!tmp.renameTo(file)) {
                    Log.e(TAG, "Failed to replace knowledge file")
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to persist knowledge file", e)
        }
    }

    /** 将损坏的持久化文件挪到 `.corrupt` 备份，防止每次启动重复解析失败。 */
    private fun backupCorruptedFileLocked() {
        try {
            val backup = File(dir, "$FILE_NAME.corrupt")
            if (backup.exists()) backup.delete()
            if (!file.renameTo(backup)) {
                file.delete()
            }
        } catch (e: Exception) {
            Log.w(TAG, "Failed to back up corrupted knowledge file", e)
        }
    }

    private companion object {
        private const val TAG = "KnowledgeRepository"
        private const val FILE_NAME = "meapet_knowledge.json"
        private const val CLEARED_FILE_NAME = "meapet_knowledge.cleared"
    }
}
