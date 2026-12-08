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

package com.meapet.mobile.chat

import com.meapet.mobile.security.CipherFileFormat
import com.meapet.mobile.security.FakeDataKeyProvider
import com.meapet.mobile.security.KeyUnavailableException
import com.meapet.mobile.security.fakeCrypto
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * 双支路与 `.corrupt` 三分判据的 store 侧验证（实现案 §2 反证表第 2 格）。
 *
 * 判据核心：**密文永远走不到"改名判死"那一步**——密钥丢失/接线缺席只报错，
 * 文件原样留在盘上；真损坏（解出明文但 JSON 坏）才落 `.corrupt`。
 */
class ConversationStoreCryptoTest {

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

    private fun msg(content: String) = ChatMessage(role = ChatRole.user, content = content)

    /** ChatMessage 默认自带新 id/时间戳，整对象相等不是这里的判据——比内容。 */
    private fun assertContents(expected: List<ChatMessage>, actual: List<ChatMessage>) {
        assertEquals(expected.size, actual.size)
        assertEquals(expected.map { it.content }, actual.map { it.content })
    }

    private fun convFile(dir: File) = File(dir, "meapet_conversation.json")

    @Test
    fun enabledWritesCiphertext_andReadsBackWithSwitchOff() = runTest {
        val dir = tmp.newFolder()
        val provider = FakeDataKeyProvider()
        var on = true
        JsonConversationStore(dir, backgroundScope, fakeCrypto(provider) { on })
            .persist(ConversationEnvelope(messages = listOf(msg("密文往返"))))
        assertTrue("开关开着必须落密文", CipherFileFormat.isEncryptedFile(convFile(dir)))

        on = false
        val reloaded = JsonConversationStore(dir, backgroundScope, fakeCrypto(provider) { on }).load()
        assertContents(listOf(msg("密文往返")), reloaded)
    }

    @Test
    fun keyLostKeepsFileUntouched_noCorruptRename() = runTest {
        val dir = tmp.newFolder()
        val provider = FakeDataKeyProvider()
        JsonConversationStore(dir, backgroundScope, fakeCrypto(provider) { true })
            .persist(ConversationEnvelope(messages = listOf(msg("唯一的数据"))))
        provider.exists = false

        val loaded = JsonConversationStore(dir, backgroundScope, fakeCrypto(provider) { true }).load()
        assertTrue("密钥丢失只能返回空", loaded.isEmpty())
        assertTrue("密文必须在盘上原样留着", convFile(dir).exists())
        assertFalse("密钥档绝不可落 .corrupt 判死路", File(dir, "meapet_conversation.json.corrupt").exists())
    }

    @Test
    fun ciphertextWithoutWiring_isNotJudgedCorrupt() = runTest {
        val dir = tmp.newFolder()
        val provider = FakeDataKeyProvider()
        JsonConversationStore(dir, backgroundScope, fakeCrypto(provider) { true })
            .persist(ConversationEnvelope(messages = listOf(msg("无接线也要留着"))))

        val loaded = JsonConversationStore(dir, backgroundScope, null).load()
        assertTrue(loaded.isEmpty())
        assertTrue("未接常驻解密的读侧不许毁密文", convFile(dir).exists())
        assertFalse(File(dir, "meapet_conversation.json.corrupt").exists())
    }

    @Test
    fun decryptedButBadJson_stillGoesThroughCorruptPath() = runTest {
        val dir = tmp.newFolder()
        val provider = FakeDataKeyProvider()
        // 用文件格直接造一个"能解开、内容坏"的密文
        CipherFileFormat.encodeToFile("]]] 不是 JSON".encodeToByteArray(), provider, convFile(dir))

        val loaded = JsonConversationStore(dir, backgroundScope, fakeCrypto(provider) { false }).load()
        assertTrue(loaded.isEmpty())
        assertTrue("解出明文但 JSON 坏=真损坏，照旧走 .corrupt", File(dir, "meapet_conversation.json.corrupt").exists())
        assertFalse(convFile(dir).exists())
    }

    @Test
    fun plaintextEraBehavior_unchangedWhenCryptoNull() = runTest {
        val dir = tmp.newFolder()
        JsonConversationStore(dir, backgroundScope, null).persist(ConversationEnvelope(messages = listOf(msg("明文如旧"))))
        assertFalse(CipherFileFormat.isEncryptedFile(convFile(dir)))
        assertContents(listOf(msg("明文如旧")), JsonConversationStore(dir, backgroundScope, null).load())
    }

    /** 导出线对账（原 BackupCryptoReconcileTest 聊天侧的归属地）：包里必须拿明文，盘上仍是密文。 */
    @Test
    fun exportTextDecryptsCipherFile_packageStaysPlaintext() = runTest {
        val dir = tmp.newFolder()
        val provider = FakeDataKeyProvider()
        val store = JsonConversationStore(dir, backgroundScope, fakeCrypto(provider) { true })
        store.persist(ConversationEnvelope(messages = listOf(msg("密文导出"))))
        assertTrue(CipherFileFormat.isEncryptedFile(convFile(dir)))

        val text = requireNotNull(store.exportText()) { "有落盘就得出导出文本" }
        assertFalse("包内不得带密文头", CipherFileFormat.isEncrypted(text.encodeToByteArray()))
        assertContents(listOf(msg("密文导出")), requireNotNull(store.parseSnapshot(text)))
    }

    /** 解不开就不出包（人工裁决 2026-10-20）：密钥丢失与无接线都拒绝，文件原样留着。 */
    @Test
    fun exportText_withoutSeamOrLostKey_refusesAndKeepsFile() = runTest {
        val dir = tmp.newFolder()
        val provider = FakeDataKeyProvider()
        JsonConversationStore(dir, backgroundScope, fakeCrypto(provider) { true })
            .persist(ConversationEnvelope(messages = listOf(msg("解不开就不出包"))))
        provider.exists = false

        try {
            JsonConversationStore(dir, backgroundScope, fakeCrypto(provider) { true }).exportText()
            fail("密钥丢失竟然出了导出文本")
        } catch (expected: KeyUnavailableException) {
            assertTrue("导出拒绝不许动盘上密文", convFile(dir).exists())
        }
        try {
            JsonConversationStore(dir, backgroundScope, null).exportText()
            fail("无接线竟然出了导出文本")
        } catch (expected: KeyUnavailableException) {
            assertTrue(convFile(dir).exists())
        }
    }
}
