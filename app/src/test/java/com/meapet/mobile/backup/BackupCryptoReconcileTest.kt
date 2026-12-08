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

package com.meapet.mobile.backup

import androidx.datastore.preferences.core.mutablePreferencesOf
import androidx.datastore.preferences.core.stringPreferencesKey
import com.meapet.mobile.chat.ConversationEnvelope
import com.meapet.mobile.chat.ChatMessage
import com.meapet.mobile.chat.ChatRole
import com.meapet.mobile.chat.JsonConversationStore
import com.meapet.mobile.memory.MemoryItem
import com.meapet.mobile.memory.MemoryRepository
import com.meapet.mobile.memory.MemorySerialization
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
    private val memoryContent = "加密机里的一条记忆"

    /**
     * 聊天、记忆与知识都是生成式（存储现算明文文本，加密对账在各自 store 侧测试里）；
     * 记忆的密文盘档/丢钥分支由 [MemoryRepository] 直接验。
     */
    private fun sources(chat: String?, memory: String?) =
        BackupSources(chatText = chat, memoryText = memory)

    /** 盘上密文、导出明文：包内不得带密文头（SQLite 刀后记忆改走 store.exportText 生成式）。 */
    @Test
    fun encryptedDisk_memoryExportCarriesPlaintextIntoPackage() = runTest {
        val provider = FakeDataKeyProvider()
        val crypto = fakeCrypto(provider) { true }
        val dir = tmp.newFolder()
        MemoryRepository(dir, crypto = crypto).save(MemoryItem(id = "m1", content = memoryContent))
        assertTrue("先确认盘上确实是密文", CipherFileFormat.isEncryptedFile(File(dir, "meapet_memories.json")))

        val exported = requireNotNull(MemoryRepository(dir, crypto = crypto).exportText())
        val byPath = BackupCollector
            .collect(setOf(BackupCategory.MEMORY), sources(null, exported))
            .associateBy { it.zipPath }
        val packed = (byPath["files/memory"] as BackupItem.Text).content
        assertFalse("包内不得带密文头", CipherFileFormat.isEncrypted(packed.encodeToByteArray()))
        assertEquals(memoryContent, MemorySerialization.decode(packed).single().content)
    }

    @Test
    fun plaintextDisk_generativeExportRoundTrips() = runTest {
        val dir = tmp.newFolder()
        MemoryRepository(dir).save(MemoryItem(id = "m1", content = "保持原样"))
        val exported = requireNotNull(MemoryRepository(dir).exportText())
        val item = MemorySerialization.decode(exported).single()
        assertEquals("m1", item.id)
        assertEquals("保持原样", item.content)
    }

    @Test
    fun cipherFile_withoutCryptoSeam_exportIsRejected_notPackedAsGarbage() = runTest {
        val provider = FakeDataKeyProvider()
        val dir = tmp.newFolder()
        MemoryRepository(dir, crypto = fakeCrypto(provider) { true })
            .save(MemoryItem(id = "m1", content = memoryContent))

        try {
            MemoryRepository(dir).exportText()
            fail("密文无接线竟然出了明文")
        } catch (expected: KeyUnavailableException) {
            assertTrue(expected.message!!.contains("密文"))
        }
    }

    @Test
    fun cipherFile_withLostKey_exportIsRejected() = runTest {
        val provider = FakeDataKeyProvider()
        val crypto = fakeCrypto(provider) { true }
        val dir = tmp.newFolder()
        MemoryRepository(dir, crypto = crypto).save(MemoryItem(id = "m1", content = memoryContent))
        provider.exists = false

        try {
            MemoryRepository(dir, crypto = crypto).exportText()
            fail("密钥丢失竟然出了明文")
        } catch (expected: KeyUnavailableException) {
            // 批E：密钥丢失文案已资源化（「«R<id>»:<文件长>」）
            assertTrue(
                "expected=${expected.message}",
                expected.message!!.contains("«R")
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
            .collect(setOf(BackupCategory.CHAT), sources(requireNotNull(srcStore.exportText()), null))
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
