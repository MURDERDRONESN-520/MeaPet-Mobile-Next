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

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 四源映射表反证（llz-backup-import-compat）。
 * 样本取自 llz 1.9.0 真机导出包 `20261126T145724Z_MeaPet-backup.zip`（口令 1，实物核对见 evidence）。
 */
class BackupContentMapperTest {
    private val json = Json { ignoreUnknownKeys = true }

    private val llzManifest = BackupManifest(
        format = 1,
        createdAt = "2026-11-26T14:57:52.588393Z",
        appVersion = "1.9.0-468caef8c",
        entries = listOf(
            ManifestEntry("settings", 1, 224, "files/settings"),
            ManifestEntry("chat", 1, 4737, "files/chat"),
            ManifestEntry("memory", 1, 30, "files/memory"),
            ManifestEntry("compaction", 1, 71, "files/compaction"),
        ),
    )

    @Test
    fun `源签名识别llz190`() {
        assertEquals(BackupContentMapper.Source.LLZ_1_9_0, BackupContentMapper.detect(llzManifest))
    }

    @Test
    fun `源签名识别我方原生`() {
        val native = BackupManifest(1, "x", emptyList()) // 无 appVersion、无 schema=1
        assertEquals(BackupContentMapper.Source.NATIVE, BackupContentMapper.detect(native))
    }

    @Test
    fun `源签名识别我方旧版裸数组`() {
        val legacy = BackupManifest(
            1, "x",
            listOf(ManifestEntry("chat", 1, 0, "files/chat")), // schema 1 裸数组
        )
        assertEquals(BackupContentMapper.Source.LEGACY_NATIVE, BackupContentMapper.detect(legacy))
    }

    @Test
    fun `llz settings提取api_key到凭证而非留在设置`() {
        val raw = """{"values":{"api_url":"https://x","model":"m","api_key":"nvapi-SECRET","enable_auto_update_check":true}}"""
        val mapped = BackupContentMapper.map(BackupContentMapper.Source.LLZ_1_9_0, BackupCategory.SETTINGS, raw)!!
        val obj = json.parseToJsonElement(mapped).jsonObject
        assertTrue("api_key 不得留在设置包", "api_key" !in obj)
        assertEquals("https://x", obj["api_url"]?.toString()?.trim('"'))

        // 提取的是明文 key，由 applier 按加密态落盘（不能直接写明文）
        assertEquals("nvapi-SECRET", BackupContentMapper.extractLlzApiKey(raw))
    }

    @Test
    fun `无api_key时凭证提取返回null`() {
        val raw = """{"values":{"api_url":"https://x"}}"""
        assertNull(BackupContentMapper.extractLlzApiKey(raw))
    }

    @Test
    fun `llz chat包装对象转裸数组`() {
        val raw = """{"messages":[{"role":"user","content":"你好","id":"a","timestamp":1},{"role":"assistant","content":"嗨","id":"b","timestamp":2}]}"""
        val mapped = BackupContentMapper.map(BackupContentMapper.Source.LLZ_1_9_0, BackupCategory.CHAT, raw)!!
        val arr = json.parseToJsonElement(mapped).jsonArray
        assertEquals(2, arr.size)
        assertEquals("你好", arr[0].jsonObject["content"]?.toString()?.trim('"'))
    }

    @Test
    fun `llz memory包装对象转裸数组`() {
        val raw = """{"items":[{"id":"m1","content":"记忆"}],"exchangeCount":2}"""
        val mapped = BackupContentMapper.map(BackupContentMapper.Source.LLZ_1_9_0, BackupCategory.MEMORY, raw)!!
        val arr = json.parseToJsonElement(mapped).jsonArray
        assertEquals(1, arr.size)
        assertEquals("记忆", arr[0].jsonObject["content"]?.toString()?.trim('"'))
    }

    @Test
    fun `compaction路径被显式登记为可忽略`() {
        assertTrue(BackupCategory.isIgnorableExternalPath("files/compaction"))
        // 篡改包路径不得放过
        org.junit.Assert.assertFalse(BackupCategory.isIgnorableExternalPath("files/unknown"))
        org.junit.Assert.assertFalse(BackupCategory.isIgnorableExternalPath("../../etc/passwd"))
    }
}
