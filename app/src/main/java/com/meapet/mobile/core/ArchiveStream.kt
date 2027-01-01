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

import android.content.ContentResolver
import android.net.Uri
import android.provider.OpenableColumns
import com.github.junrar.Archive as JunrarArchive
import com.github.junrar.rarfile.FileHeader as JunrarFileHeader
import org.apache.commons.compress.archivers.sevenz.SevenZArchiveEntry
import org.apache.commons.compress.archivers.sevenz.SevenZFile
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import java.io.BufferedInputStream
import java.io.ByteArrayInputStream
import java.io.Closeable
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.io.InputStream
import java.io.SequenceInputStream
import java.nio.charset.Charset
import java.util.zip.GZIPInputStream
import java.util.zip.ZipInputStream

/** 归档里一个条目的元信息（名字/是否目录/解压后大小，大小未知给 -1）。 */
data class ArchiveEntry(val name: String, val isDirectory: Boolean, val size: Long = -1L)

/**
 * 统一压缩包流读取器：**zip / tar / tar.gz(tgz) / gz / 7z / rar 一个顺序读接口**。
 *
 * API 刻意模仿 [ZipInputStream]（`nextEntry()` → 读当前条目 → `closeEntry()`），
 * 各导入点（形象包 / 各模型 DLC）原来只认 zip，换成本类后同一套循环代码通吃六种格式。
 *
 * ## 格式判定
 * 以魔数为准（zip `PK`、rar `Rar!`、7z `7z¼¯'\x1C`、gzip `\x1F\x8B`、tar 偏移 257 的 `ustar`），
 * 魔数不认识再按扩展名兜底。gzip 里再嗅一层：解压后前 512 字节偏移 257 是 `ustar` ⇒ tar.gz，
 * 否则当单文件 gz（条目名 = 去 `.gz` 的原名）。
 *
 * ## 实现分两路
 * - **顺序路**（zip/tar/tar.gz/gz）：直接在调用方给的流上解，不落临时文件；
 * - **索引路**（7z/rar）：这两种格式的目录索引不在头部顺序可达处（7z 索引在尾、rar5 头部分块），
 *   先把输入整体物化成临时文件再建索引；`close()` 时删临时文件。
 *
 * ## zip 条目名解码（GBK 兜底，唯一真值载体）
 * [ZipInputStream] 的规则：条目 general-purpose bit 11（EFS）置位时一律按 UTF-8 解，
 * 未置位时用构造给的字符集。中文打包的模型 zip 常常是 **GBK 名 + EFS 未置位**
 * （实测狐坂那个包：`flag=0x0000`，raw 名字节只有 GBK 能解成「新版若藻模型」）。
 * 按默认 UTF-8 解会得到一串替换字符 ⇒ 磁盘文件名乱码，而 model3.json 内部的
 * `"Moc": "若藻.moc3"` 是真 UTF-8 文本，两边对不上，症状是「缺少 moc3：若藻.moc3」。
 * 所以这里的字符集是 **GBK**（取不到时兜底 UTF-8）。条目名解码规则只允许这一处定义。
 */
