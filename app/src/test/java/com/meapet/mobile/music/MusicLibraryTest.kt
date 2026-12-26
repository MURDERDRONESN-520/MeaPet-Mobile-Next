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

package com.meapet.mobile.music

import android.net.Uri
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf

/**
 * 曲库存储与映射层的裁定口径（music-player 实现第一批）。
 *
 * 钉的都是提案里已裁的语义，不是实现细节：
 * - 「曲库」不是数据层的一条记录（人裁 2026-12-22 05:56:38）⇒ 它是目录扫描结果，
 *   文件被外部删掉条目就自然消失、不留悬空记录；
 * - 删曲库一首＝删本体＋清全部归属（人裁 2026-12-22 20:24:11）；
 * - 删自建盘＝只解散、文件与条目都不动（人裁 2026-12-21 16:49:48）；
 * - 条目↔盘多对多、盘那一格「添加音乐」只写映射不碰文件系统（丙档引用式）；
 * - 导入不得留下半条记录（tmp 写成功 → rename → 才落元数据）。
 */
@RunWith(RobolectricTestRunner::class)
class MusicLibraryTest {

    private lateinit var library: MusicLibrary

    @Before
    fun setUp() {
        val ctx = RuntimeEnvironment.getApplication()
        // 私有目录在 Robolectric 里跨用例可能共用；清内容但保留目录本身
        // （MusicLibrary 构造只做 mkdirs，若把目录整个删掉，后续 writeMeta 会 FileNotFoundException）
        File(ctx.filesDir, MusicLibrary.DIRECTORY_NAME).apply {
            deleteRecursively()
            mkdirs()
        }
        library = MusicLibrary(ctx)
    }

    private fun seedStream(uri: String, bytes: String) {
        shadowOf(RuntimeEnvironment.getApplication().contentResolver)
            .registerInputStream(Uri.parse(uri), bytes.byteInputStream())
    }

    private suspend fun importOne(name: String): MusicEntry {
        val uri = "content://music/$name"
        seedStream(uri, "bytes-$name")
        return (library.import(Uri.parse(uri)) as MusicLibrary.ImportResult.Accepted).entry
    }

    @Test
    fun `导入成功落文件与条目，曲库档即扫描结果`() = runBlocking {
        seedStream("content://music/first.mp3", "ID3fake-mp3-bytes")
        val result = library.import(Uri.parse("content://music/first.mp3"))

        assertTrue("白名单内的 mp3 应收下：${result}", result is MusicLibrary.ImportResult.Accepted)
        val entry = (result as MusicLibrary.ImportResult.Accepted).entry
        assertEquals("mp3", entry.extension)
        assertEquals(1, library.entries().size)
        assertNotNull("条目本体必须是磁盘文件", library.pathOf(entry.id))
        assertTrue(File(library.pathOf(entry.id)!!).exists())
        // 展示名与落盘文件名无关：文件名带 uuid 段，避免两份同名源互相覆盖
        assertTrue(File(library.pathOf(entry.id)!!).name.contains(entry.id))
    }

    @Test
    fun `opus 按自己的后缀入库，不被 mime 兜底改成 ogg`() = runBlocking {
        val bytes = javaClass.classLoader!!.getResourceAsStream("music/a.opus")!!.use { it.readBytes() }
        shadowOf(RuntimeEnvironment.getApplication().contentResolver)
            .registerInputStream(Uri.parse("content://music/a.opus"), bytes.inputStream())
        val result = library.import(Uri.parse("content://music/a.opus"))

        assertTrue("opus 已入白名单：${result}", result is MusicLibrary.ImportResult.Accepted)
        val entry = (result as MusicLibrary.ImportResult.Accepted).entry
        assertEquals("a.opus", entry.name)
        assertEquals("落盘与展示后缀都必须是 opus，不是 ogg", "opus", entry.extension)
        val path = library.pathOf(entry.id)!!
        assertTrue("落盘文件名后缀是 .opus", path.endsWith(".opus"))
        assertArrayEquals("逐字节一致", bytes, File(path).readBytes())
    }

    @Test
    fun `白名单外不收：不落文件也不落元数据`() = runBlocking {
        seedStream("content://music/notes.txt", "plain text")
        val result = library.import(Uri.parse("content://music/notes.txt"))

        assertTrue("txt 不在六种白名单内：${result}", result is MusicLibrary.ImportResult.Unsupported)
        assertTrue("曲库不得出现半条记录", library.entries().isEmpty())
        assertTrue("目录里不得留下这个文件", library.directory().listFiles().orEmpty().none {
            it.name.endsWith(".txt")
        })
    }

