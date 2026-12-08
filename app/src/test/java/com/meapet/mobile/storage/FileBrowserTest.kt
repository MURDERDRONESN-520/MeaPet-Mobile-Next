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

import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * built-in-file-picker 内置选择器浏览核心的反证（抄 AOSP DocumentsUI 的语义，Apache-2.0）。
 *
 * 钉的是判定规则（过滤 / 排序 / 隐藏 / 越界 / 面包屑 / 回上级），不是渲染——
 * 用真临时目录跑，所以这些规则在 JVM 上就是实跑，不是 mock。
 */
class FileBrowserTest {

    private lateinit var root: File

    private fun touch(name: String, bytes: Int = 1, modifiedAt: Long = 0L): File =
        File(root, name).apply {
            parentFile?.mkdirs()
            writeBytes(ByteArray(bytes) { 7 })
            if (modifiedAt != 0L) setLastModified(modifiedAt)
        }

    @Before
    fun setUp() {
        root = Files.createTempDirectory("picker_probe").toFile()
        root.mkdirs()
    }

    // ── MIME 组 → 扩展名 ──────────────────────────────

    /** 备份导入那组含 octet-stream：与 SAF 同一口径——octet-stream 是「什么都收」的兜底，不按扩展名卡。 */
    @Test
    fun `octet-stream 那组不过滤`() {
        assertNull(FileBrowser.extensionsFor(listOf("application/zip", "application/x-zip-compressed", "application/octet-stream")))
        assertNull(FileBrowser.extensionsFor(listOf("*/*")))
        assertNull(FileBrowser.extensionsFor(emptyList()))
    }

    @Test
    fun `zip 组只收 zip 扩展名`() {
        val ext = FileBrowser.extensionsFor(listOf("application/zip"))!!
        assertTrue(ext.contains("zip"))
        val e = FileBrowser.Entry(File(root, "a.txt"), isDirectory = false, size = 1, lastModified = 0)
        assertFalse("zip 组不该收 .txt", FileBrowser.accepts(e, ext))
        val z = FileBrowser.Entry(File(root, "pkg.zip"), isDirectory = false, size = 1, lastModified = 0)
        assertTrue("zip 组该收 .zip", FileBrowser.accepts(z, ext))
    }

    @Test
    fun `image 族收常见图片不收别的`() {
        val ext = FileBrowser.extensionsFor(listOf("image/*"))!!
        for (n in listOf("photo.jpg", "photo.jpeg", "立绘.png", "avatar.webp")) {
            assertTrue("$n 该收", FileBrowser.accepts(FileBrowser.Entry(File(root, n), false, 1, 0), ext))
        }
        assertFalse(".zip 不该被 image 族收",
            FileBrowser.accepts(FileBrowser.Entry(File(root, "x.zip"), false, 1, 0), ext))
    }

    /** 没登记过的通配族不猜，整组放行（宁可放行也不误拦一个用户能用的文件）。 */
    @Test
    fun `未知通配族放行全部`() {
        assertNull(FileBrowser.extensionsFor(listOf("audio/*")))
    }

    // ── 列目录：目录优先、隐藏剔除、越界剔除、排序稳定 ────

    @Test
    fun `目录排在文件前且按名排`() {
        touch("bbb.txt")
        touch("aaa.txt")
        File(root, "Zdir").mkdirs()
        File(root, "adir").mkdirs()
        val names = FileBrowser.listDir(root, emptyList()).map { it.name }
        assertEquals("目录应在前、组内按名（大小写不敏感）", listOf("adir", "Zdir", "aaa.txt", "bbb.txt"), names)
    }

    /** DocumentsUI 的 filterHiddenFiles 默认 true：点开头不进清单。 */
    @Test
    fun `隐藏文件不进清单`() {
        touch(".nomedia")
        touch("visible.txt")
        File(root, ".hiddenDir").mkdirs()
        val names = FileBrowser.listDir(root, emptyList()).map { it.name }
        assertFalse("隐藏文件混进来了", names.contains(".nomedia"))
        assertFalse("隐藏目录混进来了", names.contains(".hiddenDir"))
        assertEquals(listOf("visible.txt"), names)
    }

    /** `Android/data` 连「所有文件访问权限」也不给写读；列出来只会得到一个点不开（本仓也不写这两处）。
     *  探针在 `Android` 这一层里列——data/obb 是它的直接子项。 */
    @Test
    fun `Android data 与 obb 不进清单`() {
        val android = File(root, "Android").apply { mkdirs() }
        File(android, "data").mkdirs()
        File(android, "obb").mkdirs()
        File(android, "media").mkdirs()
        val names = FileBrowser.listDir(android, emptyList()).map { it.name }
        assertFalse("data 该被剔除", names.contains("data"))
        assertFalse("obb 该被剔除", names.contains("obb"))
        assertTrue("Android 目录里其余子项照常列", names.contains("media"))
    }

