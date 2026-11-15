package com.meapet.mobile.chat

import android.util.Log
import com.meapet.mobile.security.AtRestCrypto
import com.meapet.mobile.security.CipherFileFormat
import com.meapet.mobile.security.KeyUnavailableException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import java.io.File

/**
 * 会话历史持久化存储。
 *
 * ## 存储策略
 * 与 [com.meapet.mobile.memory.MemoryRepository] 一致：
 * - JSON 文件（`meapet_conversation.json`），临时文件 + rename 保证原子性；
 * - 损坏文件备份为 `.corrupt` 后丢弃，不阻塞后续使用；
 * - [persistAsync] 采用合并写（conflate）：连续多次提交只落盘最新快照，
 *   避免每条消息一次磁盘 IO。
 *
 * ## 常驻加密（双支路）
 * 磁盘形态**看文件自己**（[CipherFileFormat] 自描述），不看开关——开关只决定写侧。
 * 读侧三分：明文=现行为；密文解不开（密钥档）=**不改名不销毁**返回空并报密钥错误；
 * 密文解出但 JSON 坏=走 `.corrupt`。
 *
 * ## 低耦合
 * - 仅操作 [ChatMessage] 数据与文件，不依赖任何业务模块；
 * - 由 [ConversationManager] 在消息变更后调用。
 *
 * @param dir 存储目录（应用 filesDir；JVM 测试传临时目录）
 * @param scope 落盘用协程作用域（应用级；测试可传 TestScope）
 * @param crypto 常驻加密接缝（null=明文时代的全部行为，测试与未启用路径零变化）
 */
