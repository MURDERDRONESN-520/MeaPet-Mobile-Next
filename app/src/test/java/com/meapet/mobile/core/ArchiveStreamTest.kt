/*
 * Copyright (c) 2026 FlexiAtom
 *
 * SPDX-License-Identifier: MIT
 *
 * Permission is hereby granted, free of charge, to any person obtaining a copy
 * of this software and associated documentation files (the "Software"), to deal
 * in the Software without restriction, including without limitation the rights
 * to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
 * copies of the Software, and to permit persons to whom the Software is
 * furnished to do so, subject to the following conditions:
 *
 * The above copyright notice and this permission notice shall be included in all
 * copies or substantial portions of the Software.
 *
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
 * IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
 * FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
 * AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
 * LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
 * OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
 * SOFTWARE.
*/

package com.meapet.mobile.core

import org.apache.commons.compress.archivers.sevenz.SevenZArchiveEntry
import org.apache.commons.compress.archivers.sevenz.SevenZOutputFile
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.zip.GZIPOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * [ArchiveStream] 的格式往返测试：每种格式现场构建真实归档，再用统一读口解回来，
 * 条目名与内容逐一对账。这是「多格式导入」在 CI 上的反证——真机出问题（识别/解压失败）
 * 时先看这里挂没挂：挂了就是读口逻辑/库用法错，没挂就往设备侧（文件来源、junrar 对具体
 * rar 变体的兼容性）找。
 *
 * rar 不在测试范围：junrar 只读不写，JVM 侧造不出 .rar。
 *
 * 所有用例都包在 [diag] 里：失败时把完整 cause 链、栈顶、commons-io/lang3 的类路径位置
 * 与关键新类（FileTimes/ArrayFill）在不在，全部塞进一行 AssertionError 消息——
 * commons-compress 1.28 强依赖 commons-io/lang3 的新类，CI 控制台只打异常首行，
 * 不带诊断就只能猜（2026-12-26 真机+CI 双端排查的教训）。
 */
class ArchiveStreamTest {

    @get:Rule
    val tmp = TemporaryFolder()

    @Before
    fun setUp() {
        // 物化目录指到测试临时目录：7z 测试顺带能验证 close 后临时文件被清掉
        ArchiveStream.tempDir = tmp.root
    }

    /** 统一读口走一遍：返回 条目名 -> 内容（目录跳过）。finally 关流——7z/rar 物化的
     *  临时文件靠 close 删（生产侧调用方也一律 .use，口径一致）。 */
    private fun roundTrip(arch: ArchiveStream): Map<String, String> {
        val map = LinkedHashMap<String, String>()
        try {
            while (true) {
                val e = arch.nextEntry() ?: break
                if (e.isDirectory) {
                    arch.closeEntry()
                    continue
                }
                val sb = StringBuilder()
                val buf = ByteArray(4096)
                while (true) {
                    val n = arch.read(buf)
                    if (n < 0) break
                    sb.append(String(buf, 0, n, Charsets.UTF_8))
                }
                arch.closeEntry()
                map[e.name] = sb.toString()
            }
        } finally {
            arch.close()
        }
        return map
    }

    private fun openBytes(bytes: ByteArray, fileName: String?): ArchiveStream =
        ArchiveStream.open(bytes.inputStream(), fileName)

    /** 诊断包装：失败时把 cause 链 + 栈顶 + commons-io/lang3 位置塞进一行消息抛出。 */
    private fun diag(name: String, block: () -> Unit) {
        try {
            block()
        } catch (t: Throwable) {
            val chain = generateSequence<Throwable>(t) { it.cause }
                .distinctBy { it.javaClass.name to it.message }
                .joinToString(" <- ") { it.javaClass.name + ":" + it.message }
            val stack = t.stackTrace.take(8).joinToString(" | ") { "${it.className}:${it.lineNumber}" }
            fun loc(fqcn: String): String = runCatching {
                val c = Class.forName(fqcn)
                fqcn.substringAfterLast('.') + "@" + (c.protectionDomain?.codeSource?.location ?: "?")
            }.getOrDefault(fqcn.substringAfterLast('.') + "=MISSING")
            throw AssertionError(
                "DIAG[$name] $chain | $stack | " +
                    loc("org.apache.commons.io.IOUtils") + " | " +
                    loc("org.apache.commons.lang3.StringUtils") + " | " +
                    loc("org.apache.commons.io.file.attribute.FileTimes") + " | " +
                    loc("org.apache.commons.lang3.ArrayFill"),
                t
            )
        }
    }

