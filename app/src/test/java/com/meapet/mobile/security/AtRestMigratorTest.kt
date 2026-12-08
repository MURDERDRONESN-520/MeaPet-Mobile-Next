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
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** 内存假档（设置路），迁移顺序与开关语义全靠它显形。 */
private class FakeApiKeySettings : ApiKeySettings {
    var stored = "sk-plain-123"
    override fun peekRawStored(): String = stored
    override suspend fun rewriteStored(transform: (String) -> String) { stored = transform(stored) }
    override var atRestEnabled: Boolean = false
}

/**
 * 双向重加密编排与幂等续传（实现案 §2 反证表第 3 格的 JVM 层；
 * 真机"杀进程续传"仍挂在该格，装机复验时一并走）。
 */
class AtRestMigratorTest {

    /** 文案桩（i18n 批E）：迁移异常文案走注入 resolver，断言钉「«R<id>»:args」形。 */
    private fun stubText(res: Int, vararg args: Any?): String = "«R$res»:" + args.joinToString(":")

    @get:Rule
    val tmp = TemporaryFolder()

    /** 密文档文案桩（i18n 批E）：两个对象单例的 resolve 由 AppContainer 注入，测试里自装自拆。 */
    @Before
    fun setUp() {
        CipherFileFormat.resolve = { res, args -> "«R$res»:" + args.joinToString(":") }
        ValueCipher.resolve = { res, args -> "«R$res»:" + args.joinToString(":") }
    }

    @After
    fun tearDown() {
        CipherFileFormat.resolve = null
        ValueCipher.resolve = null
    }

    @Test
    fun enable_encryptsAllThreePaths_andFlipsToggleLast() = runTest {
        val dir = tmp.newFolder()
        val provider = FakeDataKeyProvider()
        val settings = FakeApiKeySettings()
        val chat = File(dir, "chat.json").apply { writeText("[{\"a\":1}]") }
        val memory = File(dir, "mem.json").apply { writeText("[]") }
        val crypto = AtRestCrypto.providerBacked({ settings.atRestEnabled }, provider)
        val migrator = AtRestMigrator(File(dir, "cache").apply { mkdirs() }, chat, memory, settings, crypto, ::stubText)

        assertEquals(4, migrator.enable())
        assertTrue("聊天必须落密文", CipherFileFormat.isEncryptedFile(chat))
        assertTrue("记忆必须落密文", CipherFileFormat.isEncryptedFile(memory))
        assertTrue("API Key 必须带前缀", ValueCipher.isEncoded(settings.stored))
        assertTrue("开关最后必须为开", settings.atRestEnabled)
        assertEquals("[]", String(CipherFileFormat.decodeFile(memory, provider)))
        assertNull("完成后不留进度", migrator.pendingProgress())
        assertTrue("存量与开关一致", migrator.isConsistent())
    }

    /**
     * 真机首跑的形状：cacheDir 下我们那个子目录**还不存在**（其余测试都先 mkdirs，
     * 正好把这一格盖住了——10-21 装机就死在这里：writeText 不建父目录，ENABLE 一步没走就 ENOENT）。
     */
    @Test
    fun enable_whenMarkerDirectoryAbsent_createsIt_andProgressReadableMidRun() = runTest {
        val dir = tmp.newFolder()
        val provider = FakeDataKeyProvider()
        val settings = FakeApiKeySettings()
        val chat = File(dir, "chat.json").apply { writeText("[{\"a\":1}]") }
        val memory = File(dir, "mem.json").apply { writeText("[]") }
        val crypto = AtRestCrypto.providerBacked({ settings.atRestEnabled }, provider)
        val migrator = AtRestMigrator(File(dir, "cache/security"), chat, memory, settings, crypto, ::stubText)

        var seenMidRun: MigrationProgress? = null
        assertEquals(4, migrator.enable { seenMidRun = seenMidRun ?: migrator.pendingProgress() })
        assertNotNull("转换途中要读得到进度标记", seenMidRun)
        assertEquals(MigrationDirection.ENABLE, seenMidRun?.direction)
        assertTrue(CipherFileFormat.isEncryptedFile(chat))
        assertTrue(settings.atRestEnabled)
        assertNull(migrator.pendingProgress())
        assertTrue(migrator.isConsistent())
    }

