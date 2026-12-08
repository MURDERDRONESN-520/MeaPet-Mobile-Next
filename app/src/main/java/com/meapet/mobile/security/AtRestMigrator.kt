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

package com.meapet.mobile.security

import com.meapet.mobile.R
import java.io.File

/** API Key 一路的迁移接缝（生产实现=SettingsManager，测试注入内存假档）。 */
interface ApiKeySettings {
    fun peekRawStored(): String

    suspend fun rewriteStored(transform: (String) -> String)

    var atRestEnabled: Boolean
}

enum class MigrationDirection { ENABLE, DISABLE }

/** 迁移被拒（密钥档、写盘失败）——已完成步进在标记里，修好原因可原地续传。 */
class MigrationRejectedException(reason: String) : Exception(reason)

/**
 * 总开关的双向重加密编排（封形 A + 00:17 裁的硬必需通路）。
 *
 * 顺序：**启用** 设置→记忆→知识→聊天、四路都落密文后开关才翻；**还原** 开关最先关、
 * 再 聊天→知识→记忆→设置（设置步把 `k1:` 值解回明文）。两个方向都把"开关与存量不一致"
 * 的窗口放在文件自描述能安全容忍的一侧——读侧从不查开关，中途被杀就是"半转换态"：
 * 各文件各归一态、标记文件记进度、重跑幂等续传，无回滚亦无损。
 *
 * 三库的库级转换（明文 ↔ SQLCipher）也走这条编排：对应步先迁 JSON 文件、再验库头
 * 形态决定转换与否（[rekeyDb]，转换全程持库闸独占——连接先关、文件手术、下次访问重开）。
 *
 * 已知边界（如实留档）：转换协程跑的间隙里，另一路写路径可能按旧开关语义把刚
 * 转换的文件重写回旧态，或让迁移读到的旧快照盖掉一次刚落的更新——既有数据不损坏，
 * 最新快照仍在内层管理器的内存里（若恰在下次落盘前被杀，丢的只是那一笔新写入）。
 * 库侧由库闸挡住大部分窗口；[isConsistent] 能查出形态不一致，UI 再触发一次即收敛。
 */
