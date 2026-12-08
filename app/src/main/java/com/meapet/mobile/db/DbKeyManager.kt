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

import android.util.Log
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import com.meapet.mobile.security.CipherFileFormat
import com.meapet.mobile.security.DataKeyProvider
import com.meapet.mobile.security.KeyUnavailableException
import java.io.File
import java.security.SecureRandom

/**
 * 库口令管理：Keystore 密钥**不可导出**，不能直接当 SQLCipher 口令，
 * 所以走「随机口令 + Keystore 包裹成 blob 文件」的两层：
 * 首次建库生成 32 字节随机口令，用 [DataKeyProvider] 加密后落 blob 档；开库时解包。
 * Keystore 密钥不在场或 blob 解不开 → 抛 [KeyUnavailableException]，
 * 与文件形态的「密钥档」同一语义（数据留在盘上，调用方按空数据处置，**不毁库**）。
 *
 * blob 的形态就是 [CipherFileFormat]（自描述、带 IV 与认证标签）——不另造第二套封装。
 * 每个库各有一份口令档（会话库与记忆库不共钥），实例按 [keyFile] 区分。
 */
class DbKeyManager(private val keyFile: File, private val provider: DataKeyProvider) {

    /**
     * 取口令；没有就生成并落档。**只在密钥可用时返回**：
     * Keystore 密钥不在场（新造会作废旧 blob，读取路径永不生成）或 blob 解不开，一律抛档。
     */
    fun getOrCreatePassphrase(): ByteArray {
        if (keyFile.isFile) {
            return try {
                CipherFileFormat.decodeFile(keyFile, provider)
            } catch (e: KeyUnavailableException) {
                throw e
            } catch (e: Exception) {
                throw KeyUnavailableException("会话库密钥档解不开：${e.message ?: e.javaClass.simpleName}")
            }
        }
        val passphrase = ByteArray(PASSPHRASE_BYTES).also { SecureRandom().nextBytes(it) }
        try {
            requireNotNull(keyFile.parentFile).mkdirs()
            // 与正式数据同一套原子替换：写临时档再改名，避免半截 blob 被当成真钥
            val tmp = File(keyFile.parentFile, "${keyFile.name}.tmp")
            CipherFileFormat.encodeToFile(passphrase, provider, tmp)
            if (!tmp.renameTo(keyFile)) {
                tmp.delete()
                if (!tmp.renameTo(keyFile)) throw java.io.IOException("blob rename failed")
            }
        } catch (e: Exception) {
            throw KeyUnavailableException("会话库密钥档写不进去：${e.message ?: e.javaClass.simpleName}")
        }
        Log.i(TAG, "Created chat DB key blob")
        return passphrase
    }

    companion object {
        private const val TAG = "DbKeyManager"
        private const val PASSPHRASE_BYTES = 32

        /** 口令 blob 档名（落在数据库同目录 `databases/` 下，与库体一起备份/作废）。 */
        const val KEY_BLOB_NAME = "meapet_chat_db.key"

        /** 记忆库的口令 blob 档名——与 [KEY_BLOB_NAME] 分档，两库不共钥。 */
        const val MEMORY_KEY_BLOB_NAME = "meapet_memory_db.key"

        /** 知识库的口令 blob 档名——三库各持各钥，丢一把不牵连另两把。 */
        const val KNOWLEDGE_KEY_BLOB_NAME = "meapet_knowledge_db.key"

        /** 记事本库的口令 blob 档名——与会话/记忆/知识三库都不共钥。 */
        const val NOTES_KEY_BLOB_NAME = "meapet_notes_db.key"
    }
}

/**
 * 「拒绝开库」的 openHelperFactory：密态库的口令拿不到时，与其让 Room 以明文方式
 * 摸一个密文文件（或反过来造出与开关相矛盾的明文库），不如把「打不开」做成开库时的
 * 明确异常——加载路径按空信封处置、写路径如实失败，盘上数据原样保留。
 */
class RefusingOpenHelperFactory(private val reason: String) : SupportSQLiteOpenHelper.Factory {
    override fun create(configuration: SupportSQLiteOpenHelper.Configuration): SupportSQLiteOpenHelper =
        RefusingOpenHelper(reason)

    private class RefusingOpenHelper(private val reason: String) : SupportSQLiteOpenHelper {
        override val databaseName: String get() = "unreadable"
        override fun setWriteAheadLoggingEnabled(enabled: Boolean) {}
        override val writableDatabase: SupportSQLiteDatabase
            get() = throw KeyUnavailableException(reason)
        override val readableDatabase: SupportSQLiteDatabase
            get() = throw KeyUnavailableException(reason)
        override fun close() {}
    }
}
