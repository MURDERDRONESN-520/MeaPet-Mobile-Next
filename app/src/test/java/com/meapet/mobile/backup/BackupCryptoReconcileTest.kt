package com.meapet.mobile.backup

import androidx.datastore.preferences.core.mutablePreferencesOf
import androidx.datastore.preferences.core.stringPreferencesKey
import com.meapet.mobile.R
import com.meapet.mobile.chat.ConversationEnvelope
import com.meapet.mobile.chat.ChatMessage
import com.meapet.mobile.chat.ChatRole
import com.meapet.mobile.chat.JsonConversationStore
import com.meapet.mobile.memory.MemoryItem
import com.meapet.mobile.memory.MemoryRepository
import com.meapet.mobile.security.AtRestCrypto
import com.meapet.mobile.security.CipherFileFormat
import com.meapet.mobile.security.FakeDataKeyProvider
import com.meapet.mobile.security.KeyUnavailableException
import com.meapet.mobile.security.fakeCrypto
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * 导出线 × 常驻加密的对账（人工裁决 2026-10-20 09:48「解密导出，包维持现状」）：
 * 包内仍是明文 JSON，密文只存在于磁盘；解不开就报错，**不出包**。
 */
class BackupCryptoReconcileTest {

    @get:Rule
    val tmp = TemporaryFolder()

    /** 文案桩（i18n 批E）：对象单例的 resolve 由 AppContainer 注入，测试里自装自拆。 */
    @Before
    fun setUp() {
        CipherFileFormat.resolve = { res, args -> "«R$res»:" + args.joinToString(":") }
    }

    @After
    fun tearDown() {
        CipherFileFormat.resolve = null
    }

    private val chatText = """[{"role":"user","content":"加密机里的一条"}]"""
    private val memoryText = """[{"id":"m1","type":"FACTUAL","content":"加密机里的一条记忆"}]"""

    private fun cipherFile(name: String, plain: String, provider: FakeDataKeyProvider): File =
        tmp.newFolder().let { folder ->
            File(folder, name).also { CipherFileFormat.encodeToFile(plain.encodeToByteArray(), provider, it) }
        }

    private fun plainFile(name: String, text: String): File =
        File(tmp.newFolder(), name).apply { writeText(text) }

    /** 聊天线是生成式（存储现解的明文文本，加密对账在 store 侧测试里）；记忆线仍走盘上文件。 */
    private fun sources(chat: String?, memory: File?, crypto: AtRestCrypto?) =
        BackupSources(chatText = chat, memoryFile = memory, atRestCrypto = crypto)

    @Test
    fun encryptedDisk_exportCarriesPlaintextIntoPackage() {
        val provider = FakeDataKeyProvider()
        val memory = cipherFile("meapet_memories.json", memoryText, provider)
        assertTrue("先确认盘上确实是密文", CipherFileFormat.isEncryptedFile(memory))

        val byPath = BackupCollector
            .collect(
                setOf(BackupCategory.CHAT, BackupCategory.MEMORY),
                sources(chatText, memory, fakeCrypto(provider) { true })
            )
            .associateBy { it.zipPath }

        assertEquals(chatText, (byPath["files/chat"] as BackupItem.Text).content)
        assertEquals(memoryText, (byPath["files/memory"] as BackupItem.Text).content)
    }

    @Test
    fun plaintextDisk_isUnchangedByTheSeam() {
        val memory = plainFile("memory.json", memoryText)
        val items = BackupCollector.collect(
            setOf(BackupCategory.MEMORY),
            sources(null, memory, fakeCrypto(FakeDataKeyProvider()) { false })
        )
        assertEquals(memoryText, (items.single() as BackupItem.Text).content)
    }

    @Test
    fun cipherFile_withoutCryptoSeam_isRejected_notPackedAsGarbage() {
        val memory = cipherFile("meapet_memories.json", memoryText, FakeDataKeyProvider())

        try {
            BackupCollector.collect(setOf(BackupCategory.MEMORY), sources(null, memory, null))
            fail("密文无接线竟然出了条目")
        } catch (expected: KeyUnavailableException) {
            assertTrue(expected.message!!.contains("密文"))
        }
    }

