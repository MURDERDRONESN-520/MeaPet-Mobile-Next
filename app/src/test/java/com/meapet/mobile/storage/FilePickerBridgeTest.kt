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

package com.meapet.mobile.storage

import android.net.Uri
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * FilePickerBridge 的反证（built-in-file-picker）。
 *
 * 这条桥是整个内置通道的承重点：下游九处只认 `contentResolver.openInputStream/openOutputStream(uri)`，
 * 而内置选择器给的是 `java.io.File`。桥不成立就得改九处契约（人裁核心三明确要避免那个改动面）。
 *
 * 反证用 Robolectric 的**真实** ContentResolver（不 registerInputStream、不 mock）——
 * 只有真 resolver 才证明「`file://` 这条 scheme 它自己会处理」，而不是因为我们替它铺好了桩。
 */
@RunWith(RobolectricTestRunner::class)
class FilePickerBridgeTest {

    private val ctx get() = RuntimeEnvironment.getApplication()

    /** 读方向：真 resolver 能开 file:// 的流，且内容就是那个文件（这是桥成立的正证）。 */
    @Test
    fun `读方向真resolver能开file流`() {
        val f = File.createTempFile("bridge_read", ".zip")
        try {
            f.writeBytes("AES-256-payload".toByteArray())
            val uri = FilePickerBridge.uriForRead(f)
            assertEquals("file", uri.scheme)
            val got = ctx.contentResolver.openInputStream(uri)?.use { it.readBytes() }
            assertNotNull("真 resolver 没接住 file:// —— 这条桥不成立，九处契约必须改", got)
            assertEquals("AES-256-payload", String(got!!))
        } finally {
            f.delete()
        }
    }

    /** 写方向：导出侧（聊天导出 / 备份导出）走的 openOutputStream 同样接得住 file://。 */
    @Test
    fun `写方向真resolver能写file流`() {
        val dir = createTempDir()
        try {
            val uri = FilePickerBridge.uriForSave(dir, "meapet_export", "zip")
            assertNotNull("saveTarget 没给出落点", uri)
            val opened = ctx.contentResolver.openOutputStream(uri!!)
            assertNotNull("真 resolver 开不了 file:// 的输出流——导出侧接不上内置通道", opened)
            opened!!.use { it.write("bytes-out".toByteArray()) }
            val written = File(dir, "meapet_export.zip")
            assertTrue("写的不是期望的路径", written.isFile)
            assertEquals("bytes-out", written.readText())
        } finally {
            dir.deleteRecursively()
        }
    }

    /** file:// 只能在进程内用：跨 app 交接必须换 FileProvider（钉住这条边界不被误用）。 */
    @Test
    fun `file的Uri是本机路径形态`() {
        val f = File.createTempFile("bridge_shape", ".json")
        try {
            val uri = FilePickerBridge.uriForRead(f)
            assertEquals(f.absolutePath, uri.path)
            // 下游那几处 displayName 的兜底（AttachmentStore 用 lastPathSegment）在这里仍给得出文件名
            assertEquals(f.name, uri.lastPathSegment)
        } finally {
            f.delete()
        }
    }

    /** 浏览期间文件被删：交出去的不是幽灵。 */
    @Test
    fun `被删的文件不交出去`() {
        val a = File.createTempFile("alive", ".zip")
        val b = File.createTempFile("gone", ".zip")
        b.delete()
        try {
            val kept = FilePickerBridge.existing(listOf(a, b))
            assertEquals(listOf(a.absolutePath), kept.map { it.absolutePath })
        } finally {
            a.delete()
        }
    }

    /** 目录不能被当文件交出去。 */
    @Test
    fun `目录不算可交接的选中项`() {
        val dir = createTempDir()
        try {
            assertTrue(FilePickerBridge.existing(listOf(dir)).isEmpty())
        } finally {
            dir.deleteRecursively()
        }
    }

    /**
     * 写侧落点不能被「实存过滤」筛掉（这条钉的是我修掉的一个真 bug）：
     * 保存目标此刻**还不存在**，若用读侧的 existing() 去筛它，每次内置导出都筛成空 →
     * 出口拿到 null → 被当用户取消，导出从来没写出去过。
     */
    @Test
    fun `写侧落点不要求已存在`() {
        val dir = createTempDir()
        try {
            val target = FileBrowser.saveTarget(dir, "meapet_new", "zip")!!
            assertFalse("前置事实：这个落点此刻确实不存在", target.exists())
            assertNotNull("写侧确认把它当取消（内置导出会静默失败）", FilePickerBridge.saveTargetOf(listOf(target)))
            assertEquals(target.absolutePath, FilePickerBridge.saveTargetOf(listOf(target))!!.absolutePath)
            // 对照：读侧那条确实要求实存
            assertTrue("读侧仍应剔掉不存在的文件", FilePickerBridge.existing(listOf(target)).isEmpty())
        } finally {
            dir.deleteRecursively()
        }
    }

    private fun createTempDir(): File {
        val d = File(System.getProperty("java.io.tmpdir"), "bridge_dir_${System.nanoTime()}")
        d.mkdirs()
        return d
    }
}
