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
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class BackupCollectorTest {

    private val chatText = """[{"role":"user","content":"原文里的换行\n不该被改写"}]"""
    private val memoryText = """[{"id":"m1","type":"FACTUAL","content":"保持原样"}]"""

    private val dir: File = Files.createTempDirectory("collector_probe").toFile()

    private fun sources(
        chat: String? = chatText,
        memory: String? = memoryText,
        knowledge: String? = null,
    ) = BackupSources(
        settingsPrefs = mutablePreferencesOf().apply {
            this[stringPreferencesKey("model")] = "某模型"
            this[stringPreferencesKey("api_key")] = "sk-SECRET"
        },
        chatText = chat,
        memoryText = memory,
        knowledgeText = knowledge,
        wallpaperFile = File(dir, "wallpaper_1700000000.jpg").apply {
            writeBytes(ByteArray(7) { 3 })
        },
    )

    @Test
    fun passthrough_keepsSourceBytesUnchanged() {
        val byPath = BackupCollector
            .collect(setOf(BackupCategory.CHAT, BackupCategory.MEMORY), sources())
            .associateBy { it.zipPath }
        assertEquals(chatText, (byPath["files/chat"] as BackupItem.Text).content)
        assertEquals(memoryText, (byPath["files/memory"] as BackupItem.Text).content)
    }

    @Test
    fun unselectedOrMissingSources_doNotEnterPackage() {
        assertEquals(
            listOf("files/settings"),
            BackupCollector.collect(setOf(BackupCategory.SETTINGS), sources()).map { it.zipPath }
        )
        assertEquals(
            listOf("files/wallpaper/wallpaper_1700000000.jpg"),
            BackupCollector
                .collect(setOf(BackupCategory.CHAT, BackupCategory.WALLPAPER), sources(chat = null))
                .map { it.zipPath }
        )
        assertTrue(
            BackupCollector.collect(
                BackupCategory.values().toSet(),
                BackupSources(settingsPrefs = null, wallpaperFile = null)
            ).isEmpty()
        )
    }

    @Test
    fun knowledgeEntry_isPassthroughWhenPresent_absentWhenLibraryEmpty() {
        // 生成式导出：包里就是存储现解的当前版本 JSON，本层不做任何重编码
        val knowledgeText =
            """[{"id":"k1","date":"2026-11-17","content":"今天去了海边","events":[{"id":"e1","text":"看海"}]}]"""
        val byPath = BackupCollector
            .collect(setOf(BackupCategory.KNOWLEDGE), sources(knowledge = knowledgeText))
            .associateBy { it.zipPath }
        assertEquals(knowledgeText, (byPath["files/knowledge"] as BackupItem.Text).content)

        // 库空（没东西可导）：类别不进包，也不进"本机可导"清单；有导出文本才报告可用
        assertTrue(BackupCollector.collect(setOf(BackupCategory.KNOWLEDGE), sources()).isEmpty())
        assertFalse(BackupCategory.KNOWLEDGE in BackupCollector.availableCategories(sources()))
        assertTrue(
            BackupCategory.KNOWLEDGE in BackupCollector.availableCategories(sources(knowledge = knowledgeText))
        )
    }

    @Test
    fun settingsEntry_isWhitelistFiltered() {
        val text = (BackupCollector.collect(setOf(BackupCategory.SETTINGS), sources()).first()
            as BackupItem.Text).content
        assertTrue(text.contains("某模型"))
        assertFalse("api_key 不应进设置条目", text.contains("sk-SECRET"))
    }

    @Test
    fun wallpaper_usesDiskNameUnderPrefix() {
        val item = BackupCollector.collect(setOf(BackupCategory.WALLPAPER), sources()).first()
        assertEquals("files/wallpaper/wallpaper_1700000000.jpg", item.zipPath)
        assertTrue(item is BackupItem.FileSource)
    }

    @Test
    fun sanitizeWallpaperName_narrowsToLeafAndCharset() {
        assertEquals("wallpaper_1.jpg", BackupCollector.sanitizeWallpaperName("wallpaper_1.jpg"))
        assertEquals("a_b_c.jpg", BackupCollector.sanitizeWallpaperName("a b\"c.jpg"))
        assertEquals("x.jpg", BackupCollector.sanitizeWallpaperName("/tmp/../../x.jpg"))
        assertEquals("wallpaper.jpg", BackupCollector.sanitizeWallpaperName("///"))
        val long = BackupCollector.sanitizeWallpaperName("n".repeat(300) + ".jpg")
        assertTrue(long.length <= 96 && !long.contains('/'))
    }

    @Test
    fun collectedPaths_areAllAcceptedByWriter() {
        val items = BackupCollector.collect(BackupCategory.values().toSet(), sources())
        assertEquals(5, items.size)
        val sink = File(dir, "out.zip")
        runBlocking {
            BackupExporter.writeBackup(sink.outputStream(), "pw".toCharArray(), items, "t")
        }
        assertTrue(sink.length() > 0)
    }

    @Test
    fun writer_rejectsIndependentDotDotSegment_butAcceptsDottedName() {
        // 段为 ".." 才是越界；名字里带连续点（..2.jpg）是合法现名，不该被误杀
        runBlocking {
            BackupExporter.writeBackup(
                File(dir, "dotted.zip").outputStream(), "pw".toCharArray(),
                listOf(BackupItem.Text("files/wallpaper/..2.jpg", "x")), "t"
            )
        }
        try {
            runBlocking {
                BackupExporter.writeBackup(
                    File(dir, "escape.zip").outputStream(), "pw".toCharArray(),
                    listOf(BackupItem.Text("files/../escape", "x")), "t"
                )
            }
            throw AssertionError("独立 .. 段竟然被放行")
        } catch (expected: IllegalArgumentException) {
            assertTrue(expected.message!!.contains("越界"))
        }
    }
}
