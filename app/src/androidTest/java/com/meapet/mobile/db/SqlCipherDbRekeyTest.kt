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

import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import com.meapet.mobile.security.DbForms
import com.meapet.mobile.security.KeystoreDataKeyProvider
import net.zetetic.database.sqlcipher.SQLiteDatabase
import net.zetetic.database.sqlcipher.SupportOpenHelperFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.io.File
import java.io.FileInputStream

/**
 * 库级转换的仪器侧复验格（sqlite-storage-migration 第四刀）。
 *
 * JVM 侧钉的是编排判据（假 converter）；这里用真 [SqlCipherDbRekeyConverter] +
 * 真 Keystore 钉六个 API 机制格：
 * 1. 真转换器启用向：明文 Room 库 → 密态，blob 钥开回数据原样；
 * 2. 还原向回来仍是明文库、钥档清掉；
 * 3. Room 的 user_version 穿过转换存活（sqlcipher_export 不保证，转换器补写）；
 * 4. 空口令 openOrCreateDatabase：明文库能开、密库不能开（形态判断的 API 地基）；
 * 5. `KEY x'hex'` 挂接与 [SupportOpenHelperFactory] 吃同一份口令字节互认；
 * 6. `cipher_memory_security = OFF` 下明文靶库挂接可写（转换器还原向的操作序列）。
 */
class SqlCipherDbRekeyTest {

    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    /**
     * 独立测试别名，不碰主应用的真钥（同别名会被主应用当成自己的钥接着用）。
     * 转换器契约假定钥在场（生产里 AtRestMigrator.enable 动步前先 ensureKey）——
     * 新装应用的 Keystore 命名空间是空的，测试进程必须自己补这一步。
     */
    private val provider = KeystoreDataKeyProvider(TEST_ALIAS)

    @Before
    fun ensureTestKey() {
        provider.ensureKey()
    }

    private fun freshDbFile(name: String): File {
        val f = context.getDatabasePath(name)
        f.parentFile?.mkdirs()
        f.delete()
        File(f.path + "-wal").delete()
        File(f.path + "-shm").delete()
        return f
    }

    private fun keyFileFor(dbFile: File) = File(requireNotNull(dbFile.parentFile), dbFile.name + ".key")

    /** 明文库种两行（中英文混合，给读回比对留指纹）。 */
    private fun seedPlain(file: File) {
        val db = Room.databaseBuilder(context, ProbeDb::class.java, file.name)
            .allowMainThreadQueries()
            .build()
        try {
            val now = System.currentTimeMillis()
            db.dao().insert(ProbeRow(content = "转换前的一行——库存", ts = now))
            db.dao().insert(ProbeRow(content = "another row to survive", ts = now - 1_000))
        } finally {
            db.close()
        }
    }

    /** 用 blob 档上的口令把密库经 Room 开回，读行数与内容。 */
    private fun readBackWithBlobKey(file: File, keyFile: File): Pair<Int, String> {
        System.loadLibrary("sqlcipher")
        val passphrase = DbKeyManager(keyFile, provider).getOrCreatePassphrase()
        val db = Room.databaseBuilder(context, ProbeDb::class.java, file.name)
            .openHelperFactory(SupportOpenHelperFactory(passphrase))
            .allowMainThreadQueries()
            .build()
        try {
            val rows = db.dao().range(Long.MIN_VALUE, Long.MAX_VALUE)
            return rows.size to rows.joinToString("|") { it.content }
        } finally {
            db.close()
        }
    }

    @Test
    fun enableViaRealConverter_dataSurvives_reopenWithBlobKey() {
        System.loadLibrary("sqlcipher")
        val file = freshDbFile("rekey_enable.db")
        val keyFile = keyFileFor(file).apply { delete() }
        seedPlain(file)
        assertTrue("前提：种库是明文", DbForms.isPlaintext(file))

        SqlCipherDbRekeyConverter(provider).convert(file, keyFile, toCipher = true)

        assertFalse("转换后不得还是明文头", DbForms.isPlaintext(file))
        assertTrue("钥档必须已落盘（转换器先落钥后手术）", keyFile.isFile)
        val (count, content) = readBackWithBlobKey(file, keyFile)
        assertEquals(2, count)
        assertTrue(content.contains("转换前的一行——库存"))
        assertTrue(content.contains("another row to survive"))
    }

    @Test
    fun disableViaRealConverter_returnsToPlaintextReadable() {
        System.loadLibrary("sqlcipher")
        val file = freshDbFile("rekey_disable.db")
        val keyFile = keyFileFor(file).apply { delete() }
        seedPlain(file)
        val converter = SqlCipherDbRekeyConverter(provider)
        converter.convert(file, keyFile, toCipher = true)

        converter.convert(file, keyFile, toCipher = false)

        assertTrue("还原后必须是明文头", DbForms.isPlaintext(file))
        assertFalse("还原后钥档必须清掉", keyFile.exists())
        val db = Room.databaseBuilder(context, ProbeDb::class.java, file.name)
            .allowMainThreadQueries()
            .build()
        try {
            assertEquals(2, db.dao().count())
        } finally {
            db.close()
        }
    }