class AtRestMigrator(
    private val dir: File,
    private val chatFile: File,
    private val memoryFile: File,
    private val apiKeySettings: ApiKeySettings,
    private val crypto: AtRestCrypto,
    /** 拒绝理由的文案解析（i18n 批 E）：MigrationRejectedException 的 message 直显给用户。 */
    private val text: (res: Int, args: Array<out Any?>) -> String,
    /** 会话库体（SQLite 底座后接上）；null = 本机没有库，作废通道跳过它。 */
    private val chatDbFile: File? = null,
    /** 会话库口令 blob（钥源；形态跟库头走）：作废时连带删。 */
    private val chatDbKeyFile: File? = null,
    /** 记忆库体；null = 本机没有库，作废通道跳过它。 */
    private val memoryDbFile: File? = null,
    /** 记忆库口令 blob（钥源）：作废时连带删。 */
    private val memoryDbKeyFile: File? = null,
    /** 知识库体；null = 本机没有库，作废通道跳过它。 */
    private val knowledgeDbFile: File? = null,
    /** 知识库口令 blob（钥源）：作废时连带删。 */
    private val knowledgeDbKeyFile: File? = null,
    /** 库级转换的独占闸（关连接跑文件手术）；null = 未接，带库步会明确报错而非静默跳过。 */
    private val dbGate: DbRekeyGate? = null,
    /** 库级转换执行器（sqlite_export 手术）；null = 未接，同上。 */
    private val dbConverter: DbRekeyConverter? = null,
) {

    companion object {
        private const val PROGRESS_FILE = "at_rest_migration.json"
        const val STEP_SETTINGS = "settings"
        const val STEP_MEMORY = "memory"
        const val STEP_KNOWLEDGE = "knowledge"
        const val STEP_CHAT = "chat"
        // 小库在前、最大的会话库殿后：进度条前段走得快，中断时损失面也小
        private val STEPS_ENABLE = listOf(STEP_SETTINGS, STEP_MEMORY, STEP_KNOWLEDGE, STEP_CHAT)
        private val STEPS_DISABLE = listOf(STEP_CHAT, STEP_KNOWLEDGE, STEP_MEMORY, STEP_SETTINGS)
    }

    /** 遗留进度（崩溃/被杀后 UI 用来提示"上次转换没走完"）。 */
    fun pendingProgress(): MigrationProgress? = readProgress()

    suspend fun enable(onStep: (String) -> Unit = {}): Int = run(MigrationDirection.ENABLE, onStep)

    suspend fun disable(onStep: (String) -> Unit = {}): Int = run(MigrationDirection.DISABLE, onStep)

    /**
     * 密钥不可解时的明示通道：**旧数据作废**（封形 A 的"故障格"处置，不做第二套密码栈、不假装能救）。
     * 删掉密文文件与各密态库三件套、清掉解不开的 API Key、关掉总开关、清进度标记。返回作废的条目数。
     *
     * 只有调用方拿到用户点名确认后才该走到这里——它不可逆。删库前先过库闸把连接
     * 独占关掉：不再留"删的是目录项、后续写落失联 inode"的窗口（原留档边界由此收窄）。
     */
    suspend fun discardEncryptedData(): Int {
        var discarded = 0
        listOf(chatFile, memoryFile).forEach { file ->
            if (file.isFile && CipherFileFormat.isEncryptedFile(file)) {
                if (file.delete()) discarded++ else throw MigrationRejectedException(text(R.string.migrator_delete_failed_fmt, arrayOf(file.name)))
            }
        }
        // 密态会话库随「旧数据作废」一起走：库体与 wal/shm 侧车连带口令档整组删掉，各计一条。
        quiesceForDiscard(chatDbFile)
        if (discardDbTriple(chatDbFile, chatDbKeyFile)) discarded++
        quiesceForDiscard(memoryDbFile)
        if (discardDbTriple(memoryDbFile, memoryDbKeyFile)) discarded++
        quiesceForDiscard(knowledgeDbFile)
        if (discardDbTriple(knowledgeDbFile, knowledgeDbKeyFile)) discarded++
        if (ValueCipher.isEncoded(apiKeySettings.peekRawStored())) {
            apiKeySettings.rewriteStored { "" }
            discarded++
        }
        apiKeySettings.atRestEnabled = false
        runCatching { progressFile().delete() }
        return discarded
    }

    /** 作废前置：过库闸把该库的在途连接关掉。闸未接（测试/无库装配）就跳过，删照删。 */
    private suspend fun quiesceForDiscard(dbFile: File?) {
        val gate = dbGate ?: return
        val file = dbFile ?: return
        gate.quiesced(file) {}
    }

    /** 开关与存量是否一致（不一致=转换被打断过，UI 提示"再应用一次"）。 */
    fun isConsistent(): Boolean {
        if (pendingProgress() != null) return false
        val enabled = apiKeySettings.atRestEnabled
        return matchesFile(chatFile, enabled) &&
            matchesFile(memoryFile, enabled) &&
            matchesValue(apiKeySettings.peekRawStored(), enabled) &&
            matchesDb(chatDbFile, enabled) &&
            matchesDb(memoryDbFile, enabled) &&
            matchesDb(knowledgeDbFile, enabled)
    }

    /**
     * 作废一路密态库的「库体三件套 + 口令档」。@return 是否真的删了东西（计一条用）。
     * 口令 blob 不在场 = 这路库不是密态，不动它。
     */
    private fun discardDbTriple(dbFile: File?, keyFile: File?): Boolean {
        if (dbFile == null || keyFile?.isFile != true) return false
        val sidecars = listOf(
            dbFile,
            File(dbFile.path + "-wal"),
            File(dbFile.path + "-shm"),
            keyFile,
        )
        var removedAny = false
        sidecars.forEach { target ->
            if (target.isFile) {
                if (!target.delete()) {
                    throw MigrationRejectedException(text(R.string.migrator_delete_failed_fmt, arrayOf(target.name)))
                }
                removedAny = true
            }
        }
        return removedAny
    }

    /** 不存在的文件不参与判据（没数据就没不一致可言）。 */
    private fun matchesFile(file: File, enabled: Boolean): Boolean =
        !file.isFile || CipherFileFormat.isEncryptedFile(file) == enabled

    /** 未配置（空串）同理不参与——encode 对空串本来就不产密文。 */
    private fun matchesValue(stored: String, enabled: Boolean): Boolean =
        stored.isEmpty() || ValueCipher.isEncoded(stored) == enabled

    /**
     * 库的形态判据：库体不在（或空）不参与——下次开库按 `blob 在 || 开关` 定建库形态，
     * 与开关一致性由建库那刻兜住。库体在就看头 16 字节（明文魔数 = 明态），不看钥档。
     */
    private fun matchesDb(dbFile: File?, enabled: Boolean): Boolean =
        dbFile == null || !hasBody(dbFile) || DbForms.isCipherish(dbFile) == enabled

    /** 库体在场判据：文件在且非空（0 字节对 SQLite 等于"还没有库"）。 */
    private fun hasBody(dbFile: File): Boolean = dbFile.isFile && dbFile.length() > 0L

    /** 盘上有没有任何密文形态（文件头、`k1:` 值、密态库体或任一钥档）——空操作判据用。钥档单算：孤儿 blob 也要有跑一次 disable 来清的机会。 */
    private fun anythingCipherish(): Boolean =
        CipherFileFormat.isEncryptedFile(chatFile) ||
            CipherFileFormat.isEncryptedFile(memoryFile) ||
            ValueCipher.isEncoded(apiKeySettings.peekRawStored()) ||
            listOf(
                chatDbFile to chatDbKeyFile,
                memoryDbFile to memoryDbKeyFile,
                knowledgeDbFile to knowledgeDbKeyFile,
            ).any { (db, key) -> (db != null && DbForms.isCipherish(db)) || key?.isFile == true }

    // ── 内部 ──────────────────────────────────────────

    private suspend fun run(direction: MigrationDirection, onStep: (String) -> Unit): Int {
        val progress = readProgress()
        if (progress != null && progress.direction != direction) {
            throw MigrationRejectedException(text(R.string.migrator_reverse_in_progress_fmt, arrayOf(progress.direction)))
        }
        // 同方向重跑是幂等的（逐文件各归一态），所以"开关已经是这个态"不是拒绝理由——
        // 不一致收敛（UI 的"再应用一次"）走的就是这条路。只有"关着且盘上没有密文"才是空操作。
        if (progress == null && direction == MigrationDirection.DISABLE &&
            !apiKeySettings.atRestEnabled && !anythingCipherish()
        ) {
            return 0
        }
        // 启用方向必须先有钥：真机初装时 Keystore 里根本没有这把钥（encryptCipher 会直接 require 失败），
        // 而 JVM 假 provider 自带来钥，把这一格盖了整整一轮。
        if (direction == MigrationDirection.ENABLE) {
            val provider = crypto.provider()
            if (!provider.keyExists() && anythingCipherish()) {
                throw MigrationRejectedException(text(R.string.migrator_key_missing_cipher_present, emptyArray()))
            }
            try {
                provider.ensureKey()
            } catch (e: Exception) {
                throw MigrationRejectedException(
                    text(R.string.migrator_keystore_generate_failed_fmt, arrayOf(e.message ?: e.javaClass.simpleName))
                )
            }
        }
        var done = progress?.doneSteps ?: emptySet()
        val steps = if (direction == MigrationDirection.ENABLE) STEPS_ENABLE else STEPS_DISABLE
        if (direction == MigrationDirection.DISABLE) {
            apiKeySettings.atRestEnabled = false // 开关先关：还原期间的新写入直接落明文
        }
        writeProgress(direction, done)

        for (step in steps.filterNot { it in done }) {
            runStep(direction, step)
            done += step
            writeProgress(direction, done)
            onStep(step)
        }
        if (direction == MigrationDirection.ENABLE) {
            // 三路都落密文后才翻；续传时设置步已在 done 集里，这里照样补得上终态
            apiKeySettings.atRestEnabled = true
        }
        runCatching { progressFile().delete() }
        return steps.size
    }

    private suspend fun runStep(direction: MigrationDirection, step: String) {
        val toCipher = direction == MigrationDirection.ENABLE
        val provider = crypto.provider()
        when (step) {
            STEP_SETTINGS -> {
                val stored = apiKeySettings.peekRawStored()
                if (toCipher && !ValueCipher.isEncoded(stored)) {
                    apiKeySettings.rewriteStored { ValueCipher.encode(it, provider) }
                } else if (!toCipher && ValueCipher.isEncoded(stored)) {
                    apiKeySettings.rewriteStored { ValueCipher.decode(it, provider) }
                }
            }
            STEP_MEMORY -> {
                migrateFile(memoryFile, toCipher, "${memoryFile.name}.enc.tmp")
                rekeyDb(memoryDbFile, memoryDbKeyFile, toCipher)
            }
            STEP_KNOWLEDGE -> rekeyDb(knowledgeDbFile, knowledgeDbKeyFile, toCipher)
            STEP_CHAT -> {
                migrateFile(chatFile, toCipher, "${chatFile.name}.enc.tmp")
                rekeyDb(chatDbFile, chatDbKeyFile, toCipher)
            }
        }
    }

    /**
     * 单库的明文 ↔ SQLCipher 库级转换（幂等，中断可续）：
     *
     * - 库体不在/空：启用向无事可做（下次开库按新形态建）；还原向顺手清孤儿钥档。
     * - 已在目标形态：还原向清孤儿钥档（换库后崩溃窗口的残留）；启用向要求钥档在场
     *   （密库无钥是 keyMissing 格，转换器救不了，明示拒绝让作废通道接手）。
     * - 密态库没钥档（还原向）：解不开，明示拒绝——同上归作废通道。
     * - 真要转换：持库闸独占（连接关掉）跑 [DbRekeyConverter.convert]。
     */
    private suspend fun rekeyDb(dbFile: File?, keyFile: File?, toCipher: Boolean) {
        if (dbFile == null) return
        if (!hasBody(dbFile)) {
            if (!toCipher) keyFile?.delete()
            return
        }
        val cipherish = DbForms.isCipherish(dbFile)
        if (toCipher && cipherish) {
            if (keyFile?.isFile != true) {
                throw MigrationRejectedException(text(R.string.migrator_key_missing_cipher_present, emptyArray()))
            }
            return
        }
        if (!toCipher && !cipherish) {
            keyFile?.delete()
            return
        }
        if (!toCipher && keyFile?.isFile != true) {
            throw MigrationRejectedException(
                text(R.string.migrator_decrypt_aborted_fmt, arrayOf(dbFile.name, "key blob missing"))
            )
        }
        val gate = dbGate ?: error("库闸未接线，拒绝无闸转换：${dbFile.name}")
        val converter = dbConverter ?: error("库转换器未接线：${dbFile.name}")
        val key = keyFile ?: error("库钥档未接线：${dbFile.name}")
        try {
            gate.quiesced(dbFile) { converter.convert(dbFile, key, toCipher) }
        } catch (e: KeyUnavailableException) {
            throw MigrationRejectedException(
                text(R.string.migrator_decrypt_aborted_fmt, arrayOf(dbFile.name, e.message ?: ""))
            )
        } catch (e: MigrationRejectedException) {
            throw e
        } catch (e: Exception) {
            throw MigrationRejectedException(
                text(R.string.migrator_rekey_failed_fmt, arrayOf(dbFile.name, e.message ?: e.javaClass.simpleName))
            )
        }
    }

    private fun migrateFile(target: File, toCipher: Boolean, tmpName: String) {
        if (!target.isFile) return
        val encrypted = CipherFileFormat.isEncryptedFile(target)
        if (toCipher && !encrypted) {
            val reason = crypto.tryWrite(target, tmpName, target.readBytes())
            if (reason != null) throw MigrationRejectedException(text(R.string.migrator_encrypt_failed_fmt, arrayOf(target.name, reason)))
        } else if (!toCipher && encrypted) {
            val plain = try {
                crypto.readPlain(target)
            } catch (e: KeyUnavailableException) {
                throw MigrationRejectedException(text(R.string.migrator_decrypt_aborted_fmt, arrayOf(target.name, e.message ?: "")))
            }
            val tmp = File(target.parentFile, tmpName)
            tmp.writeBytes(plain)
            if (!tmp.renameTo(target)) {
                target.delete()
                if (!tmp.renameTo(target)) throw MigrationRejectedException(text(R.string.migrator_swap_failed_fmt, arrayOf(target.name)))
            }
        }
    }

    private fun AtRestCrypto.provider(): DataKeyProvider =
        (this as ProviderExposing).provider

    private fun progressFile() = File(dir, PROGRESS_FILE)

    private fun readProgress(): MigrationProgress? = runCatching {
        val text = progressFile().readText()
        val direction = MigrationDirection.valueOf(
            Regex("\"direction\":\"(ENABLE|DISABLE)\"").find(text)?.groupValues?.get(1) ?: return null
        )
        val done = Regex("\"(settings|memory|knowledge|chat)\"").findAll(text).map { it.value.trim('"') }.toSet()
        MigrationProgress(direction, done)
    }.getOrNull()

    /** 标记目录在真机上是"首次转换时才存在"的（cacheDir 下我们自己的子目录），所以这里必须自己造。 */
    private fun writeProgress(direction: MigrationDirection, done: Set<String>) {
        if (!dir.isDirectory && !dir.mkdirs()) {
            throw MigrationRejectedException(text(R.string.migrator_progress_dir_failed_fmt, arrayOf(dir.path)))
        }
        val body = """{"direction":"$direction","done":[${done.joinToString(",") { "\"$it\"" }}]}"""
        progressFile().writeText(body)
    }
}

data class MigrationProgress(val direction: MigrationDirection, val doneSteps: Set<String>)

/** 暴露底层密钥档的加密实现——值级迁移与编排要用同一把钥。 */
interface ProviderExposing {
    val provider: DataKeyProvider
}