    /** 真机初装：Keystore 里没有钥，encryptCipher 直接 require 会炸——ENABLE 必须先 ensureKey。 */
    @Test
    fun enable_onFreshKeystore_generatesKeyBeforeWritingCiphertext() = runTest {
        val dir = tmp.newFolder()
        val provider = FakeDataKeyProvider().apply { freshInstall() }
        val settings = FakeApiKeySettings()
        val chat = File(dir, "chat.json").apply { writeText("[{\"a\":1}]") }
        val memory = File(dir, "mem.json").apply { writeText("[]") }
        val crypto = AtRestCrypto.providerBacked({ settings.atRestEnabled }, provider)
        val migrator = AtRestMigrator(File(dir, "cache/security"), chat, memory, settings, crypto, ::stubText)

        assertFalse("前提：初装时没有钥", provider.keyExists())
        assertEquals(4, migrator.enable())
        assertTrue("启用后钥必须已生成", provider.keyExists())
        assertTrue(CipherFileFormat.isEncryptedFile(chat))
        assertTrue(settings.atRestEnabled)
        assertEquals("[]", String(CipherFileFormat.decodeFile(memory, provider)))
    }

    /** 密钥被换/丢失而盘上仍有旧密文时，启用方向绝不能偷偷生成新钥（那等于把旧数据判死）。 */
    @Test
    fun enable_whenKeyGoneButCiphertextRemains_refusesToRotateKey() = runTest {
        val dir = tmp.newFolder()
        val provider = FakeDataKeyProvider()
        val settings = FakeApiKeySettings()
        val chat = File(dir, "chat.json").apply { writeText("[{\"a\":1}]") }
        val memory = File(dir, "mem.json").apply { writeText("[]") }
        val cache = File(dir, "cache")
        val crypto = AtRestCrypto.providerBacked({ settings.atRestEnabled }, provider)
        AtRestMigrator(cache, chat, memory, settings, crypto, ::stubText).enable()

        val lostKey = FakeDataKeyProvider().apply { freshInstall() }
        val revived = AtRestMigrator(
            cache, chat, memory, settings,
            AtRestCrypto.providerBacked({ settings.atRestEnabled }, lostKey),
            ::stubText
        )
        val error = runCatching { revived.enable() }.exceptionOrNull()
        assertTrue("必须拒绝而不是换钥", error is MigrationRejectedException)
        assertFalse("不许生成新钥", lostKey.keyExists())
        assertTrue("旧密文原样留盘", CipherFileFormat.isEncryptedFile(chat))
    }

    @Test
    fun disable_restoresPlaintext_everywhere() = runTest {
        val dir = tmp.newFolder()
        val provider = FakeDataKeyProvider()
        val settings = FakeApiKeySettings()
        val chat = File(dir, "chat.json")
        val memory = File(dir, "mem.json")
        val cache = File(dir, "cache").apply { mkdirs() }
        val crypto = AtRestCrypto.providerBacked({ settings.atRestEnabled }, provider)
        val migrator = AtRestMigrator(cache, chat, memory, settings, crypto, ::stubText)
        chat.writeText("[{\"a\":1}]")
        memory.writeText("[]")
        migrator.enable()

        assertEquals(4, migrator.disable())
        assertFalse(chat.let { CipherFileFormat.isEncryptedFile(it) })
        assertFalse(CipherFileFormat.isEncryptedFile(memory))
        assertFalse(ValueCipher.isEncoded(settings.stored))
        assertFalse(settings.atRestEnabled)
        assertEquals("[{\"a\":1}]", chat.readText())
        assertEquals("sk-plain-123", settings.stored)
        assertTrue(migrator.isConsistent())
    }