    /** Room 的 schema 版本号（user_version）穿过转换存活——export 不保证，靠转换器显式补写。 */
    @Test
    fun userVersionSurvivesConversion() {
        System.loadLibrary("sqlcipher")
        val file = freshDbFile("rekey_version.db")
        val keyFile = keyFileFor(file).apply { delete() }
        seedPlain(file)
        SQLiteDatabase.openOrCreateDatabase(file.path, null as ByteArray?, null, null).use { plain ->
            plain.rawQuery("PRAGMA user_version").use { c ->
                c.moveToFirst()
                assertEquals("前提：Room 建库把版本写进了库头", 1, c.getInt(0))
            }
        }

        SqlCipherDbRekeyConverter(provider).convert(file, keyFile, toCipher = true)

        val passphrase = DbKeyManager(keyFile, provider).getOrCreatePassphrase()
        SQLiteDatabase.openOrCreateDatabase(file.path, passphrase, null, null).use { cipher ->
            cipher.rawQuery("PRAGMA user_version").use { c ->
                c.moveToFirst()
                assertEquals("转换后版本号必须原样", 1, c.getInt(0))
            }
        }
    }

    /** 空口令 = 明文开库：明文库能开；密库上同口令开库必须失败（惰性，查询时炸）。 */
    @Test
    fun nullPasswordOpensPlaintext_only() {
        System.loadLibrary("sqlcipher")
        val file = freshDbFile("rekey_nullpw.db")
        val keyFile = keyFileFor(file).apply { delete() }
        seedPlain(file)
        SQLiteDatabase.openOrCreateDatabase(file.path, null as ByteArray?, null, null).use {
            it.rawQuery("SELECT COUNT(*) FROM probe").use { c ->
                c.moveToFirst()
                assertEquals(2, c.getInt(0))
            }
        }

        SqlCipherDbRekeyConverter(provider).convert(file, keyFile, toCipher = true)

        // 实测（2026-11-19 真机）：密库 + 空口令在**开库时**就炸（journal_mode 预编译时
        // 头检不过），不是设计预想的查询时惰性炸——开与查一并包进期待失败里。
        try {
            val cipherAsPlain = SQLiteDatabase.openOrCreateDatabase(file.path, null as ByteArray?, null, null)
            try {
                cipherAsPlain.rawQuery("SELECT COUNT(*) FROM probe").use { c ->
                    c.moveToFirst()
                    fail("密库用空口令竟然查出了 ${c.getInt(0)} 行")
                }
            } finally {
                cipherAsPlain.close()
            }
        } catch (expected: Exception) {
            assertTrue("必须是开库/查询类失败：${expected.javaClass.simpleName}", expected !is AssertionError)
        }
    }

    /** `KEY x'hex'`（裸 blob 字面量，转换器挂接用的形状）与 [SupportOpenHelperFactory] 吃同一份口令必须互认。 */
    @Test
    fun hexAttachKeyMatchesSupportOpenHelperFactory() {
        System.loadLibrary("sqlcipher")
        val file = freshDbFile("rekey_hex.db")
        val keyFile = keyFileFor(file).apply { delete() }
        seedPlain(file)
        SqlCipherDbRekeyConverter(provider).convert(file, keyFile, toCipher = true)
        val passphrase = DbKeyManager(keyFile, provider).getOrCreatePassphrase()

        val hex = passphrase.joinToString("") { "%02x".format(it) }
        val scratch = freshDbFile("rekey_hex_host.db")
        SQLiteDatabase.openOrCreateDatabase(scratch.path, null as ByteArray?, null, null).use { host ->
            host.execSQL("ATTACH DATABASE '${file.path}' AS probe2 KEY x'$hex'")
            host.rawQuery("SELECT COUNT(*) FROM probe2.probe").use { c ->
                c.moveToFirst()
                assertEquals("x'hex' 挂接读数必须等于库内行数", 2, c.getInt(0))
            }
            host.execSQL("DETACH DATABASE probe2")
        }
        scratch.delete()

        val (count, _) = readBackWithBlobKey(file, keyFile)
        assertEquals("同一份口令字节经 SupportOpenHelperFactory 也必须读通", 2, count)
    }

    /** cipher_memory_security = OFF 下明文靶库挂接可写——转换器还原向的整段操作序列在真库上过一遍。 */
    @Test
    fun plainTargetAttachWrite_withMemorySecurityOff() {
        System.loadLibrary("sqlcipher")
        val file = freshDbFile("rekey_off.db")
        val keyFile = keyFileFor(file).apply { delete() }
        seedPlain(file)
        SqlCipherDbRekeyConverter(provider).convert(file, keyFile, toCipher = true)
        val target = File(requireNotNull(file.parentFile), "rekey_off_plain_target.db").apply { delete() }

        val passphrase = DbKeyManager(keyFile, provider).getOrCreatePassphrase()
        SQLiteDatabase.openOrCreateDatabase(file.path, passphrase, null, null).use { conn ->
            conn.execSQL("PRAGMA cipher_memory_security = OFF")
            conn.execSQL("ATTACH DATABASE '${target.path}' AS rekey KEY ''")
            conn.execSQL("CREATE TABLE rekey.t1(a TEXT)")
            conn.execSQL("INSERT INTO rekey.t1 VALUES('明文靶库写入真发生了')")
            conn.execSQL("DETACH DATABASE rekey")
        }

        SQLiteDatabase.openOrCreateDatabase(target.path, null as ByteArray?, null, null).use { plain ->
            plain.rawQuery("SELECT a FROM t1").use { c ->
                c.moveToFirst()
                assertEquals("明文靶库写入必须落得住", "明文靶库写入真发生了", c.getString(0))
            }
        }
        assertTrue("靶库必须是明文形态", DbForms.isPlaintext(target))
        target.delete()
    }

    private companion object {
        const val TEST_ALIAS = "meapet_test_rekey_probe"
    }
}