    @Test
    fun `按大小与日期排目录不参与比大小`() {
        val sizeProbe = File(root, "size").apply { mkdirs() }
        File(sizeProbe, "small.txt").writeBytes(ByteArray(1) { 7 })
        File(sizeProbe, "big.txt").writeBytes(ByteArray(1000) { 7 })
        File(sizeProbe, "dir").mkdirs()
        val bySize = FileBrowser.listDir(sizeProbe, emptyList(), FileBrowser.SortBy.SIZE)
        assertEquals("目录仍在最前", "dir", bySize.first().name)
        assertEquals("文件按大小降序", listOf("dir", "big.txt", "small.txt"), bySize.map { it.name })

        val dateProbe = File(root, "date").apply { mkdirs() }
        File(dateProbe, "old.txt").apply { writeBytes(ByteArray(1) { 7 }); setLastModified(System.currentTimeMillis() - 100_000) }
        File(dateProbe, "new.txt").apply { writeBytes(ByteArray(1) { 7 }); setLastModified(System.currentTimeMillis()) }
        File(dateProbe, "dir").mkdirs()
        val byDate = FileBrowser.listDir(dateProbe, emptyList(), FileBrowser.SortBy.DATE)
        assertEquals(listOf("dir", "new.txt", "old.txt"), byDate.map { it.name })
    }

    /** 目录读不到不抛，给空表——选择器对单目录失败的处理是「这里没有东西」。 */
    @Test
    fun `读不到的目录返回空表不抛`() {
        val missing = File(root, "nope")
        assertEquals(emptyList<FileBrowser.Entry>(), FileBrowser.listDir(missing, emptyList()))
    }

    // ── 面包屑 / 回上级 ────────────────────────────────

    @Test
    fun `面包屑首段是挂载根其余是路径段`() {
        val deep = File(root, "Download/备份包")
        deep.mkdirs()
        assertEquals(
            listOf(root.name, "Download", "备份包"),
            FileBrowser.breadcrumbs(deep, root),
        )
        assertEquals("在根上只出根一段", listOf(root.name), FileBrowser.breadcrumbs(root, root))
    }

    @Test
    fun `回上级不越过挂载根`() {
        val deep = File(root, "Download/sub")
        deep.mkdirs()
        assertEquals(File(root, "Download"), FileBrowser.parentOf(deep, root))
        assertEquals(root, FileBrowser.parentOf(File(root, "Download"), root))
        assertNull("已在挂载根 → 没有上级（不往 /storage 爬）", FileBrowser.parentOf(root, root))
    }

    // ── 搜索框过滤 ────────────────────────────────────

    /** 搜索框只滤文件、不滤目录：目录是往回/往里走的手段，滤掉它用户就出不去了。 */
    @Test
    fun `搜索框滤文件不滤目录`() {
        touch("备份包.zip")
        touch("说明.txt")
        File(root, "Download").mkdirs()
        val all = FileBrowser.listDir(root, emptyList())
        val filtered = FileBrowser.filterQuery(all, "备份")
        assertTrue("匹配的文件要留", filtered.any { it.name == "备份包.zip" })
        assertFalse("不匹配的文件要滤掉", filtered.any { it.name == "说明.txt" })
        assertTrue("目录恒留", filtered.any { it.name == "Download" })
        assertEquals("空查询不过滤", all.size, FileBrowser.filterQuery(all, "  ").size)
    }

    // ── 隐藏文件开关 ──────────────────────────────────

    /** 默认隐藏（DocumentsUI 的 filterHiddenFiles 默认 true）；显式开开关才显示。 */
    @Test
    fun `隐藏文件默认不显示开关打开才显示`() {
        touch(".hidden.zip")
        touch("visible.zip")
        assertFalse(FileBrowser.listDir(root, emptyList()).any { it.name == ".hidden.zip" })
        assertTrue(FileBrowser.listDir(root, emptyList(), showHidden = true).any { it.name == ".hidden.zip" })
    }

    // ── 写侧落点：挡路径穿越与隐藏名 ──────────────────

    /** 内置通道第一次往公共目录写文件，名字规则必须先钉住：带斜杠的名字不能爬出所选目录。 */
    @Test
    fun `saveTarget 挡路径穿越`() {
        assertNull("空名不给保存", FileBrowser.saveTarget(root, "   ", "zip"))
        assertNull("只有斜杠的名字不能用", FileBrowser.saveTarget(root, "/", "zip"))
        assertNull(".. 不是文件名", FileBrowser.saveTarget(root, "..", "zip"))
        assertNull("点开头的名字被挡（选择器不产隐藏文件）", FileBrowser.saveTarget(root, ".evil", "zip"))
        // 相对穿越只取最后一段：落点始终在 dir 之内
        val escaped = FileBrowser.saveTarget(root, "../../meapet", "zip")
        assertNotNull(escaped)
        assertEquals(File(root, "meapet.zip").absolutePath, escaped!!.absolutePath)
    }

    @Test
    fun `saveTarget 补扩展名不重复加`() {
        assertEquals(File(root, "a.zip").absolutePath, FileBrowser.saveTarget(root, "a", "zip")!!.absolutePath)
        assertEquals("已有扩展名不重复加", File(root, "a.zip").absolutePath, FileBrowser.saveTarget(root, "a.zip", "zip")!!.absolutePath)
        assertEquals("大小写不敏感", File(root, "a.zip").absolutePath, FileBrowser.saveTarget(root, "a.ZIP", "zip")!!.absolutePath)
        assertEquals("无扩展名要求时原样", File(root, "notes").absolutePath, FileBrowser.saveTarget(root, "notes", "")!!.absolutePath)
    }
}