    @Test
    fun interruptedEnable_resumesOnlyMissingSteps() = runTest {
        val dir = tmp.newFolder()
        val provider = FakeDataKeyProvider()
        val settings = FakeApiKeySettings()
        val chat = File(dir, "chat.json").apply { writeText("[1]") }
        val memory = File(dir, "mem.json").apply { writeText("[2]") }
        val cache = File(dir, "cache").apply { mkdirs() }
        val crypto = AtRestCrypto.providerBacked({ true }, provider)
        val migrator = AtRestMigrator(cache, chat, memory, settings, crypto, ::stubText)

        // 模拟"设置+记忆已做完、聊天没做就被杀"
        File(cache, "at_rest_migration.json").writeText("""{"direction":"ENABLE","done":["settings","memory"]}""")
        memory.run {
            val plain = readBytes()
            crypto.tryWrite(this, "mem.enc.tmp", plain)
        }
        settings.stored = ValueCipher.encode("sk-x", provider)

        assertEquals(4, migrator.enable())
        assertTrue("续传必须把缺的聊天补上", CipherFileFormat.isEncryptedFile(chat))
        assertNull(migrator.pendingProgress())
        assertTrue(settings.atRestEnabled)
    }

    @Test
    fun reverseDirectionWhilePending_isRejected_notSilentlyMixed() = runTest {
        val dir = tmp.newFolder()
        val provider = FakeDataKeyProvider()
        val settings = FakeApiKeySettings()
        val cache = File(dir, "cache").apply { mkdirs() }
        val crypto = AtRestCrypto.providerBacked({ settings.atRestEnabled }, provider)
        val migrator = AtRestMigrator(cache, File(dir, "chat.json"), File(dir, "mem.json"), settings, crypto, ::stubText)
        File(cache, "at_rest_migration.json").writeText("""{"direction":"ENABLE","done":["settings"]}""")

        try {
            migrator.disable()
            fail("带着 ENABLE 进度竟然能反向跑")
        } catch (expected: MigrationRejectedException) {
            assertNotNull(expected.message)
        }
        assertNotNull(migrator.pendingProgress())
    }

    @Test
    fun disableWithLostKey_abortsAndKeepsProgress() = runTest {
        val dir = tmp.newFolder()
        val provider = FakeDataKeyProvider()
        val settings = FakeApiKeySettings()
        val chat = File(dir, "chat.json")
        val memory = File(dir, "mem.json").apply { writeText("[3]") }
        val cache = File(dir, "cache").apply { mkdirs() }
        val crypto = AtRestCrypto.providerBacked({ settings.atRestEnabled }, provider)
        val migrator = AtRestMigrator(cache, chat, memory, settings, crypto, ::stubText)
        migrator.enable()
        provider.exists = false // 密钥丢了

        try {
            migrator.disable()
            fail("密钥丢失竟然还原成功")
        } catch (expected: MigrationRejectedException) {
            // 批E：理由文案已资源化（migrator_decrypt_aborted_fmt），钉 id 而不是钉中文词
            assertTrue("理由必须点出密钥档", expected.message!!.contains(R.string.migrator_decrypt_aborted_fmt.toString()))
        }
        assertTrue("密文必须原样留盘", CipherFileFormat.isEncryptedFile(memory))
        assertNotNull("进度标记要留着，修好原因可续传", migrator.pendingProgress())
    }

    @Test
    fun disable_whenNeverEnabled_isNoOp() = runTest {
        val dir = tmp.newFolder()
        val provider = FakeDataKeyProvider()
        val settings = FakeApiKeySettings()
        val crypto = AtRestCrypto.providerBacked({ settings.atRestEnabled }, provider)
        val migrator = AtRestMigrator(
            File(dir, "cache").apply { mkdirs() }, File(dir, "chat.json"), File(dir, "mem.json"), settings, crypto, ::stubText
        )
        assertEquals(0, migrator.disable())
        assertFalse(settings.atRestEnabled)
    }

    /** 收敛路径：开关与存量不一致时，同方向重跑补齐——不能拿"已是这个态"当拒绝理由。 */
    @Test
    fun rerunEnable_afterAWriteWentBackToPlaintext_completesMissingPath() = runTest {
        val dir = tmp.newFolder()
        val provider = FakeDataKeyProvider()
        val settings = FakeApiKeySettings()
        val chat = File(dir, "chat.json").apply { writeText("[1]") }
        val memory = File(dir, "mem.json").apply { writeText("[2]") }
        val crypto = AtRestCrypto.providerBacked({ settings.atRestEnabled }, provider)
        val migrator = AtRestMigrator(File(dir, "cache").apply { mkdirs() }, chat, memory, settings, crypto, ::stubText)
        migrator.enable()

        chat.writeText("[被另一路写回明文的会话]") // 已知边界：转换间隙的旧语义写入

        assertFalse(migrator.isConsistent())
        assertEquals(4, migrator.enable())
        assertTrue("补齐后回到一致", migrator.isConsistent())
        assertEquals("[被另一路写回明文的会话]", String(CipherFileFormat.decodeFile(chat, provider)))
    }

