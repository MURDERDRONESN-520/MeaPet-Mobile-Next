package com.meapet.mobile.knowledge

import android.util.Log
import com.meapet.mobile.security.AtRestCrypto
import com.meapet.mobile.security.CipherFileFormat
import com.meapet.mobile.security.KeyUnavailableException
import java.io.File
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json

/**
 * 知识库条目存储器（v3：落盘单位＝天）。一天一条 [KnowledgeCard]（天记录），
 * 事件列表在记录里；"天记录 → 事件单元"的检索面投影交 [KnowledgeRetriever] 在入口做，
 * 本类不碰。形状照 `MemoryRepository` 抄（手写 JSON + mutex + tmp/rename 原子替换 +
 * 可选静态加密），不引 Room；独立于 Android 组件，JVM 单测拿临时目录验。
 *
 * 容量：日记一年 365 条，比桌面几万张卡小两个数量级，**不做淘汰**——
 * 自动删用户的历史事件不是容量问题该背的债，真要收束由人来（出处 §9.6 同理）。
 */
class KnowledgeRepository(
    private val dir: File,
    private val crypto: AtRestCrypto? = null,
) {
    private val mutex = Mutex()
    private val cards = mutableListOf<KnowledgeCard>()
    private var loaded = false

    private val file: File get() = File(dir, FILE_NAME)

    // ── 读 ──────────────────────────────────────────

    /** 参与检索的天记录（`DISCARDED` 永不出现；`DRAFT` 只在显式要的时候出现）。 */
    suspend fun retrievable(): List<KnowledgeCard> = mutex.withLock {
        ensureLoadedLocked()
        cards.filter { it.status == CardStatus.ACTIVE }
    }

    suspend fun all(): List<KnowledgeCard> = mutex.withLock {
        ensureLoadedLocked()
        cards.toList()
    }

    suspend fun findById(id: String): KnowledgeCard? = mutex.withLock {
        ensureLoadedLocked()
        cards.firstOrNull { it.id == id }
    }

    /** 按日取（日记列表与"补记今天有没有写过"都走它；`date` 即天记录主键）。 */
    suspend fun byDate(isoDate: String): KnowledgeCard? = mutex.withLock {
        ensureLoadedLocked()
        cards.firstOrNull { it.date == isoDate && it.status != CardStatus.DISCARDED }
    }

    /** 时间主路的过滤窗口：`[fromInclusive, toInclusive]`，两端都是 ISO 日期。 */
    suspend fun inDateRange(fromInclusive: String, toInclusive: String): List<KnowledgeCard> =
        mutex.withLock {
            ensureLoadedLocked()
            cards.filter { it.status == CardStatus.ACTIVE }
                // ISO 日期是定长 `yyyy-MM-dd`，字典序即时间序，所以直接比字符串
                .filter { it.date >= fromInclusive && it.date <= toInclusive }
                .sortedBy { it.date }
        }

    // ── 写 ──────────────────────────────────────────

    /** 直接落一条（编辑器改写正文、导入整库都走它）；同一 id 是覆盖语义。 */
    suspend fun save(card: KnowledgeCard) {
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
    suspend fun saveForDate(card: KnowledgeCard): KnowledgeCard? = mutex.withLock {
        ensureLoadedLocked()
        val idx = cards.indexOfFirst { it.date == card.date }
        val previous = if (idx >= 0) cards.removeAt(idx) else null
        cards.add(card)
        persistLocked()
        previous
    }

    /** 软删除：打 `DISCARDED` 保留原记录，检索面立即消失，用户可从"全部"里看见。 */
    suspend fun discard(id: String) {
        mutex.withLock {
            ensureLoadedLocked()
            val idx = cards.indexOfFirst { it.id == id }
            if (idx < 0) return
            cards[idx] = cards[idx].copy(status = CardStatus.DISCARDED)
            persistLocked()
        }
    }

    /**
     * 命中埋点：落**事件**上（事件自带 id，按事件定位），同一次写盘持久化。
     * 不 bump 天记录的 `updatedAt`——埋点是检索元数据，不是内容变更。
     */
    suspend fun touchEventHit(eventId: String, nowMs: Long) {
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

    /** 备份透传的就是这个文件（密文/明文原样），`null` = 库还没落过盘。 */
    fun backupFile(): File? {
        val f = file
        return if (f.exists()) f else null
    }

    /**
     * 整体替换（导入）。解析不动 → 返回 `null` 原地拒绝，在用数据一个字节不碰；
     * 解得动 → 交还原内容，撤销就是把它 [restoreAll] 回去。
     */
    suspend fun replaceWith(text: String): List<KnowledgeCard>? = mutex.withLock {
        val incoming = try {
            decode(text)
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
    suspend fun restoreAll(items: List<KnowledgeCard>) {
        mutex.withLock {
            ensureLoadedLocked()
            cards.clear()
            cards.addAll(items)
            persistLocked()
        }
    }

    // ── 磁盘 ────────────────────────────────────────

    private fun encode(items: List<KnowledgeCard>): String = json.encodeToString(items)

    /** 库空无迁移：旧格式解不动就走 `.corrupt` 备份原字节，不写任何转换代码。 */
    private fun decode(text: String): List<KnowledgeCard> = json.decodeFromString(text)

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
            decode(text)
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
            val json = encode(cards)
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
        private val json = Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
        }
    }
}