    @Test
    fun `复制失败不留半条记录：读不到流时既无文件也无条目`() = runBlocking {
        // 故意不注册输入流：openInputStream 回 null ⇒ 复制失败
        val result = library.import(Uri.parse("content://music/broken.mp3"))

        assertTrue("读不到流应判失败：${result}", result is MusicLibrary.ImportResult.Failed)
        assertTrue(library.entries().isEmpty())
        assertTrue("不得留下 .writing 临时文件", library.directory().listFiles().orEmpty().none {
            it.name.endsWith(".writing")
        })
    }

    @Test
    fun `删曲库一首＝删本体并清它在每张盘里的归属`() = runBlocking {
        val entries = listOf("content://music/a.mp3", "content://music/b.mp3").map { uri ->
            seedStream(uri, "bytes-" + uri)
            (library.import(Uri.parse(uri)) as MusicLibrary.ImportResult.Accepted).entry
        }
        val shared = entries[0]
        val keep = entries[1]
        val p1 = library.createPlaylist("盘一")
        val p2 = library.createPlaylist("盘二")
        library.addMembership(shared.id, p1.id)
        library.addMembership(shared.id, p2.id)
        library.addMembership(keep.id, p1.id)
        assertEquals(2, library.entriesOf(p1.id).size)
        assertEquals(1, library.entriesOf(p2.id).size)

        assertTrue(library.deleteEntry(shared.id))

        assertFalse("文件本体应已删", File(library.pathOf(shared.id) ?: "∅").exists())
        assertNull(library.entry(shared.id))
        assertTrue("它的全部归属应被清", library.entriesOf(p1.id).map { it.id }.none { it == shared.id })
        assertTrue(library.entriesOf(p2.id).isEmpty())
        assertEquals("另一首不受牵连", listOf(keep.id), library.entriesOf(p1.id).map { it.id })
        assertEquals(listOf(keep.id), library.entries().map { it.id })
    }

    @Test
    fun `删自建盘＝只解散，文件与条目都不动`() {
        runBlocking {
            seedStream("content://music/only.mp3", "bytes")
            val entry = (library.import(Uri.parse("content://music/only.mp3"))
                as MusicLibrary.ImportResult.Accepted).entry
            val path = library.pathOf(entry.id)!!
            val playlist = library.createPlaylist("待解散")
            library.addMembership(entry.id, playlist.id)
            val other = library.createPlaylist("留下的")
            library.addMembership(entry.id, other.id)

            library.deletePlaylist(playlist.id)

            assertTrue("文件必须还在（只解散不删本体）", File(path).exists())
            assertEquals(listOf(entry.id), library.entries().map { it.id })
            assertTrue("另一张盘里的归属不受影响", library.entriesOf(other.id).size == 1)
            assertTrue(library.entriesOf(playlist.id).isEmpty())
        }
    }

    @Test
    fun `映射不碰文件系统且一首可同属多盘`() {
        runBlocking {
            seedStream("content://music/map.mp3", "bytes")
            val entry = (library.import(Uri.parse("content://music/map.mp3"))
                as MusicLibrary.ImportResult.Accepted).entry
            val before = library.directory().listFiles().orEmpty().map { it.name }.toSet()
            val a = library.createPlaylist("A")
            val b = library.createPlaylist("B")

            library.addMembership(entry.id, a.id)
            library.addMembership(entry.id, a.id) // 重复映射不产生第二条归属
            library.addMembership(entry.id, b.id)

            assertEquals("引用式：同一首同时在两张盘", 1, library.entriesOf(a.id).size)
            assertEquals(1, library.entriesOf(b.id).size)
            assertEquals("盘那一格只写映射，目录不得多出一份文件",
                before, library.directory().listFiles().orEmpty().map { it.name }.toSet())

            library.removeMembership(entry.id, a.id)
            assertTrue(library.entriesOf(a.id).isEmpty())
            assertEquals("去归属不碰文件", 1, library.entriesOf(b.id).size)
            assertTrue(File(library.pathOf(entry.id)!!).exists())
        }
    }