    /** 关着但盘上仍有密文（还原被杀后标记已清掉的极端格）：disable 不能当空操作跳过。 */
    @Test
    fun disable_whenSwitchOffButCiphertextRemains_stillRestores() = runTest {
        val dir = tmp.newFolder()
        val provider = FakeDataKeyProvider()
        val settings = FakeApiKeySettings()
        val chat = File(dir, "chat.json").apply { writeText("[1]") }
        val crypto = AtRestCrypto.providerBacked({ settings.atRestEnabled }, provider)
        val migrator = AtRestMigrator(File(dir, "cache").apply { mkdirs() }, chat, File(dir, "mem.json"), settings, crypto, ::stubText)
        migrator.enable()
        settings.atRestEnabled = false // 开关掉了，密文还在

        assertEquals(4, migrator.disable())
        assertEquals("[1]", chat.readText())
    }

    /** 密钥档不可解时的明示通路：旧数据作废——删两路密文、清值级密文、关开关。 */
    @Test
    fun discard_deletesCiphertextAndClearsKey_andTurnsToggleOff() = runTest {
        val dir = tmp.newFolder()
        val provider = FakeDataKeyProvider()
        val settings = FakeApiKeySettings()
        val chat = File(dir, "chat.json").apply { writeText("[1]") }
        val memory = File(dir, "mem.json").apply { writeText("[2]") }
        val cache = File(dir, "cache").apply { mkdirs() }
        val crypto = AtRestCrypto.providerBacked({ settings.atRestEnabled }, provider)
        val migrator = AtRestMigrator(cache, chat, memory, settings, crypto, ::stubText)
        migrator.enable()

        // 模拟密钥丢失
        provider.exists = false
        File(cache, "at_rest_migration.json").writeText("""{"direction":"DISABLE","done":["chat"]}""")
        val plaintextBackup = File(dir, "chat_plain_kept.json").apply { writeBytes(chat.readBytes()) }

        assertEquals(3, migrator.discardEncryptedData())
        assertFalse("聊天密文作废", chat.exists())
        assertFalse("记忆密文作废", memory.exists())
        assertEquals("", settings.stored)
        assertFalse(settings.atRestEnabled)
        assertNull(migrator.pendingProgress())
        assertTrue("作废不碰非密文文件", plaintextBackup.exists())
        assertTrue(migrator.isConsistent())
    }

    // ── 库级转换编排（假 converter/gate 钉判据；真 SQLCipher 手术在仪器侧复验）──

    private class FakeDbGate : DbRekeyGate {
        val quiesced = mutableListOf<String>()
        override suspend fun quiesced(dbFile: File, block: suspend () -> Unit) {
            quiesced += dbFile.name
            block()
        }
    }

    /** 假手术：库体改成对应形态的假头、钥档按方向落/清——rekeyDb 的幂等判读靠它显形。 */
    private class FakeDbConverter : DbRekeyConverter {
        val calls = mutableListOf<String>()
        override fun convert(dbFile: File, keyFile: File, toCipher: Boolean) {
            calls += "${dbFile.name}->${if (toCipher) "cipher" else "plain"}"
            if (toCipher) {
                dbFile.writeBytes(ByteArray(32) { (it + 1).toByte() })
                keyFile.writeBytes(ByteArray(1))
            } else {
                dbFile.writeBytes(PLAIN + ByteArray(8))
                keyFile.delete()
            }
        }
    }

