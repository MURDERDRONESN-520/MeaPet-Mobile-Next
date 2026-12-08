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
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * 形象 bundle：整目录打进一个条目（备份格式一个类别只允许一个条目），
 * 再原样解开、选中键跟着走；越界条目必须拒。
 */
class PetFormsBundleTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private fun petRootWith(vararg ids: String): File {
        val root = tmp.newFolder("pet")
        ids.forEach { id ->
            val dir = File(root, id).apply { mkdirs() }
            File(dir, "meta.json").writeText("""{"name":"$id","type":"live2d"}""")
            File(dir, "mea.model3.json").writeText("{}")
            File(dir, "面").mkdirs()
            File(dir, "面/tex.png").writeText("png")
        }
        // 半成品目录不该入包
        File(root, ".tmp-123").apply { mkdirs() }.let { File(it, "half.bin").writeText("x") }
        return root
    }

    @Test
    fun buildPacksEveryFormAndSelectedKey() {
        val root = petRootWith("live2d-1", "png-2")
        val out = File(tmp.root, "bundle.zip")
        assertTrue(PetFormsBundle.build(root, "png-2", out))

        val names = java.util.zip.ZipFile(out).use { z -> z.entries().toList().map { it.name } }
        assertTrue(names.contains(PetFormsBundle.SELECTED_ENTRY))
        assertTrue(names.any { it == "pet/live2d-1/meta.json" })
        assertTrue(names.any { it == "pet/png-2/面/tex.png" })
        assertFalse("半成品目录不该进包", names.any { it.contains(".tmp-") })
        assertEquals("png-2", PetFormsBundle.readSelected(out))
    }

    @Test
    fun emptyDirectoryProducesNothing() {
        val root = tmp.newFolder("pet")
        assertFalse(PetFormsBundle.build(root, null, File(tmp.root, "b.zip")))
    }

    @Test
    fun selectedIsNullWhenBlank() {
        val root = petRootWith("a")
        val out = File(tmp.root, "b.zip")
        PetFormsBundle.build(root, null, out)
        assertNull(PetFormsBundle.readSelected(out))
    }

    @Test
    fun restoreRoundTripsAndValidatesSelection() {
        val src = petRootWith("live2d-1")
        val out = File(tmp.root, "b.zip")
        PetFormsBundle.build(src, "live2d:live2d-1", out)

        val dst = tmp.newFolder("restored")
        PetFormsBundle.restore(out, dst)
        assertTrue(File(dst, "live2d-1/meta.json").isFile)
        assertTrue(File(dst, "live2d-1/面/tex.png").isFile)
        assertTrue(PetFormsBundle.exists(dst, "live2d:live2d-1"))
        assertFalse(PetFormsBundle.exists(dst, "png:nope"))
    }

    @Test
    fun restoreRejectsPathTraversal() {
        val evil = File(tmp.root, "evil.zip")
        ZipOutputStream(evil.outputStream()).use { z ->
            z.putNextEntry(ZipEntry("pet/../escape.txt"))
            z.write("x".toByteArray())
            z.closeEntry()
        }
        val dst = tmp.newFolder("dst")
        val threw = runCatching { PetFormsBundle.restore(evil, dst) }.isFailure
        assertTrue("越界条目必须拒", threw)
        assertFalse(File(tmp.root, "escape.txt").exists())
    }
}
