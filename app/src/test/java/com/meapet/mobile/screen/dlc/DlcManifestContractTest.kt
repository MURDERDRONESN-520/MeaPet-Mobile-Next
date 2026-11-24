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
}