    /** 三库全接线 + 盘上摆好明文库体的装配（seedPlain=false 留空盘自摆）。 */
    private fun dbWired(
        dir: File,
        settings: FakeApiKeySettings,
        provider: FakeDataKeyProvider,
        gate: DbRekeyGate,
        converter: DbRekeyConverter,
        seedPlain: Boolean = true,
    ): AtRestMigrator {
        val crypto = AtRestCrypto.providerBacked({ settings.atRestEnabled }, provider)
        fun db(name: String) = File(dir, name).apply {
            if (seedPlain) writeBytes(PLAIN + ByteArray(8))
        }
        return AtRestMigrator(
            dir = File(dir, "cache").apply { mkdirs() },
            chatFile = File(dir, "chat.json").apply { if (seedPlain) writeText("[1]") },
            memoryFile = File(dir, "mem.json").apply { if (seedPlain) writeText("[2]") },
            apiKeySettings = settings,
            crypto = crypto,
            text = ::stubText,
            chatDbFile = db("chat.db"),
            chatDbKeyFile = File(dir, "chat.db.key"),
            memoryDbFile = db("memory.db"),
            memoryDbKeyFile = File(dir, "memory.db.key"),
            knowledgeDbFile = db("knowledge.db"),
            knowledgeDbKeyFile = File(dir, "knowledge.db.key"),
            dbGate = gate,
            dbConverter = converter,
        )
    }

    @Test
    fun enable_withDbsWired_convertsAllThreeDbs() = runTest {
        val gate = FakeDbGate()
        val converter = FakeDbConverter()
        val migrator = dbWired(tmp.newFolder(), FakeApiKeySettings(), FakeDataKeyProvider(), gate, converter)

        assertEquals(4, migrator.enable())
        assertEquals(
            listOf("memory.db->cipher", "knowledge.db->cipher", "chat.db->cipher"),
            converter.calls,
        )
        assertEquals(setOf("memory.db", "knowledge.db", "chat.db"), gate.quiesced.toSet())
        assertTrue(migrator.isConsistent())
    }

    /** 幂等：库已密态且钥档在场 → 第二趟不再进手术（续传/重跑收敛不重复转换）。 */
    @Test
    fun enable_againWhenDbsAlreadyCipher_skipsConverter() = runTest {
        val gate = FakeDbGate()
        val converter = FakeDbConverter()
        val migrator = dbWired(tmp.newFolder(), FakeApiKeySettings(), FakeDataKeyProvider(), gate, converter)
        migrator.enable()

        assertEquals(4, migrator.enable())
        assertEquals("第二趟不该有任何库再进手术", 3, converter.calls.size)
        assertTrue(migrator.isConsistent())
    }

    /** 密态库没钥档（keyMissing 格）：启用向明示拒绝——转换器救不了，归作废通道。 */
    @Test
    fun enable_cipherDbWithoutBlob_isRefused() = runTest {
        val dir = tmp.newFolder()
        val gate = FakeDbGate()
        val converter = FakeDbConverter()
        val migrator = dbWired(dir, FakeApiKeySettings(), FakeDataKeyProvider(), gate, converter, seedPlain = false)
        File(dir, "chat.db").writeBytes(ByteArray(32)) // 密态形状的假头，钥档不给

        try {
            migrator.enable()
            fail("密库无钥竟然开转")
        } catch (expected: MigrationRejectedException) {
            assertTrue(expected.message!!.contains(R.string.migrator_key_missing_cipher_present.toString()))
        }
        assertTrue("手术没动过任何库", converter.calls.isEmpty())
    }

    @Test
    fun disable_withDbsWired_convertsBackAndDropsBlobs() = runTest {
        val dir = tmp.newFolder()
        val gate = FakeDbGate()
        val converter = FakeDbConverter()
        val migrator = dbWired(dir, FakeApiKeySettings(), FakeDataKeyProvider(), gate, converter)
        migrator.enable()

        assertEquals(4, migrator.disable())
        assertEquals(
            listOf("chat.db->plain", "knowledge.db->plain", "memory.db->plain"),
            converter.calls.drop(3),
        )
        assertTrue("钥档必须清干净", listOf("chat.db.key", "memory.db.key", "knowledge.db.key").none { File(dir, it).isFile })
        assertTrue(migrator.isConsistent())
    }