class ConversationStore(
    private val dir: File,
    scope: CoroutineScope,
    private val crypto: AtRestCrypto? = null,
    /** 周期线取哪个月。生产用当月；测试要能造出"跨月"的场景而不等一个月。 */
    private val nowMonth: () -> java.time.YearMonth = { java.time.YearMonth.now() },
) {
    companion object {
        private const val TAG = "ConversationStore"
        private const val FILE_NAME = "meapet_conversation.json"
    }

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private val mutex = Mutex()
    private val file: File get() = File(dir, FILE_NAME)

    /**
     * 导出用：回源文件（不存在则 null）。原文透传、不重新序列化——
     * 本类的形态（List<ChatMessage>）一旦变化，旧包仍按当时字节导出的形状存在。
     * 不加锁是安全的：[persist] 走 tmp+rename 原子替换，读到的永远是完整快照。
     */
    fun backupFile(): File? = file.takeIf { it.isFile }

    /**
     * 导入用：按**本类自己的**解析口径判定包内文本是不是合法会话快照。
     * 返回 null = 解不动，调用方必须拒绝这一类，不能让它进到回灌那一步。
     * 回灌走 ConversationManager.replaceAll → 常规落盘（重新序列化），不直接写原始字节：
     * 内存与磁盘由同一条路径决定，才不会一边新一边旧。
     *
     * 旧版本包（v1 裸数组）**在同一条单向升级链上升级**，不是另写一份兼容读——
     * 读侧与导入侧共用一条链，才不会两边升得不一样。
     * 比应用新的包在这里直接拒绝：宁可导入失败，不要静默丢字段。
     */
    fun parseSnapshot(text: String): List<ChatMessage>? = try {
        ConversationFormat.read(text).envelope.messages
    } catch (e: ConversationTooNewException) {
        Log.w(TAG, "Imported conversation package is newer than this build; rejected", e)
        null
    } catch (e: Exception) {
        Log.w(TAG, "Import payload not parseable as conversation: ${e.javaClass.simpleName}")
        null
    }

    /** 待落盘快照流。replay=1 + DROP_OLDEST = 天然 conflate，只写最新。 */
    private val pending = MutableSharedFlow<ConversationEnvelope>(
        replay = 1,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )

    /**
     * 落盘 collector 协程。保留引用以便 [persistAsync] 检测其存活：
     * 传入 scope 一旦被取消，collector 结束，之后所有 emit 都无人消费——
     * 不检测的话数据静默丢失。
     */
    private val persistJob = scope.launch(Dispatchers.IO) {
        pending.collect { snapshot ->
            // 走带锁的 persist，而不是直接调 persistLocked：
            // collector 与同步 persist / load 是并发方，绕过锁就成了"读到写一半"
            persist(snapshot)
        }
    }

    /**
     * 从磁盘加载会话。启动时调用一次，返回**信封**——
     * 上下文起点游标与消息必须一起交出去，只返回消息就等于把"发多少"的判断权丢回默认值。
     *
     * 三种"读不出来"必须分开处置，它们不是同一个错误：
     * - 密钥档打不开密文 → 文件**原样留着**，返回空信封并报密钥错误（改名等于判死）；
     * - 文件比应用新（[ConversationTooNewException]）→ **原样留着**、拒载、提示升级。
     *   这不是损坏，把它挪进 `.corrupt` 就是把用户的新数据毁在旧应用手里；
     * - JSON 真的坏 → 备份成 `.corrupt` 后丢弃。
     *
     * 读到旧版本时按 [ConversationFormat] 的单向链升级，**升级前先把原文件另存一份**
     * （照 MC 的存档备份），再写回新格式——之后就不再认旧格式了。
     */
    suspend fun loadEnvelope(): ConversationEnvelope = mutex.withLock {
        val empty = ConversationEnvelope(messages = emptyList())
        if (!file.exists()) {
            Log.d(TAG, "No persisted conversation found")
            return@withLock empty
        }
        val text = try {
            decodeTextLocked(file)
        } catch (e: CancellationException) {
            throw e
        } catch (e: KeyUnavailableException) {
            // 密钥档：数据仍在盘上，改名 .corrupt 等于判死——只报错，返回空但不毁文件
            Log.e(TAG, "Conversation is encrypted but key is unavailable; file kept untouched", e)
            return@withLock empty
        } catch (e: Exception) {
            Log.e(TAG, "Failed to load conversation, backing up corrupted file", e)
            backupCorruptedFileLocked()
            return@withLock empty
        }
        val read = try {
            ConversationFormat.read(text)
        } catch (e: ConversationTooNewException) {
            Log.e(TAG, "Conversation file is newer than this build; refusing to load, file kept untouched", e)
            return@withLock empty
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Failed to parse conversation, backing up corrupted file", e)
            backupCorruptedFileLocked()
            return@withLock empty
        }
        if (read.needsWriteBack) {
            backupPreUpgradeFileLocked(read.fromVersion)
            persistLocked(read.envelope)
            Log.i(TAG, "Conversation upgraded v${read.fromVersion}→v${ConversationFormat.CURRENT_VERSION}: ${read.envelope.messages.size} messages")
        }
        val active = rollArchiveLocked(read.envelope)
        Log.i(TAG, "Loaded ${active.messages.size} messages (contextStart=${active.contextStart}, shards=${ConversationShards.archivedMonths(dir).size})")
        active
    }

    /**
     * 启动时把"比本月更早、且在压缩边界之前"的那一段挪进归档片。
     *
     * 只在启动切一次、不做后台常驻：常驻切割要为了一件事养一个调度器，
     * 而这件事的正确性只取决于"下次读的时候别把归档段当上下文发出去"。
     *
     * 游标要跟着平移（切走的是头部），边界与显示锚点**不用**——它们存的是 id，
     * 这正是当初不存下标的回报。
     */
    private fun rollArchiveLocked(envelope: ConversationEnvelope): ConversationEnvelope {
        val messages = envelope.messages
        if (messages.isEmpty()) return envelope
        val boundaryIndex = envelope.compactSummaryId?.let { id ->
            messages.indexOfFirst { it.id == id }.takeIf { it >= 0 }
        } ?: messages.size
        val cut = ConversationShards.archiveCut(messages, nowMonth(), boundaryIndex, envelope.contextStart)
        if (cut <= 0) return envelope

        val archived = messages.take(cut)
        val rest = messages.drop(cut)
        ConversationShards.groupByMonth(archived).forEach { (month, slice) ->
            val target = File(dir, ConversationShards.shardName(month))
            val existing = if (target.isFile) {
                runCatching { ConversationFormat.read(decodeTextLocked(target)).envelope.messages }.getOrNull()
            } else null
            val known = existing?.map { it.id }?.toSet() ?: emptySet()
            val merged = (existing ?: emptyList()) + slice.filterNot { it.id in known }
            writeSnapshotLocked(target, ConversationEnvelope(messages = merged), "shard")
        }

        val rolled = envelope.copy(
            messages = rest,
            contextStart = (envelope.contextStart - cut).coerceAtLeast(0),
        )
        persistLocked(rolled)
        Log.i(TAG, "Archived $cut older messages into ${ConversationShards.archivedMonths(dir).size} shard(s); active now ${rest.size}")
        return rolled
    }

    /**
     * 读一个归档片（往回翻阅用）。单片可读是"后续要提供分片管理器"的前置条件，
     * 所以这条不是为分页临时加的私货。
     */
    suspend fun loadArchived(month: java.time.YearMonth): ConversationEnvelope? = mutex.withLock {
        val target = File(dir, ConversationShards.shardName(month))
        if (!target.isFile) return@withLock null
        runCatching { ConversationFormat.read(decodeTextLocked(target)).envelope }
            .onFailure { Log.w(TAG, "Shard $month is not readable as a conversation envelope", it) }
            .getOrNull()
    }

    /** 兼容旧调用：只要消息，不要游标。 */
    suspend fun load(): List<ChatMessage> = loadEnvelope().messages

    /**
     * 升级前留档：把**原样字节**另存成 `.v<from>.bak`。
     *
     * 不复用 `.corrupt` 通道：那是坏文件，这是好文件的旧版本，两者语义相反——
     * 混在一起之后想回滚时会分不清哪个能要。
     * 复制字节而不是重新序列化，是为了密文模式下备份仍然是密的、且不被本机加密开关改写形态。
     */
    private fun backupPreUpgradeFileLocked(fromVersion: Int) {
        try {
            val backup = File(dir, "$FILE_NAME.v$fromVersion.bak")
            file.copyTo(backup, overwrite = true)
        } catch (e: Exception) {
            // 留档失败不阻断升级：原文件此刻仍是完整的旧版本
            Log.w(TAG, "Failed to keep pre-upgrade conversation backup", e)
        }
    }

    /**
     * 提交当前会话快照，异步合并落盘（不阻塞调用方）。
     *
     * 收的是**整个信封**而不是散装参数：消息、上下文游标、压缩边界必须同帧落盘。
     * 拆成三个入参时，漏传任何一个都不报错——漏游标等于下次发全量历史，
     * 漏边界等于把已经压缩掉的原文重新发给模型。让写路只有一条，就没什么可漏的。
     */
    fun persistAsync(snapshot: ConversationEnvelope) {
        // scope 已取消时 collector 不在，emit 会静默丢弃——至少告警暴露问题
        if (!persistJob.isActive) {
            Log.w(TAG, "Persist collector inactive (scope cancelled?); dropping snapshot of ${snapshot.messages.size} messages")
            return
        }
        pending.tryEmit(snapshot)
    }

    /** 同步落盘一份快照（persistAsync 的底层实现；测试可直接调用）。 */
    suspend fun persist(snapshot: ConversationEnvelope) {
        mutex.withLock { persistLocked(snapshot) }
    }

    // ── 内部 ──────────────────────────────────────────

    /** 必须在持有 [mutex] 时调用。 */
    private fun persistLocked(snapshot: ConversationEnvelope) =
        writeSnapshotLocked(file, snapshot, "tmp")

    /**
     * 把一份信封写到指定文件。
     *
     * `tmpTag` 分态这件事留着是有理由的：常驻加密开着时任何落盘的对话内容都必须是密的，
     * 而明文临时文件与密文临时文件如果同名会互踩。目前只剩正式历史一条写路——
     * `/compact` 的"可回退副本"随分层改造一起删掉了：历史变成追加式之后，
     * 被压缩的原文**本来就在盘上**，再单独备份一份就是第三份真值。
     *
     * @param tmpTag 临时文件后缀
     */
    private fun writeSnapshotLocked(
        target: File,
        snapshot: ConversationEnvelope,
        tmpTag: String,
    ) {
        try {
            // 信封而不是裸数组：版本写在数据本身里，文件自述是几版（ConversationFormat）
            val text = ConversationFormat.write(snapshot)
            dir.mkdirs()
            val crypto = this.crypto
            if (crypto != null && crypto.enabled) {
                // 密文写自带原子替换；tmp 名分态，避免与明文路共用互踩
                val reason = crypto.tryWrite(target, "${target.name}.$tmpTag.enc.tmp", text.encodeToByteArray())
                if (reason != null) {
                    Log.e(TAG, "Failed to persist encrypted conversation: $reason")
                }
                return
            }
            // 先写临时文件再 rename，避免写入中途崩溃导致文件截断
            val tmp = File(dir, "${target.name}.$tmpTag")
            tmp.writeText(text)
            if (!tmp.renameTo(target)) {
                target.delete()
                if (!tmp.renameTo(target)) {
                    Log.e(TAG, "Failed to replace conversation file")
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to persist conversation", e)
        }
    }

    /** 读侧解码：明文直读；密文走文件格（**密钥丢失抛 [KeyUnavailableException]**）。 */
    private fun decodeTextLocked(target: File): String {
        val encrypted = CipherFileFormat.isEncryptedFile(target)
        val crypto = this.crypto
        if (encrypted && crypto == null) {
            // 接线缺席也要拒——按明文硬读会撞进 .corrupt 判死路
            throw KeyUnavailableException("会话文件是密文，但本机未接常驻解密")
        }
        if (encrypted) return requireNotNull(crypto).readPlain(target).decodeToString()
        return target.readText()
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
            Log.w(TAG, "Failed to back up corrupted conversation file", e)
        }
    }
}