    @Test
    fun `盘的顺序可挪且出界与未知 id 都不动`() {
        val first = library.createPlaylist("第一")
        val second = library.createPlaylist("第二")
        val third = library.createPlaylist("第三")
        assertEquals(listOf(first.id, second.id, third.id), library.playlists().map { it.id })

        library.movePlaylist(third.id, -2)
        assertEquals(listOf(third.id, first.id, second.id), library.playlists().map { it.id })
        library.movePlaylist(third.id, -1) // 已在首位：出界不动
        assertEquals(listOf(third.id, first.id, second.id), library.playlists().map { it.id })
        library.movePlaylist("不存在", 1)
        assertEquals(listOf(third.id, first.id, second.id), library.playlists().map { it.id })

        // 顺序落盘：换个实例读仍是挪过的顺序
        val reopened = MusicLibrary(RuntimeEnvironment.getApplication())
        reopened.directory() // 元数据在同一个私有目录里
        assertEquals(listOf(third.id, first.id, second.id), reopened.playlists().map { it.id })
    }

    @Test
    fun `文件被外部删掉则条目自然消失且不留悬空归属`() {
        runBlocking {
            seedStream("content://music/ext.mp3", "bytes")
            val entry = (library.import(Uri.parse("content://music/ext.mp3"))
                as MusicLibrary.ImportResult.Accepted).entry
            val playlist = library.createPlaylist("盘")
            library.addMembership(entry.id, playlist.id)
            assertEquals(1, library.entriesOf(playlist.id).size)

            File(library.pathOf(entry.id)!!).delete()
            val reloaded = MusicLibrary(RuntimeEnvironment.getApplication())

            assertTrue("扫描不到就不算存在", reloaded.entries().isEmpty())
            assertTrue("归属随之剪掉", reloaded.entriesOf(playlist.id).isEmpty())
        }
    }

    @Test
    fun `删一张盘只解散这一张，其余盘与文件都在`() {
        val p1 = library.createPlaylist("盘一")
        val p2 = library.createPlaylist("盘二")
        val p3 = library.createPlaylist("盘三")
        assertEquals(listOf(p1.id, p2.id, p3.id), library.playlists().map { it.id })

        library.deletePlaylist(p2.id)

        assertEquals("只少 p2，p1 与 p3 都该在", listOf(p1.id, p3.id), library.playlists().map { it.id })
        assertEquals(listOf(p1.id, p3.id),
            MusicLibrary(RuntimeEnvironment.getApplication()).playlists().map { it.id })
    }

    /** 反证表「两份同名不互相覆盖、不需要内容哈希去重」那行的 JVM 半边：真机半边（外部原文件删掉后条目不受影响）另测。 */
    @Test
    fun `两份同名不同内容的源各自成条，展示名相同也不覆盖`() = runBlocking {
        seedStream("content://music/a/test.mp3", "第一份内容")
        seedStream("content://music/b/test.mp3", "第二份内容完全不同的文件")
        val one = (library.import(Uri.parse("content://music/a/test.mp3"))
            as MusicLibrary.ImportResult.Accepted).entry
        val two = (library.import(Uri.parse("content://music/b/test.mp3"))
            as MusicLibrary.ImportResult.Accepted).entry

        assertTrue("两条独立条目", one.id != two.id)
        assertEquals("展示名都叫 test.mp3", "test.mp3", one.name)
        assertEquals("test.mp3", two.name)
        assertEquals(2, library.entries().size)
        // 落盘文件名带各自的 uuid 段 ⇒ 后导入的覆盖不了前一份
        val files = library.directory().listFiles().orEmpty().filter { it.extension == "mp3" }
        assertEquals(2, files.size)
        assertArrayEquals(
            "两份字节都在盘上、内容不同",
            arrayOf("第一份内容", "第二份内容完全不同的文件"),
            arrayOf(
                File(library.pathOf(one.id)!!).readText(),
                File(library.pathOf(two.id)!!).readText(),
            ),
        )
        // 搜索按展示名命中两条（不是只剩一条）
        assertEquals(setOf(one.id, two.id), library.search("test").map { it.id }.toSet())
    }

    /**
     * 长按排序的存储语义（人裁 2026-12-24T04:03:18 ③ ＋ 归属裁乙档：每盘各一份序）。
     * 钉四件事：默认序仍是「最新在前」；曲库档那一份序；每盘各一份、互不影响；顺序落盘。
     */
    @Test
    fun `未排过序时默认序是最新在前`() = runBlocking {
        val older = importOne("older.mp3")
        Thread.sleep(2)
        val newer = importOne("newer.mp3")
        assertEquals("导入时刻决定默认序，新格在前", listOf(newer.id, older.id), library.entries().map { it.id })
        val p = library.createPlaylist("盘")
        library.addMembership(older.id, p.id)
        library.addMembership(newer.id, p.id)
        assertEquals("未排过序的盘同样最新在前", listOf(newer.id, older.id), library.entriesOf(p.id).map { it.id })
    }

