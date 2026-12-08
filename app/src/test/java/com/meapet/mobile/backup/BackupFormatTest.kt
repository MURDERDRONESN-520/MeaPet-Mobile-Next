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

import com.meapet.mobile.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class BackupFormatTest {

    /** 文案桩（i18n 批E）：decode 的拒绝文案走注入 resolver，断言钉「«R<id>»:args」形。 */
    private fun stubText(res: Int, vararg args: Any?): String = "«R$res»:" + args.joinToString(":")

    @Test
    fun roundtrip_keepsTwoLevelVersionsBytesAndPaths() {
        val manifest = BackupManifest(
            format = BackupFormat.SUPPORTED_FORMAT,
            createdAt = "2026-10-20T023000Z",
            entries = listOf(
                ManifestEntry("chat", schema = 1, bytes = 1_048_576, path = "files/chat"),
                ManifestEntry("settings", schema = 1, bytes = 2_048, path = "files/settings"),
                ManifestEntry("wallpaper", schema = 1, bytes = 640, path = "files/wallpaper/wallpaper_123.jpg"),
            ),
        )
        val back = BackupFormat.decode(BackupFormat.encode(manifest), ::stubText)
        assertEquals(manifest, back)
        assertTrue(back.entries.all { BackupFormat.entrySupported(it) })
        assertEquals(1_048_576L, back.entries[0].bytes)
        assertEquals("files/wallpaper/wallpaper_123.jpg", back.entries[2].path)
    }

    @Test
    fun encodedText_hasNoSha256Field() {
        val text = BackupFormat.encode(
            BackupManifest(1, "t", listOf(ManifestEntry("memory", 1, 5, "files/memory")))
        )
        assertFalse("sha256 已剪除，编码结果不应带该字段", text.contains("sha256"))
    }

    @Test
    fun formatMismatch_rejectsWholePackage() {
        val text = BackupFormat.encode(BackupManifest(2, "t", emptyList()))
        try {
            BackupFormat.decode(text, ::stubText)
            fail("format=2 竟然被放行")
        } catch (expected: ManifestRejectException) {
            // 批E：拒绝文案已资源化（backup_format_unsupported_fmt，带 format 值实参），钉 id
            assertEquals("«R${R.string.backup_format_unsupported_fmt}»:2", expected.message)
        }
    }

    /**
     * 会话条目已升到 schema 2（裸数组 → 带 `dataVersion` 的信封）。
     * 这条原先断言的是"schema=2 要拒"，钉的其实是**旧格式**——规格变了断言必须跟着变，
     * 否则测试会把已经修好的行为再钉回去一次。
     *
     * memory/knowledge 同一批升到 2（data-forward-conversion-module）：旧 schema 1 是
     * 真实存在过的出端形状（memory 自 1.8.0、knowledge 在 1.8.1 开发周期内），经
     * LEGACY_ACCEPTED 收下后由各自的单向升级链升上来。
     */
    @Test
    fun entrySchemaTooNew_orUnknownName_rejectsThatEntryOnly() {
        assertTrue("chat schema 2 是当前写侧版本", BackupFormat.entrySupported(ManifestEntry("chat", schema = 2, bytes = 1, path = "files/chat")))
        assertTrue("v1 包要能导进来（导入后走单向升级链）", BackupFormat.entrySupported(ManifestEntry("chat", schema = 1, bytes = 1, path = "files/chat")))
        assertFalse("比应用新的会话条目一律拒", BackupFormat.entrySupported(ManifestEntry("chat", schema = 3, bytes = 1, path = "files/chat")))
        assertTrue("memory schema 2 是当前写侧版本", BackupFormat.entrySupported(ManifestEntry("memory", schema = 2, bytes = 1, path = "files/memory")))
        assertTrue("1.8.0 野外包的 memory schema 1 要能导进来", BackupFormat.entrySupported(ManifestEntry("memory", schema = 1, bytes = 1, path = "files/memory")))
        assertFalse("比应用新的 memory 条目一律拒", BackupFormat.entrySupported(ManifestEntry("memory", schema = 3, bytes = 1, path = "files/memory")))
        assertTrue("knowledge schema 2 是当前写侧版本", BackupFormat.entrySupported(ManifestEntry("knowledge", schema = 2, bytes = 1, path = "files/knowledge")))
        assertTrue("开发周期内的 knowledge schema 1 要能导进来", BackupFormat.entrySupported(ManifestEntry("knowledge", schema = 1, bytes = 1, path = "files/knowledge")))
        assertFalse(BackupFormat.entrySupported(ManifestEntry("secrets", schema = 1, bytes = 1, path = "files/secrets")))
        assertEquals(null, BackupCategory.fromEntryName("secrets"))
        assertEquals(BackupCategory.WALLPAPER, BackupCategory.fromEntryName("wallpaper"))
    }

    @Test
    fun fromPath_mapsFixedAndPrefixedPaths() {
        assertEquals(BackupCategory.CHAT, BackupCategory.fromPath("files/chat"))
        assertEquals(BackupCategory.SETTINGS, BackupCategory.fromPath("files/settings"))
        assertEquals(BackupCategory.WALLPAPER, BackupCategory.fromPath("files/wallpaper/任意名.png"))
        assertEquals(null, BackupCategory.fromPath("files/unknown"))
        assertEquals(null, BackupCategory.fromPath("manifest.json"))
    }
}