class ArchiveStream private constructor(
    /** 顺序路的底层流（close 时一并关闭）；索引路为 null。 */
    private val input: InputStream?,
    private val zip: ZipInputStream?,
    private val tar: TarArchiveInputStream?,
    /** 单文件 gz：唯一那个条目的内容流。 */
    private val gzSingle: GzSingle?,
    /** 7z / rar 的索引路。 */
    private val indexed: IndexedSource?,
) : Closeable {

    /** 单文件 gz 的一次性条目状态。 */
    private class GzSingle(val stream: InputStream, val entryName: String) {
        var emitted = false
    }

    /** 索引路（7z/rar）的统一接口：顺序吐条目，read 前懒开当前条目流。 */
    private interface IndexedSource {
        fun next(): ArchiveEntry?
        fun read(b: ByteArray, offset: Int, byteCount: Int): Int
        fun closeCurrent()
        fun close()
    }

    /** 7z：commons-compress SevenZFile，索引全量在构造时拿到。 */
    private class SevenZIndexed(private val file: File, private val zf: SevenZFile) : IndexedSource {
        // getEntries() 给的是 Iterable（commons-compress 1.28），转 List 好按位取
        private val list = zf.entries.toList()
        private var pos = 0
        private var current: SevenZArchiveEntry? = null
        private var currentStream: InputStream? = null

        override fun next(): ArchiveEntry? {
            if (pos >= list.size) return null
            val e = list[pos++]
            current = e
            return ArchiveEntry(e.name, e.isDirectory, e.size)
        }

        override fun read(b: ByteArray, offset: Int, byteCount: Int): Int {
            val e = current ?: throw IOException("尚未定位条目")
            val s = currentStream ?: zf.getInputStream(e).also { currentStream = it }
            return s.read(b, offset, byteCount)
        }

        override fun closeCurrent() {
            runCatching { currentStream?.close() }
            currentStream = null
        }

        override fun close() {
            closeCurrent()
            runCatching { zf.close() }
            runCatching { file.delete() }
        }
    }

    /** rar：junrar Archive（RAR ≤ v7；分卷/加密包不在支持范围，抛错由调用方报给用户）。 */
    private class RarIndexed(private val file: File, private val archive: JunrarArchive) : IndexedSource {
        private var current: JunrarFileHeader? = null
        private var currentStream: InputStream? = null

        override fun next(): ArchiveEntry? {
            val h = archive.nextFileHeader() ?: return null
            current = h
            return ArchiveEntry(h.fileName.orEmpty(), h.isDirectory)
        }

        override fun read(b: ByteArray, offset: Int, byteCount: Int): Int {
            val h = current ?: throw IOException("尚未定位条目")
            val s = currentStream ?: archive.getInputStream(h).also { currentStream = it }
            return s.read(b, offset, byteCount)
        }

        override fun closeCurrent() {
            runCatching { currentStream?.close() }
            currentStream = null
        }

        override fun close() {
            closeCurrent()
            runCatching { archive.close() }
            runCatching { file.delete() }
        }
    }

    fun nextEntry(): ArchiveEntry? = when {
        zip != null -> {
            val e = zip.nextEntry ?: return null
            ArchiveEntry(e.name, e.isDirectory, e.size)
        }
        tar != null -> {
            val e = tar.nextEntry ?: return null
            ArchiveEntry(e.name, e.isDirectory, e.size)
        }
        gzSingle != null -> {
            val g = gzSingle
            if (g.emitted) null else { g.emitted = true; ArchiveEntry(g.entryName, false) }
        }
        indexed != null -> indexed.next()
        else -> null
    }

    /** 读当前条目内容；语义同 [ZipInputStream.read]（-1 = 当前条目读完）。 */
    fun read(b: ByteArray): Int = read(b, 0, b.size)

    fun read(b: ByteArray, offset: Int, byteCount: Int): Int = when {
        zip != null -> zip.read(b, offset, byteCount)
        tar != null -> tar.read(b, offset, byteCount)
        gzSingle != null -> gzSingle.stream.read(b, offset, byteCount)
        indexed != null -> indexed.read(b, offset, byteCount)
        else -> throw IOException("当前没有可读取的归档流")
    }

    /** 关闭当前条目（跳过未读完的条目时必须调，语义同 [ZipInputStream.closeEntry]）。 */
    fun closeEntry() {
        zip?.closeEntry()
        // tar 无 closeEntry：TarArchiveInputStream.getNextEntry 自己会跳过当前条目剩余字节
        indexed?.closeCurrent()
        // gzSingle 只有一个条目，无需按条目关闭
    }

    override fun close() {
        runCatching { indexed?.close() }
        runCatching { gzSingle?.stream?.close() }
        runCatching { zip?.close() }
        runCatching { tar?.close() }
        runCatching { input?.close() }
    }

    companion object {

        /** zip 条目名解码字符集：**GBK**（原因见类注释；取不到时兜底 UTF-8）。 */
        val ENTRY_NAME_CHARSET: Charset =
            runCatching { Charset.forName("GBK") }.getOrDefault(Charsets.UTF_8)

        /** 打开一个 zip 流（GBK 条目名）。唯一 zip 打开口，[open] 与旧调用点都走这里。 */
        fun openZip(input: InputStream): ZipInputStream = ZipInputStream(input, ENTRY_NAME_CHARSET)

        /** 从 content Uri 取显示名（带扩展名的全名，供格式判定用）；拿不到给 null。 */
        fun displayName(resolver: ContentResolver, uri: Uri): String? =
            runCatching {
                resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                    ?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
            }.getOrNull()

        /** 便捷口：自己解析显示名再开流。各导入点的两趟循环都用它。 */
        fun openFor(resolver: ContentResolver, uri: Uri, input: InputStream?): ArchiveStream =
            open(input, displayName(resolver, uri))

        /**
         * 打开任意受支持格式的归档流。魔数优先、扩展名兜底；都不认识抛 [IOException]。
         * 返回的流由本类负责关闭（顺序路会顺带关掉传入的 [input]）。
         * [input] 可空：`ContentResolver.openInputStream` 带 @Nullable，三个模型管理器的
         * 第二趟循环直接 `.use { }` 进来的就是可空引用——空流在这里拒掉。
         */
        fun open(input: InputStream?, fileName: String?): ArchiveStream {
            if (input == null) throw IOException("无法读取所选文件")
            val buffered = if (input is BufferedInputStream) input else BufferedInputStream(input, 16 * 1024)
            buffered.mark(300)
            // 读 263 字节够看到 tar 的 ustar 魔数（偏移 257）；zip/rar/7z/gz 只看前几字节
            val head = readHead(buffered, 263)
            buffered.reset()

            // zip：PK\x03\x04 / 空归档 PK\x05\x06 / 分卷首段 PK\x07\x08
            if (head.size >= 4 && head[0] == 0x50.toByte() && head[1] == 0x4B.toByte() &&
                ((head[2] == 0x03.toByte() && head[3] == 0x04.toByte()) ||
                    (head[2] == 0x05.toByte() && head[3] == 0x06.toByte()) ||
                    (head[2] == 0x07.toByte() && head[3] == 0x08.toByte()))
            ) {
                return ArchiveStream(buffered, openZip(buffered), null, null, null)
            }

            // rar：Rar!\x1A\x07（\x00=RAR4，\x01\x00=RAR5+）
            if (head.size >= 6 && head[0] == 0x52.toByte() && head[1] == 0x61.toByte() &&
                head[2] == 0x72.toByte() && head[3] == 0x21.toByte() && head[4] == 0x1A.toByte() &&
                head[5] == 0x07.toByte()
            ) {
                val tmp = materialize(buffered)
                return ArchiveStream(null, null, null, null,
                    RarIndexed(tmp, JunrarArchive(BufferedInputStream(FileInputStream(tmp), 64 * 1024))))
            }

            // 7z：37 7A BC AF 27 1C
            if (head.size >= 6 && head[0] == 0x37.toByte() && head[1] == 0x7A.toByte() &&
                head[2] == 0xBC.toByte() && head[3] == 0xAF.toByte() &&
                head[4] == 0x27.toByte() && head[5] == 0x1C.toByte()
            ) {
                val tmp = materialize(buffered)
                return ArchiveStream(null, null, null, null, SevenZIndexed(tmp, SevenZFile.builder().setFile(tmp).get()))
            }

            // gzip：解压后再嗅一层是 tar.gz 还是单文件
            if (head.size >= 2 && head[0] == 0x1F.toByte() && head[1] == 0x8B.toByte()) {
                val gz = GZIPInputStream(buffered)
                val peek = readHead(gz, 512)
                val combined: InputStream = SequenceInputStream(ByteArrayInputStream(peek), gz)
                if (isTarMagicAt257(peek)) {
                    return ArchiveStream(buffered, null, TarArchiveInputStream(combined), null, null)
                }
                val entryName = fileName?.removeSuffix(".gz")?.takeIf { it.isNotBlank() } ?: "content"
                return ArchiveStream(buffered, null, null, GzSingle(combined, entryName), null)
            }

            // 平铺 tar：偏移 257 的 "ustar"
            if (isTarMagicAt257(head)) {
                return ArchiveStream(buffered, null, TarArchiveInputStream(buffered), null, null)
            }

            // 魔数不认识：扩展名兜底（个别提供方给的文件魔数残缺但名字可信）
            when (fileName?.substringAfterLast('.', "")?.lowercase()) {
                "zip" -> return ArchiveStream(buffered, openZip(buffered), null, null, null)
                "tar" -> return ArchiveStream(buffered, null, TarArchiveInputStream(buffered), null, null)
                "gz" -> {
                    val gz = GZIPInputStream(buffered)
                    val entryName = fileName?.removeSuffix(".gz")?.takeIf { it.isNotBlank() } ?: "content"
                    return ArchiveStream(buffered, null, null, GzSingle(gz, entryName), null)
                }
            }

            throw IOException("不支持的压缩格式：${fileName ?: "未知文件名"}（支持 zip/tar/tar.gz/gz/7z/rar）")
        }

        /** tar 条目标志：偏移 257..262 的 "ustar"。 */
        private fun isTarMagicAt257(b: ByteArray): Boolean =
            b.size >= 263 && b[257] == 'u'.code.toByte() && b[258] == 's'.code.toByte() &&
                b[259] == 't'.code.toByte() && b[260] == 'a'.code.toByte() && b[261] == 'r'.code.toByte()

        /** 读至多 n 字节并 reset（调用方须先 mark）；文件不足 n 字节时返回实际读到的。 */
        private fun readHead(stream: InputStream, n: Int): ByteArray {
            val buf = ByteArray(n)
            var filled = 0
            while (filled < n) {
                val r = stream.read(buf, filled, n - filled)
                if (r <= 0) break
                filled += r
            }
            return if (filled == n) buf else buf.copyOf(filled)
        }

        /** 7z/rar 物化用的临时目录；应用启动时注入（cacheDir——本仓临时文件一律放 cacheDir 的惯例）。
         *  null 时退回系统默认（java.io.tmpdir，Android 上不可靠：可能指向不可写位置）。 */
        @Volatile
        var tempDir: File? = null

        /** 7z/rar 需要可随机访问：把输入整体物化成临时文件。目录用 [tempDir]（应用注入 cacheDir），
         *  没注入才退回 java.io.tmpdir。 */
        private fun materialize(input: InputStream): File {
            val dir = tempDir
            val tmp = if (dir != null) {
                File.createTempFile("meapet-archive-", ".tmp", dir)
            } else {
                File.createTempFile("meapet-archive-", ".tmp")
            }
            try {
                tmp.outputStream().use { out -> input.copyTo(out) }
            } catch (t: Throwable) {
                runCatching { tmp.delete() }
                throw t
            }
            return tmp
        }
    }
}