    @Test
    fun `曲库档挪一格并落盘：换个实例读仍是挪过的顺序`() = runBlocking {
        val a = importOne("a.mp3")
        Thread.sleep(2)
        val b = importOne("b.mp3")
        Thread.sleep(2)
        val c = importOne("c.mp3")
        // 默认序：c b a
        library.moveLibraryEntry(a.id, -1)
        assertEquals(listOf(c.id, a.id, b.id), library.entries().map { it.id })
        library.moveLibraryEntry(c.id, -1) // 已在首位：出界不动
        assertEquals(listOf(c.id, a.id, b.id), library.entries().map { it.id })
        library.moveLibraryEntry("不存在", 1)
        assertEquals(listOf(c.id, a.id, b.id), library.entries().map { it.id })

        val reopened = MusicLibrary(RuntimeEnvironment.getApplication())
        assertEquals(listOf(c.id, a.id, b.id), reopened.entries().map { it.id })

        // 排过序之后新导入的条目落在最前，默认口径不断档（落盘后换个实例读也一样）
        val d = importOne("d.mp3")
        assertEquals(listOf(d.id, c.id, a.id, b.id), library.entries().map { it.id })
        assertEquals(listOf(d.id, c.id, a.id, b.id),
            MusicLibrary(RuntimeEnvironment.getApplication()).entries().map { it.id })
    }

    @Test
    fun `每盘各一份序：A 盘挪曲不影响 B 盘与曲库`() = runBlocking {
        val x = importOne("x.mp3")
        Thread.sleep(2)
        val y = importOne("y.mp3")
        val pa = library.createPlaylist("A")
        val pb = library.createPlaylist("B")
        for (e in listOf(x, y)) {
            library.addMembership(e.id, pa.id)
            library.addMembership(e.id, pb.id)
        }
        // 两盘初始都是默认序：y x
        library.movePlaylistEntry(pa.id, x.id, -1)
        assertEquals("A 盘换成自己的那份序", listOf(x.id, y.id), library.entriesOf(pa.id).map { it.id })
        assertEquals("B 盘不受牵连", listOf(y.id, x.id), library.entriesOf(pb.id).map { it.id })
        assertEquals("曲库档不受牵连", listOf(y.id, x.id), library.entries().map { it.id })

        val reopened = MusicLibrary(RuntimeEnvironment.getApplication())
        assertEquals(listOf(x.id, y.id), reopened.entriesOf(pa.id).map { it.id })
        assertEquals(listOf(y.id, x.id), reopened.entriesOf(pb.id).map { it.id })
    }

    @Test
    fun `盘排过序后新映射进来的条目追加在末尾`() = runBlocking {
        val x = importOne("x.mp3")
        Thread.sleep(2)
        val y = importOne("y.mp3")
        val p = library.createPlaylist("盘")
        library.addMembership(x.id, p.id)
        library.addMembership(y.id, p.id)
        library.movePlaylistEntry(p.id, x.id, -1) // 这份序 = x y
        Thread.sleep(2)
        val z = importOne("z.mp3")
        library.addMembership(z.id, p.id)
        assertEquals("后映射的不在那份序里：按默认序追加，不凭空插中间",
            listOf(x.id, y.id, z.id), library.entriesOf(p.id).map { it.id })
    }

    @Test
    fun `跨盘搜索按展示名不按文件名`() {
        runBlocking {
            // 注册与导入必须用同一个 Uri 字符串（否则 openInputStream 拿不到流 → 判失败）
            val uri = "content://music/春天的歌.mp3"
            seedStream(uri, "bytes")
            val entry = (library.import(Uri.parse(uri))
                as MusicLibrary.ImportResult.Accepted).entry
            assertEquals("春天的歌.mp3", entry.name)
            assertEquals("春天的歌", entry.title)
            // 落盘文件名带 uuid 段，与展示名无关：搜索命中的是展示名
            assertTrue(File(library.pathOf(entry.id)!!).name != entry.name)
            assertEquals(listOf(entry.id), library.search("春天").map { it.id })
            assertTrue(library.search("  ").isEmpty())
            assertTrue(library.search("没有的歌").isEmpty())
        }
    }
}
