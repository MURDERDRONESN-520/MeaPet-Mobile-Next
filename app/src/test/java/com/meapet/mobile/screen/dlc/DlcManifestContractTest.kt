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

package com.meapet.mobile.screen.dlc

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/**
 * `dlc.json` 声明文件契约（人裁 2026-11-23「对应版本是最基本的」）：
 * version 必填无默认；更高版本拒收并明说；已知版本放行。
 */
class DlcManifestContractTest {

    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun versionIsRequiredWithoutDefault() {
        val text = """{"id":"dlc-embedding","title":"x","files":["model_int8.onnx"]}"""
        assertFailsWith<Exception>("缺 version 的声明解析当场失败，不猜") {
            json.decodeFromString(DlcManifest.serializer(), text)
        }
    }

    @Test
    fun knownVersionPassesTheGate() {
        DlcPackManager.checkManifestVersion(1)
        DlcPackManager.checkManifestVersion(DlcPackManager.DLC_MANIFEST_VERSION)
    }

    @Test
    fun newerVersionIsRejectedWithBothNumbers() {
        val ex = assertFailsWith<IllegalStateException> {
            DlcPackManager.checkManifestVersion(DlcPackManager.DLC_MANIFEST_VERSION + 1)
        }
        val message = ex.message ?: ""
        assertTrue(message.contains("${DlcPackManager.DLC_MANIFEST_VERSION + 1}"), "要说清它实际是几版：$message")
        assertTrue(message.contains("${DlcPackManager.DLC_MANIFEST_VERSION}"), "要说清支持到几版：$message")
    }

    @Test
    fun manifestRoundTripsAllFourFields() {
        val manifest = DlcManifest(version = 1, id = "dlc-local-screen", title = "本地识屏", files = listOf("a.onnx"))
        val text = json.encodeToString(DlcManifest.serializer(), manifest)
        assertFalse(text.contains("null"))
        assertEquals(manifest, json.decodeFromString(DlcManifest.serializer(), text))
    }

    /**
     * 防呆（2026-11-27 fa-asr 踩坑）：新增包 id 必须同时登记 requiredByPack 与分发分支。
     * 漏登记的症状是导入时报「不是已知 DLC 包」——编译期查不出，只能靠契约测试钉住。
     */
    @Test
    fun everyKnownPackIdHasRequiredFilesEntry() {
        val mgr = DlcPackManager(org.mockito.Mockito.mock(android.content.Context::class.java))
        val knownIds = listOf(
            DlcPackManager.ID_LOCAL_SCREEN,
            DlcPackManager.ID_EMBEDDING,
            DlcPackManager.ID_TOOLBOX,
            DlcPackManager.ID_ASR,
        )
        knownIds.forEach { id ->
            assertTrue("包 id $id 必须登记在 requiredByPack（否则导入报「不是已知 DLC 包」）") {
                mgr.requiredByPack.containsKey(id)
            }
        }
    }

    @Test
    fun asrPackRequiresThreeFiles() {
        val mgr = DlcPackManager(org.mockito.Mockito.mock(android.content.Context::class.java))
        assertEquals(
            setOf("model.int8.onnx", "tokens.txt", "silero_vad.onnx"),
            mgr.requiredByPack[DlcPackManager.ID_ASR]?.toSet(),
        )
    }
}
