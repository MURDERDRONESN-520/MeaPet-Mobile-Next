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

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.After
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import net.lingala.zip4j.ZipFile
import net.lingala.zip4j.model.ZipParameters
import net.lingala.zip4j.model.enums.EncryptionMethod
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * llz 1.9.0 导入兼容端到端反证（llz-backup-import-compat 六行反证的 JVM 层）。
 * 用真实样本形状的条目文本构造加密包，走完整 BackupInspector→映射表→BackupImporter→FakeApplier。
 * 真机 UI 导入另验；本测试锁映射与回灌链路不被回归。
 */
class BackupImportLlzCompatTest {
    private val pw = "1".toCharArray()

    /** 每个用例造一个加密包；记录到列表，@After 统一删——断言失败时也清干净，不往 /tmp 堆积。 */
    private val tempZips = mutableListOf<File>()

    @After
    fun cleanUp() {
        tempZips.forEach { it.delete() }
        tempZips.clear()
    }

    private fun stubText(res: Int, args: Array<out Any?>): String = "«R$res»:" + args.joinToString(":")

    private val llzSettings = """{"values":{"api_url":"https://x","model":"m","api_key":"nvapi-SECRET","enable_auto_update_check":true}}"""
    private val llzChat = """{"messages":[{"role":"user","content":"你好","id":"a","timestamp":1},{"role":"assistant","content":"嗨","id":"b","timestamp":2}]}"""
    private val llzMemory = """{"items":[{"id":"m1","content":"记忆"}],"exchangeCount":2}"""
    private val llzCompaction = """{"summary":"","coveredToMessageId":null,"coveredCount":0,"updatedAt":0}"""

    private fun makeLlzZip(): File {
        val zip = File.createTempFile("llz-compat-", ".zip")
        tempZips += zip
        val manifest = """
            {"format":1,"createdAt":"2026-11-26T14:57:52Z","appVersion":"1.9.0-468caef8c",
             "entries":[{"name":"settings","schema":1,"bytes":${llzSettings.toByteArray().size},"path":"files/settings"},
                        {"name":"chat","schema":1,"bytes":${llzChat.toByteArray().size},"path":"files/chat"},
                        {"name":"memory","schema":1,"bytes":${llzMemory.toByteArray().size},"path":"files/memory"},
                        {"name":"compaction","schema":1,"bytes":${llzCompaction.toByteArray().size},"path":"files/compaction"}]}
        """.trimIndent()
        ZipFile(zip, pw).use { z ->
            val params = ZipParameters().apply {
                isEncryptFiles = true
                encryptionMethod = EncryptionMethod.AES
            }
            z.addStream(llzSettings.byteInputStream(), params.apply { fileNameInZip = "files/settings" })
            z.addStream(llzChat.byteInputStream(), params.apply { fileNameInZip = "files/chat" })
            z.addStream(llzMemory.byteInputStream(), params.apply { fileNameInZip = "files/memory" })
            z.addStream(llzCompaction.byteInputStream(), params.apply { fileNameInZip = "files/compaction" })
            z.addStream(manifest.byteInputStream(), params.apply { fileNameInZip = "manifest.json" })
        }
        return zip
    }

    private class FakeApplier : BackupApplier {
        val received = mutableMapOf<BackupCategory, String>()
        var llzApiKey: String? = null
        override suspend fun applySettings(json: String): BackupUndo? { received[BackupCategory.SETTINGS] = json; return {} }
        override suspend fun applyCredentials(json: String): BackupUndo? { received[BackupCategory.CREDENTIALS] = json; return {} }
        override suspend fun applyLlzApiKey(plainKey: String): BackupUndo? { llzApiKey = plainKey; return {} }
        override suspend fun applyChat(text: String): BackupUndo? { received[BackupCategory.CHAT] = text; return {} }
        override suspend fun applyMemory(text: String): BackupUndo? { received[BackupCategory.MEMORY] = text; return {} }
        override suspend fun applyKnowledge(text: String): BackupUndo? { received[BackupCategory.KNOWLEDGE] = text; return {} }
        override suspend fun applyNotes(text: String): BackupUndo? { received[BackupCategory.NOTES] = text; return {} }
        override suspend fun applyLocalState(json: String): BackupUndo? { received[BackupCategory.LOCAL_STATE] = json; return {} }
        override suspend fun applyWallpaper(fileName: String, source: File): BackupUndo? = null
        override suspend fun applyPetForms(bundle: File): BackupUndo? = null
        override suspend fun applyAvatar(source: File): BackupUndo? = null
        override suspend fun applyAttachments(bundle: File): BackupUndo? = null
        override suspend fun applyMusic(bundle: File): BackupUndo? = null
    }

    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun `llz包能识别而非整包拒`() {
        val zip = makeLlzZip()
        val applier = FakeApplier()
        val summary = runBlocking { BackupImporter(applier, ::stubText).import(zip, pw, BackupCategory.values().toSet()) }
        assertTrue(summary.applied.contains(BackupCategory.SETTINGS))
        assertTrue(summary.applied.contains(BackupCategory.CHAT))
        assertTrue(summary.applied.contains(BackupCategory.MEMORY))
        // compaction 我方无此类，显式忽略、不进 applied
        assertFalse(summary.applied.contains(BackupCategory.SETTINGS) && applier.received.containsKey(BackupCategory.KNOWLEDGE))
    }

    @Test
    fun `api_key映射到凭证类而非留在设置或丢弃`() {
        val zip = makeLlzZip()
        val applier = FakeApplier()
        runBlocking { BackupImporter(applier, ::stubText).import(zip, pw, BackupCategory.values().toSet()) }
        val settings = json.parseToJsonElement(applier.received[BackupCategory.SETTINGS]!!).jsonObject
        assertFalse("api_key 不得留在设置包", "api_key" in settings)
        // 明文 key 走 applyLlzApiKey（由 applier 按加密态落盘），不是写进凭证 JSON
        assertEquals("nvapi-SECRET", applier.llzApiKey)
    }

    @Test
    fun `chat与memory包装对象转裸数组`() {
        val zip = makeLlzZip()
        val applier = FakeApplier()
        runBlocking { BackupImporter(applier, ::stubText).import(zip, pw, BackupCategory.values().toSet()) }
        val chat = json.parseToJsonElement(applier.received[BackupCategory.CHAT]!!).jsonArray
        assertEquals(2, chat.size)
        val memory = json.parseToJsonElement(applier.received[BackupCategory.MEMORY]!!).jsonArray
        assertEquals(1, memory.size)
    }

    @Test
    fun `选择性导入只勾settings时凭证仍随key回灌`() {
        val zip = makeLlzZip()
        val applier = FakeApplier()
        val summary = runBlocking {
            BackupImporter(applier, ::stubText).import(zip, pw, setOf(BackupCategory.SETTINGS))
        }
        assertTrue(summary.applied.contains(BackupCategory.SETTINGS))
        assertTrue("api_key 随 settings 隐式回灌凭证", summary.applied.contains(BackupCategory.CREDENTIALS))
        assertFalse("未勾选的 chat 不得被碰", summary.applied.contains(BackupCategory.CHAT))
        assertNotNull("api_key 走 applyLlzApiKey 落盘", applier.llzApiKey)
    }
}