    @Test
    fun zip_roundTrip() = diag("zip") {
        val f = File(tmp.root, "t.zip")
        ZipOutputStream(f.outputStream()).use { z ->
            z.putNextEntry(ZipEntry("a.txt")); z.write("hello".toByteArray()); z.closeEntry()
            z.putNextEntry(ZipEntry("dir/b.txt")); z.write("world".toByteArray()); z.closeEntry()
        }
        // 扩展名给足
        f.inputStream().use { input ->
            val m = roundTrip(ArchiveStream.open(input, "t.zip"))
            assertEquals(mapOf("a.txt" to "hello", "dir/b.txt" to "world"), m)
        }
        // 没扩展名：魔数也要认得（微信存成 .bin 的场景）
        val m2 = openBytes(f.readBytes(), null)
        roundTrip(m2).let { assertEquals(mapOf("a.txt" to "hello", "dir/b.txt" to "world"), it) }
    }

    @Test
    fun tar_roundTrip() = diag("tar") {
        val f = File(tmp.root, "t.tar")
        TarArchiveOutputStream(f.outputStream()).use { t ->
            // tar 头里必须带条目大小（默认 -1，write 会判「超出头里声明的大小」抛
            // ArchiveException）——标准用法就是先 setSize 再 putArchiveEntry。
            val data = "hello-tar".toByteArray()
            val e = TarArchiveEntry("a.txt")
            e.setSize(data.size.toLong())
            t.putArchiveEntry(e)
            t.write(data)
            t.closeArchiveEntry()
        }
        f.inputStream().use { input ->
            val m = roundTrip(ArchiveStream.open(input, "t.tar"))
            assertEquals(mapOf("a.txt" to "hello-tar"), m)
        }
    }

    @Test
    fun tarGz_roundTrip() = diag("tar.gz") {
        val f = File(tmp.root, "t.tar.gz")
        GZIPOutputStream(f.outputStream()).use { g ->
            TarArchiveOutputStream(g).use { t ->
                val data = "hello-targz".toByteArray()
                val e = TarArchiveEntry("model/a.txt")
                e.setSize(data.size.toLong())
                t.putArchiveEntry(e)
                t.write(data)
                t.closeArchiveEntry()
            }
        }
        f.inputStream().use { input ->
            val m = roundTrip(ArchiveStream.open(input, "t.tar.gz"))
            assertEquals(mapOf("model/a.txt" to "hello-targz"), m)
        }
    }

    @Test
    fun gzSingle_roundTrip() = diag("gz") {
        val f = File(tmp.root, "model.onnx.gz")
        GZIPOutputStream(f.outputStream()).use { it.write("weights-bytes".toByteArray()) }
        f.inputStream().use { input ->
            // 单文件 gz：条目名 = 去 .gz 的原名
            val m = roundTrip(ArchiveStream.open(input, "model.onnx.gz"))
            assertEquals(mapOf("model.onnx" to "weights-bytes"), m)
        }
    }

    @Test
    fun sevenZ_roundTrip() = diag("7z") {
        // 1.28 的 7z 写类只有 File / SeekableByteChannel 两种构造（没有 OutputStream 口）
        SevenZOutputFile(File(tmp.root, "t.7z")).use { z ->
            val e = SevenZArchiveEntry()
            e.name = "a.txt"
            z.putArchiveEntry(e)
            z.write("hello-7z".toByteArray())
            z.closeArchiveEntry()
        }
        val tempBefore = tmp.root.listFiles { x -> x.name.startsWith("meapet-archive-") }?.size ?: 0
        File(tmp.root, "t.7z").inputStream().use { input ->
            val m = roundTrip(ArchiveStream.open(input, "t.7z"))
            assertEquals(mapOf("a.txt" to "hello-7z"), m)
        }
        // close 后物化的临时文件必须被清掉（不堆 cache）
        val tempAfter = tmp.root.listFiles { x -> x.name.startsWith("meapet-archive-") }?.size ?: 0
        assertEquals("7z 的临时文件没清干净", tempBefore, tempAfter)
    }

    @Test
    fun unsupportedExtension_throws() = diag("unsupported") {
        val bytes = "not an archive at all".toByteArray()
        try {
            openBytes(bytes, "t.mp3")
            assertTrue("非归档文件应当抛错", false)
        } catch (_: java.io.IOException) {
            // 预期：不支持的压缩格式
        }
    }
}