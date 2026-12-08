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
import com.meapet.mobile.security.CipherFileFormat
import com.meapet.mobile.security.DataKeyProvider
import com.meapet.mobile.security.DbForms
import com.meapet.mobile.security.DbRekeyConverter
import java.io.File
import java.io.IOException

/**
 * SQLCipher 官方配方（sqlcipher_export）的双向库形态转换。真机/仪器侧专用——
 * JVM 进不了（native 库；Robolectric 的 loadLibrary 假成功见 RoomDaoRobolectricTest 的边界钉）。
 *
 * 启用：明态开库（null 口令）→ ATTACH tmp KEY "x'hex'" → export → 拷 user_version
 * → 头验 → swap（blob 已由 get-or-create 先于转换落档）。
 * 还原：blob 解出 32B 口令 → 密态开库 → ATTACH tmp KEY ''（空 = 明文靶）→ export
 * → 头验 → swap → **最后**删 blob（先删再崩 = 密库没钥，掉进作废格）。
 *
 * swap 前真钥实开一遍（换血前试探）：头验挡不住「密态但钥不对」（仪器侧实测钉过：
 * 挂钥形式错时头验照样过、真钥打不开），实开读不通就砸在 swap 前，旧库原样可重跑。
 *
 * 两条保守选择（仪器侧复验格）：sqlcipher_export 用 rawExecSQL 跑（官方配方同款）；
 * 转换连接上关 cipher_memory_security——明文靶 ATTACH 写入与内存安全模式的兼容性
 * 未经证实，专用短命连接内 off 掉。
 *
 * user_version 显式拷贝：export 不保证带它，而那是 Room 的 schema 版本号——
 * 丢了 Room 会当版本回退报迁移缺失。
 */
class SqlCipherDbRekeyConverter(private val provider: DataKeyProvider) : DbRekeyConverter {

    override fun convert(dbFile: File, keyFile: File, toCipher: Boolean) {
        System.loadLibrary("sqlcipher")
        val passphrase: ByteArray = if (toCipher) {
            DbKeyManager(keyFile, provider).getOrCreatePassphrase()
        } else {
            CipherFileFormat.decodeFile(keyFile, provider)
        }
        val tmp = File(requireNotNull(dbFile.parentFile), "${dbFile.name}.rekey.tmp")
        tmp.delete()
        val source = net.zetetic.database.sqlcipher.SQLiteDatabase.openOrCreateDatabase(
            dbFile.path,
            if (toCipher) null else passphrase,
            null,
            null,
        )
        try {
            source.execSQL("PRAGMA cipher_memory_security = OFF")
            // 挂钥形式判决（仪器侧 2026-11-19 四格诊断，DIAG_ATTACH）：本构建（net.zetetic
            // sqlcipher-android）对 KEY "x'hex'" 双引号形式不做 hex 解码——整串当裸口令，
            // 头验照样过、真钥永远打不开；裸 blob 字面量 KEY x'hex' 才按原始字节生效。
            val keyClause = if (toCipher) "KEY x'${passphrase.toHex()}'" else "KEY ''"
            source.rawExecSQL("ATTACH DATABASE '${tmp.path}' AS rekey $keyClause")
            source.rawExecSQL("SELECT sqlcipher_export('rekey')")
            source.rawQuery("PRAGMA user_version", null).use { cursor ->
                if (cursor.moveToFirst()) {
                    source.execSQL("PRAGMA rekey.user_version = ${cursor.getInt(0)}")
                }
            }
            source.rawExecSQL("DETACH DATABASE rekey")
        } finally {
            source.close()
        }
        val shapeOk = if (toCipher) DbForms.isCipherish(tmp) else DbForms.isPlaintext(tmp)
        if (!shapeOk) {
            tmp.delete()
            throw IOException("rekey tmp 头验不过（目标形态不是${if (toCipher) "密态" else "明态"}）：${dbFile.name}")
        }
        // 头验只挡形态，挡不住「密态但钥不对」——swap 前用目标钥实开试探一把，
        // 读不通就砸在 swap 前：旧库原样、可重跑，绝不落一个自己都打不开的库。
        try {
            net.zetetic.database.sqlcipher.SQLiteDatabase.openOrCreateDatabase(
                tmp.path,
                if (toCipher) passphrase else null,
                null,
                null,
            ).use { probe ->
                probe.rawQuery("SELECT count(*) FROM sqlite_schema", null).use { it.moveToFirst() }
            }
        } catch (e: Exception) {
            tmp.delete()
            throw IOException("rekey tmp 换血前实开失败（目标钥读不通，旧库未动）：${dbFile.name}：${e.message ?: e.javaClass.simpleName}")
        }
        File(dbFile.path + "-wal").delete()
        File(dbFile.path + "-shm").delete()
        if (!tmp.renameTo(dbFile)) {
            dbFile.delete()
            if (!tmp.renameTo(dbFile)) throw IOException("rekey swap 失败：${dbFile.name}")
        }
        if (!toCipher) keyFile.delete()
        Log.i(TAG, "DB rekey ${if (toCipher) "→ cipher" else "→ plaintext"} done: ${dbFile.name}")
    }

    private fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }

    private companion object {
        const val TAG = "DbRekey"
    }
}
