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

import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * 聊天附件 bundle：整个 `chat_attachments` 目录打进一个条目（备份格式一个类别只允许一个条目），
 * 再原样解开——文件名（= 附件 id）必须原样回来，历史消息靠它认回文件；越界条目必须拒。
 */
class AttachmentBundleTest {

    @get:Rule
    val tmp = TemporaryFolder()

    /** 落盘正文 = 文件名本身，往返后可直接断言内容没串档。 */
    private fun attachmentsDirWith(vararg names: String): File {
        val dir = tmp.newFolder("chat_attachments")
        names.forEach { File(dir, it).writeText(it) }
        return dir
    }

    @Test
    fun buildPacksEveryFile() {
        val src = attachmentsDirWith("att-1.jpg", "att-2.txt")
        val out = File(tmp.root, "bundle.zip")
        assertTrue(AttachmentBundle.build(src, out))
        val names = java.util.zip.ZipFile(out).use { z -> z.entries().toList().map { it.name } }
        assertTrue(names.containsAll(listOf("attachments/att-1.jpg", "attachments/att-2.txt")))
    }

    @Test
    fun emptyDirectoryProducesNothing() {
        val src = tmp.newFolder("chat_attachments")
        assertFalse(AttachmentBundle.build(src, File(tmp.root, "b.zip")))
    }

    @Test
    fun restoreRoundTripsKeepingFileNames() {
        val src = attachmentsDirWith("att-1.jpg", "att-2.txt")
        val out = File(tmp.root, "b.zip")
        AttachmentBundle.build(src, out)

        val dst = tmp.newFolder("restored")
        AttachmentBundle.restore(out, dst)
        assertTrue(File(dst, "att-1.jpg").isFile)
        assertEquals("att-2.txt", File(dst, "att-2.txt").readText())
    }

    @Test
    fun restoreRejectsPathTraversal() {
        val evil = File(tmp.root, "evil.zip")
        ZipOutputStream(evil.outputStream()).use { z ->
            z.putNextEntry(ZipEntry("attachments/../escape.txt"))
            z.write("x".toByteArray())
            z.closeEntry()
        }
        val dst = tmp.newFolder("dst")
        val threw = runCatching { AttachmentBundle.restore(evil, dst) }.isFailure
        assertTrue("越界条目必须拒", threw)
        assertFalse(File(tmp.root.parentFile, "escape.txt").exists())
    }

    @Test
    fun restoreRejectsNestedAndOffPrefixEntries() {
        val evil = File(tmp.root, "nested.zip")
        ZipOutputStream(evil.outputStream()).use { z ->
            z.putNextEntry(ZipEntry("other/att.txt"))
            z.write("x".toByteArray())
            z.closeEntry()
            z.putNextEntry(ZipEntry("attachments/sub/att.txt"))
            z.write("x".toByteArray())
            z.closeEntry()
        }
        val dst = tmp.newFolder("dst2")
        assertTrue("不在 attachments/ 直下或嵌套的条目必须拒",
            runCatching { AttachmentBundle.restore(evil, dst) }.isFailure)
        assertFalse(File(dst, "att.txt").exists())
    }
}