    /** 密态库没钥档（还原向）：解不开，明示拒绝，盘上原样。 */
    @Test
    fun disable_cipherDbWithoutBlob_refuses() = runTest {
        val dir = tmp.newFolder()
        val gate = FakeDbGate()
        val converter = FakeDbConverter()
        val migrator = dbWired(dir, FakeApiKeySettings(), FakeDataKeyProvider(), gate, converter, seedPlain = false)
        File(dir, "chat.db").writeBytes(ByteArray(32))

        try {
            migrator.disable()
            fail("无钥密库竟然能还原")
        } catch (expected: MigrationRejectedException) {
            assertTrue(expected.message!!.contains(R.string.migrator_decrypt_aborted_fmt.toString()))
        }
        assertTrue(converter.calls.isEmpty())
        assertTrue("密态库原样留盘", File(dir, "chat.db").isFile)
    }

    /** 明文库边的孤儿钥档（DISABLE 换库后崩溃的残留）：算"有东西要清"，disable 不能当空操作。 */
    @Test
    fun disable_orphanBlobBesideAbsentDb_isCleanedWithoutSurgery() = runTest {
        val dir = tmp.newFolder()
        val gate = FakeDbGate()
        val converter = FakeDbConverter()
        val migrator = dbWired(dir, FakeApiKeySettings(), FakeDataKeyProvider(), gate, converter, seedPlain = false)
        File(dir, "memory.db.key").writeBytes(ByteArray(1))

        assertEquals(4, migrator.disable())
        assertFalse("孤儿钥档被顺手清掉", File(dir, "memory.db.key").isFile)
        assertTrue(converter.calls.isEmpty())
        assertTrue(migrator.isConsistent())
    }

    /** isConsistent 的库判据：库头跟开关矛盾就报不一致；钥档在不在不参与（不是形态）。 */
    @Test
    fun isConsistent_checksDbHeaderAgainstToggle() = runTest {
        val dir = tmp.newFolder()
        val gate = FakeDbGate()
        val converter = FakeDbConverter()
        val migrator = dbWired(dir, FakeApiKeySettings(), FakeDataKeyProvider(), gate, converter)
        migrator.enable()
        assertTrue(migrator.isConsistent())

        File(dir, "chat.db.key").writeBytes(ByteArray(1))
        assertTrue("孤儿钥档不算形态矛盾", migrator.isConsistent())

        File(dir, "memory.db").writeBytes(PLAIN + ByteArray(8)) // 另一路把记忆库写回明文
        assertFalse("库头与开关矛盾必须报不一致", migrator.isConsistent())
    }

    /** 手术中途抛错（非 KeyUnavailable）：如实报「库形态转换失败」并点名库，进度留着可续传。 */
    @Test
    fun rekey_failure_isReportedWithDbName() = runTest {
        val gate = FakeDbGate()
        val failing = object : DbRekeyConverter {
            override fun convert(dbFile: File, keyFile: File, toCipher: Boolean) {
                throw IllegalStateException("boom")
            }
        }
        val migrator = dbWired(tmp.newFolder(), FakeApiKeySettings(), FakeDataKeyProvider(), gate, failing)

        try {
            migrator.enable()
            fail("手术炸了竟然报成功")
        } catch (expected: MigrationRejectedException) {
            assertTrue("文案要点名哪个库", expected.message!!.contains("memory.db"))
            assertTrue(expected.message!!.contains(R.string.migrator_rekey_failed_fmt.toString()))
        }
        assertNotNull("进度标记留着，修好可续传", migrator.pendingProgress())
    }

    /** 作废通道也过闸：删三件套前先把库连接排空（unlinked-inode 边界的收口）。 */
    @Test
    fun discard_quiescesDbsAndWipesTriples() = runTest {
        val dir = tmp.newFolder()
        val gate = FakeDbGate()
        val converter = FakeDbConverter()
        val migrator = dbWired(dir, FakeApiKeySettings(), FakeDataKeyProvider(), gate, converter)
        migrator.enable()

        assertEquals(6, migrator.discardEncryptedData())
        assertEquals(setOf("memory.db", "knowledge.db", "chat.db"), gate.quiesced.toSet())
        assertFalse(File(dir, "chat.db").exists())
        assertFalse(File(dir, "chat.db.key").exists())
        assertTrue(migrator.isConsistent())
    }
}

private val PLAIN: ByteArray = "SQLite format 3\u0000".toByteArray(Charsets.US_ASCII)
