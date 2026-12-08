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

package com.meapet.mobile.diary

import android.util.Log
import com.meapet.mobile.security.AtRestCrypto
import com.meapet.mobile.security.CipherFileFormat
import com.meapet.mobile.security.KeyUnavailableException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import java.io.File

/** 桌宠在主体交互里说的一句话（取诗气泡等）。气泡说完就散，这里留痕给日记素材用。 */
@Serializable
data class PetUtterance(val ts: Long, val text: String)

/**
 * 桌宠出口话的落痕（素材路⑤改判后的唯一新增存储，人裁 2026-11-20）。
 *
 * 收录判据是**交互落在谁身上**：与「桌宠」这个主体的交互才收（单击取诗——主人唤的是
 * 桌宠、应答的是桌宠），部件操作（拖动/捏合/开关菜单）不是主体经历，与此无关。
 * 收的形状是「桌宠说的话」而非原始素材——识屏的模型回复住在聊天记录里由采集器照收，
 * 不经过这里；取诗气泡不落任何盘，说完就散，所以只有它需要这个落痕。
 *
 * 纯素材不是真值：日记落库后它没用，滚动保留 [RETENTION_DAYS] 天（补记窗口以日记库
 * 为锚，不以此处为锚）。存储照记忆同形：JSON + mutex + tmp+rename 原子替换 + 可选静态加密。
 */
class PetUtteranceLog(
    private val dir: File,
    private val crypto: AtRestCrypto? = null,
) {
    private val mutex = Mutex()
    private val utterances = mutableListOf<PetUtterance>()

    /** 是否已从磁盘加载过（成功或损坏丢弃均算完成）。 */
    private var loaded = false

    private val file: File get() = File(dir, FILE_NAME)

    suspend fun add(text: String, now: Long = System.currentTimeMillis()) {
        if (text.isBlank()) return
        mutex.withLock {
            ensureLoadedLocked()
            utterances.add(PetUtterance(ts = now, text = text))
            pruneLocked(now)
            persistLocked()
        }
    }

    /** 时间窗取（`[fromInclusive, toExclusive)`，与聊天/记忆两路同口径），按时间升序——日记素材按当天窗口来拿。 */
    suspend fun between(fromInclusive: Long, toExclusive: Long): List<PetUtterance> = mutex.withLock {
        ensureLoadedLocked()
        utterances.filter { it.ts >= fromInclusive && it.ts < toExclusive }.sortedBy { it.ts }
    }

    /** 最早一条的时刻（空 = null）：空库初始化的起点探针之一。 */
    suspend fun earliestTs(): Long? = mutex.withLock {
        ensureLoadedLocked()
        utterances.minOfOrNull { it.ts }
    }

    private fun pruneLocked(now: Long) {
        val cutoff = now - RETENTION_DAYS * 24L * 60 * 60 * 1000
        utterances.removeAll { it.ts < cutoff }
    }

    private fun ensureLoadedLocked() {
        if (loaded) return
        loaded = true
        if (!file.exists()) return
        val text = try {
            decodeTextLocked(file)
        } catch (e: KeyUnavailableException) {
            Log.e(TAG, "Utterance log is encrypted but key is unavailable; kept untouched", e)
            return
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Failed to read utterance log, backing up corrupted file", e)
            backupCorruptedFileLocked()
            return
        }
        try {
            utterances.clear()
            utterances.addAll(json.decodeFromString<List<PetUtterance>>(text))
        } catch (e: Exception) {
            Log.e(TAG, "Failed to parse utterance log, backing up corrupted file", e)
            backupCorruptedFileLocked()
        }
    }

    private fun decodeTextLocked(target: File): String {
        val encrypted = CipherFileFormat.isEncryptedFile(target)
        val crypto = this.crypto
        if (encrypted && crypto == null) {
            throw KeyUnavailableException("出口话文件是密文，但本机未接常驻解密")
        }
        if (encrypted) return requireNotNull(crypto).readPlain(target).decodeToString()
        return target.readText()
    }

    private fun persistLocked() {
        try {
            val text = json.encodeToString(utterances.toList())
            dir.mkdirs()
            val crypto = this.crypto
            if (crypto != null && crypto.enabled) {
                val reason = crypto.tryWrite(file, "$FILE_NAME.enc.tmp", text.encodeToByteArray())
                if (reason != null) Log.e(TAG, "Failed to persist encrypted utterances: $reason")
                return
            }
            val tmp = File(dir, "$FILE_NAME.tmp")
            tmp.writeText(text)
            if (!tmp.renameTo(file)) {
                file.delete()
                if (!tmp.renameTo(file)) Log.e(TAG, "Failed to replace utterance log file")
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to persist utterances", e)
        }
    }

    private fun backupCorruptedFileLocked() {
        try {
            val backup = File(dir, "$FILE_NAME.corrupt")
            if (backup.exists()) backup.delete()
            if (!file.renameTo(backup)) file.delete()
        } catch (e: Exception) {
            Log.w(TAG, "Failed to back up corrupted utterance log", e)
        }
    }

    private companion object {
        private const val TAG = "PetUtteranceLog"
        private const val FILE_NAME = "meapet_pet_utterances.json"

        /** 滚动保留天数：覆盖日切补记窗口足够，纯素材不留长档。 */
        private const val RETENTION_DAYS = 7

        private val json = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }
    }
}