    @Test
    fun cipherFile_withLostKey_isRejected() {
        val provider = FakeDataKeyProvider()
        val memory = cipherFile("meapet_memories.json", memoryText, provider)
        provider.exists = false

        try {
            BackupCollector.collect(setOf(BackupCategory.MEMORY), sources(null, memory, fakeCrypto(provider) { true }))
            fail("密钥丢失竟然出了条目")
        } catch (expected: KeyUnavailableException) {
            // 批E：密钥丢失文案已资源化（「«R<id>»:<文件长>」）；上一测的无接线卫兵仍是 BackupCollector 原文，不动
            assertTrue(
                "expected=${expected.message}",
                expected.message!!.contains(R.string.cipher_key_absent_fmt.toString())
            )
        }
    }

    /** 完整往返：加密机生成式导出 → 加密机导入落盘仍是密文，且内容等值。 */
    @Test
    fun encryptedExport_thenImportIntoEncryptedDevice_roundTrips() = runTest {
        val srcProvider = FakeDataKeyProvider()
        val srcCrypto = fakeCrypto(srcProvider) { true }
        val srcStore = JsonConversationStore(tmp.newFolder(), backgroundScope, srcCrypto)
        val messages = listOf(
            ChatMessage(ChatRole.user, "来回一趟 🐱\n多行\"照旧\""),
            ChatMessage(ChatRole.assistant, "收到")
        )
        srcStore.persist(ConversationEnvelope(messages = messages))
        val srcChat = requireNotNull(srcStore.backupFile()) { "源机会话未落盘" }
        assertTrue("源机磁盘是密文", CipherFileFormat.isEncryptedFile(srcChat))

        val exported = BackupCollector
            .collect(setOf(BackupCategory.CHAT), sources(requireNotNull(srcStore.exportText()), null, srcCrypto))
            .associateBy { it.zipPath }
        val payload = (exported["files/chat"] as BackupItem.Text).content
        assertFalse("包内不得带密文头", CipherFileFormat.isEncrypted(payload.encodeToByteArray()))

        val dstCrypto = fakeCrypto(FakeDataKeyProvider()) { true }
        val dstDir = tmp.newFolder()
        val dstStore = JsonConversationStore(dstDir, backgroundScope, dstCrypto)
        val parsed = requireNotNull(dstStore.parseSnapshot(payload)) { "导出内容在目标机解析不动" }
        dstStore.persist(ConversationEnvelope(messages = parsed))

        val dstFile = requireNotNull(dstStore.backupFile()) { "目标机未落盘" }
        assertTrue("目标机按本机开关落密文", CipherFileFormat.isEncryptedFile(dstFile))
        val reloaded = JsonConversationStore(dstDir, backgroundScope, dstCrypto).load()
        assertEquals(messages.map { it.content }, reloaded.map { it.content })

        // 记忆一路同构：明文进、密文落盘、冷实例读回
        val plainDir = tmp.newFolder()
        MemoryRepository(plainDir).save(MemoryItem(id = "m1", content = "只在该机存在的一条"))
        val memPlain = MemoryRepository(plainDir).backupFile()!!.readText()
        val encDir = tmp.newFolder()
        val encRepo = MemoryRepository(encDir, crypto = dstCrypto)
        assertNotNull(encRepo.replaceWith(memPlain))
        assertTrue(CipherFileFormat.isEncryptedFile(encRepo.backupFile()!!))
        assertEquals(listOf("m1"), MemoryRepository(encDir, crypto = dstCrypto).getAll().map { it.id })
    }

    /** 值级 API Key 本来就不进包（G4 白名单），加密与否都不该漏出去。 */
    @Test
    fun apiKey_neverEntersSettingsEntry_whetherEncodedOrNot() {
        val prefs = mutablePreferencesOf().apply {
            this[stringPreferencesKey("model")] = "某模型"
            this[stringPreferencesKey("api_key")] = "k1:ZmFrZQ=="
        }
        val text = (BackupCollector.collect(setOf(BackupCategory.SETTINGS), BackupSources(settingsPrefs = prefs))
            .single() as BackupItem.Text).content
        assertFalse("密文值也不该漏进包", text.contains("k1:"))
        assertTrue(text.contains("某模型"))
    }
}
