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
        // 半成品目录、补完回滚残留都不该入包
        File(root, ".tmp-123").apply { mkdirs() }.let { File(it, "half.bin").writeText("x") }
        File(root, ".bak-456").apply { mkdirs() }.let { File(it, "meta.json").writeText("{}") }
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
        assertFalse("补完回滚残留 .bak- 不该进包（幽灵套）", names.any { it.contains(".bak-") })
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

    /**
     * 仅存差异派生：派生目录只放补丁 moc3 + 改写引用的 model3.json + meta，贴图靠 ../源id/ 引用。
     * 备份往返后两条都要在、引用仍能解析到恢复的源贴图，且 bundle 里贴图只有一份（治翻倍）。
     */
    @Test
    fun derivedCrossDirReferencesSurviveRoundTrip() {
        val root = tmp.newFolder("pet")
        // 源：meta + model3（含 Textures）+ moc3 + 唯一一份贴图
        val src = File(root, "live2d-src").apply { mkdirs() }
        File(src, "meta.json").writeText("""{"name":"源","type":"live2d"}""")
        File(src, "mea.model3.json").writeText("""{"FileReferences":{"Moc":"mea.moc3","Textures":["tex.png"]}}""")
        File(src, "mea.moc3").writeBytes(byteArrayOf(1, 2, 3))
        File(src, "tex.png").writeBytes(byteArrayOf(9, 9, 9))
        // 派生：仅三件，贴图引用 ../live2d-src/tex.png
        val derived = File(root, "live2d-derived").apply { mkdirs() }
        File(derived, "meta.json").writeText("""{"name":"去水印","type":"live2d","derivedFrom":"live2d-src"}""")
        File(derived, "mea.model3.json").writeText(
            """{"FileReferences":{"Moc":"mea.moc3","Textures":["../live2d-src/tex.png"]}}""",
        )
        File(derived, "mea.moc3").writeBytes(byteArrayOf(4, 5, 6)) // 补丁版，与源不同

        val out = File(tmp.root, "b.zip")
        assertTrue(PetFormsBundle.build(root, "live2d:live2d-derived", out))

        // 治翻倍的机器断言：bundle 里 tex.png 条目只有一份
        val names = java.util.zip.ZipFile(out).use { z -> z.entries().toList().map { it.name } }
        assertEquals("贴图在 bundle 里只占一份", 1, names.count { it.endsWith("tex.png") })

        val dst = tmp.newFolder("restored")
        PetFormsBundle.restore(out, dst)
        assertTrue("源恢复了", File(dst, "live2d-src/tex.png").isFile)
        assertTrue("派生恢复了", File(dst, "live2d-derived/mea.moc3").isFile)
        // 此测试类无 Robolectric，JVM 下 org.json 是桩（getJSONObject 返回 null），故用文本断言。
        val derivedModelText = File(dst, "live2d-derived/mea.model3.json").readText()
        assertTrue(
            "跨目录引用在往返后原样保留：$derivedModelText",
            derivedModelText.contains("../live2d-src/tex.png"),
        )
        // 引用解析到恢复后的源贴图（pet 根内跨 id 子目录）
        val resolved = File(File(dst, "live2d-derived"), "../live2d-src/tex.png").canonicalFile
        assertTrue("解析到恢复后的源贴图", resolved.isFile)
        org.junit.Assert.assertArrayEquals(
            "解析出的是源文件本体", byteArrayOf(9, 9, 9), resolved.readBytes(),
        )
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
