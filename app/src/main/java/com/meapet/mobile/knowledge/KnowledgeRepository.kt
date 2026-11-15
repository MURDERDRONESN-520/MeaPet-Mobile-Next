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
 * 知识库条目存储器。
 *
 * 形状照 `MemoryRepository` 抄（手写 JSON + mutex + tmp/rename 原子替换 + 可选静态加密），
 * **不引 Room**：本仓至今没有 Room，引了就是给同一份真值开第二套机制，
 * 而记忆里已经有一句「未来可替换为向量搜索」的注释在等这张表。
 * 独立于 Android 组件，JVM 单测直接拿临时目录验。
 *
 * 容量：日记一年 365 条，量级比桌面那种几万张卡小两个数量级，所以这里**不做淘汰**——
 * 自动删用户的历史事件不是容量问题该背的债，真要收束由人来（出处 §9.6「新淘汰旧」同理）。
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

    /** 参与检索的条目（`DISCARDED` 永不出现；`DRAFT` 只在显式要的时候出现）。 */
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

    /** 按日取（日记列表与"补记今天有没有写过"都走它）。 */
    suspend fun byDate(isoDate: String): KnowledgeCard? = mutex.withLock {
        ensureLoadedLocked()
        cards.firstOrNull { it.date == isoDate && it.status != CardStatus.DISCARDED }
    }

    /** 时间主路的过滤窗口：`[fromInclusive, toInclusive]`，两端都是 ISO 日期。 */
    suspend fun inDateRange(fromInclusive: String, toInclusive: String): List<KnowledgeCard> =
        mutex.withLock {
            ensureLoadedLocked()
            cards.filter { it.status == CardStatus.ACTIVE }
                .filter { card ->
                    // ISO 日期是定长 `yyyy-MM-dd`，字典序即时间序，所以直接比字符串
                    val d = card.date
                    d != null && d >= fromInclusive && d <= toInclusive
                }
                .sortedBy { it.date }
        }

    // ── 写 ──────────────────────────────────────────

    /** 保存一条（同 id 覆盖）。 */
    suspend fun save(card: KnowledgeCard) {
        mutex.withLock {
            ensureLoadedLocked()
            val idx = cards.indexOfFirst { it.id == card.id }
            if (idx >= 0) cards[idx] = card else cards.add(card)
            persistLocked()
        }
    }

    /**
     * 按日写入：同一天已有条目就**整条替换**（补记幂等——同一天重跑不该攒出两篇）。
     * @return 被替换掉的旧条目，没有则 null。
     */
    suspend fun saveForDate(card: KnowledgeCard): KnowledgeCard? = mutex.withLock {
        ensureLoadedLocked()
        require(card.date != null) { "按日写入必须有 date" }
        val idx = cards.indexOfFirst { it.date == card.date }
        val previous = if (idx >= 0) cards[idx] else null
        if (idx >= 0) cards[idx] = card else cards.add(card)
        persistLocked()
        previous
    }

    suspend fun discard(id: String) {
        mutex.withLock {
            ensureLoadedLocked()
            val idx = cards.indexOfFirst { it.id == id }
            if (idx >= 0) {
                cards[idx] = cards[idx].copy(status = CardStatus.DISCARDED, updatedAt = System.currentTimeMillis())
                persistLocked()
            }
        }
    }

    /** 命中埋点。写盘走同一条 persist，不额外加锁层级。 */
    suspend fun touchHit(id: String, nowMs: Long) {
        mutex.withLock {
            ensureLoadedLocked()
            val idx = cards.indexOfFirst { it.id == id }
            if (idx >= 0) {
                val c = cards[idx]
                cards[idx] = c.copy(lastHitAt = nowMs, hitCount = c.hitCount + 1)
                persistLocked()
            }
        }
    }

    // ── 备份与导入 ──────────────────────────────────

    /** 导出用：回源文件，原文透传（口径同 MemoryRepository.backupFile）。 */
    fun backupFile(): File? = file.takeIf { it.isFile }

    /** 导入用：整体替换，返回被换掉的原内容供回滚；解不动就什么都没动。 */
    suspend fun replaceWith(text: String): List<KnowledgeCard>? = mutex.withLock {
        val items = try {
            decode(text)
        } catch (e: Exception) {
            Log.w(TAG, "Import payload not parseable as knowledge cards: ${e.javaClass.simpleName}")
            return@withLock null
        }
        ensureLoadedLocked()
        val previous = cards.toList()
        cards.clear()
        cards.addAll(items)
        persistLocked()
        previous
    }

    /** 回滚用：把 [replaceWith] 交还原样装回。 */
    suspend fun restoreAll(items: List<KnowledgeCard>) {
        mutex.withLock {
            cards.clear()
            cards.addAll(items)
            persistLocked()
        }
    }

    // ── 落盘 ────────────────────────────────────────

    private fun encode(items: List<KnowledgeCard>): String = json.encodeToString(items)

    private fun decode(text: String): List<KnowledgeCard> = json.decodeFromString(text)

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
        if (!file.exists()) return
        val text = try {
            decodeTextLocked(file)
        } catch (e: KeyUnavailableException) {
            // 密钥档：改名 .corrupt 等于把唯一剩余数据判死——只报错，不毁文件
            Log.e(TAG, "Knowledge file is encrypted but key is unavailable; kept untouched", e)
            return
        } catch (e: Exception) {
            Log.e(TAG, "Failed to read knowledge from disk, backing up corrupted file", e)
            backupCorruptedFileLocked()
            return
        }
        try {
            val items = decode(text)
            val existingIds = cards.map { it.id }.toSet()
            cards.addAll(0, items.filter { it.id !in existingIds })
            Log.i(TAG, "Loaded ${items.size} knowledge cards from disk")
        } catch (e: Exception) {
            Log.e(TAG, "Failed to load knowledge from disk, backing up corrupted file", e)
            backupCorruptedFileLocked()
        }
    }

    private fun persistLocked() {
        try {
            val json = encode(cards.toList())
            dir.mkdirs()
            val crypto = this.crypto
            if (crypto != null && crypto.enabled) {
                val reason = crypto.tryWrite(file, "$FILE_NAME.enc.tmp", json.encodeToByteArray())
                if (reason != null) Log.e(TAG, "Failed to persist encrypted knowledge: $reason")
                return
            }
            val tmp = File(dir, "$FILE_NAME.tmp")
            tmp.writeText(json)
            if (!tmp.renameTo(file)) {
                file.delete()
                if (!tmp.renameTo(file)) Log.e(TAG, "Failed to replace knowledge file")
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to persist knowledge", e)
        }
    }

    private fun backupCorruptedFileLocked() {
        try {
            val backup = File(dir, "$FILE_NAME.corrupt")
            if (backup.exists()) backup.delete()
            if (!file.renameTo(backup)) file.delete()
        } catch (e: Exception) {
            Log.w(TAG, "Failed to back up corrupted knowledge file", e)
        }
    }

    private companion object {
        private const val TAG = "KnowledgeRepository"
        private const val FILE_NAME = "meapet_knowledge.json"

        /** `ignoreUnknownKeys` 让旧文件读得动新字段；`encodeDefaults` 让 round-trip 不丢默认值。 */
        val json = Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
        }
    }
}
