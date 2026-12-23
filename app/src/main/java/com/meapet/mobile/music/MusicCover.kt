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

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.io.RandomAccessFile
import kotlin.math.min

/**
 * 曲目封面字节读取（music-player 提案「正方形封面的来源与回落」）。
 *
 * 提案写的是「从音频 ID3 标签读（Media3 `MetadataRetriever`，MP3 的 APIC 帧 / FLAC 的 PICTURE 块）」。
 * **实测更正落点**（media3 1.11.2，对本地 aar 逐个 `unzip -l`/`javap`：common / container /
 * extractor / exoplayer / ui-compose / ui-compose-material3）：
 * - 提案点名的 `DefaultMetadataExtractor` 在 androidx.media3 里**不存在**（六包零命中）；
 * - extractor 包里有帧模型（`metadata/id3/ApicFrame`、`metadata/flac/PictureFrame`），
 *   但没有可直接调用的「对一份文件跑一遍拿封面」的公开入口（`DefaultExtractorsFactory` 造的是
 *   需要完整 Sample 管道的轨道 Extractor）；`MiniController` 那个封面槽要 `BitmapLoader`，
 *   media3 侧也没有现成实现接普通文件。
 * ⇒ 本案按提案本来的对象自己读：**手解 ID3v2 的 APIC 帧、FLAC METADATA_BLOCK_PICTURE、
 *   MP4 的 `moov/udta/meta/ilst/covr/data`、Ogg 的 Vorbis comment `METADATA_BLOCK_PICTURE`
 *   与 WAV 的 `id3 ` chunk**，只做封面这一件事、不建解析框架。
 *   m4a/ogg/opus/wav 四项都是人 2026-12-24 验收轮加裁接入的；缺封面仍回落
 *   「名称首字 + 主题色底」，不塌成圆形或无图（提案字面）。
 *
 * 安全与成本：帧/盒数据带长度字段，按字段夹读（上限 [MAX_EMBEDDED_BYTES]），不信文件里的怪值；
 * 只读文件头部（ID3 在头、FLAC 从 STREAMINFO 往后数元数据块、MP4 按 box 头跳转），不解码音频。
 * Compose 侧的解码/降采样缓存在 [MusicCoverThumbnails]。
 */
object MusicCover {

    /** 内嵌封面封顶（AI 补：异常大的 APIC 块不该把整份读进内存；48dp/64dp 展示用不到这么大）。 */
    const val MAX_EMBEDDED_BYTES = 2 * 1024 * 1024

    /** @return 封面原始字节；没有封面 / 格式没接 / 解析失败都回 null（调用方走占位回落）。 */
    fun read(file: File): ByteArray? = runCatching {
        when (file.extension.lowercase()) {
            "mp3" -> id3Artwork(file)
            "flac" -> flacPicture(file)
            "m4a" -> m4aArtwork(file)
            "ogg", "opus" -> oggArtwork(file)
            "wav" -> wavArtwork(file)
            else -> null
        }
    }.getOrNull()

    // ── ID3v2（mp3）──

    /**
     * 头部形状：`ID3` + 版本 2B + 标志 1B + 大小 4B（synchsafe：每字节只低 7 位）。
     * 帧头：帧名 4B + 大小 4B（v2.3/v2.4 都是 32 位；v2.2 是 3 字节、帧名 3 字节——本案只认 v2.3/v2.4，
     * v2.2 太罕见，解析它不值得，回 null 走占位）。
     */
    private fun id3Artwork(file: File): ByteArray? = file.inputStream().use { id3ArtworkFrom(it) }

    /** 同一份 ID3v2 解析：mp3 从文件头读，wav 从 `id3 ` chunk 的字节读。 */
    private fun id3ArtworkFrom(input: InputStream): ByteArray? {
        val header = readN(input, 10) ?: return null
            if (header[0] != 'I'.code.toByte() || header[1] != 'D'.code.toByte() || header[2] != '3'.code.toByte()) return null
            val major = header[3].toInt()
            if (major < 3 || major > 4) return null
            val flags = header[5].toInt()
            val tagSize = synchsafe(header, 6)
            if (tagSize <= 0 || tagSize > MAX_EMBEDDED_BYTES) return null
            // 两版的 tag 大小都是「10 字节头之后」的字节数（含扩展头与填充），帧循环按它走不越界。
            var remaining = tagSize
            if (flags and 0x40 != 0) { // extended header（v2.3：4 字节计数含自身 / v2.4：含自身）
                val ext = readN(input, 4) ?: return null
                val extSize = if (major == 4) synchsafe(ext, 0) else beInt(ext, 0) + 4
                if (extSize < 4) return null
                skipN(input, extSize - 4)
                remaining -= extSize
            } else if (major == 3) {
                remaining -= 10
            }
            while (remaining >= 10) {
                val frameHeader = readN(input, 10) ?: return null
                val id = String(frameHeader, 0, 4, Charsets.ISO_8859_1)
                val frameSize = if (major == 4) synchsafe(frameHeader, 4) else beInt(frameHeader, 4)
                if (frameSize < 0 || frameSize > remaining) return null
                if (id == "APIC") {
                    val data = readN(input, frameSize) ?: return null
                    return apicPictureBytes(data)
                }
                if (id[0] == 0.toChar()) return null // 填充区
                skipN(input, frameSize)
                remaining -= 10 + frameSize
            }
        return null
    }

    /**
     * APIC 帧内容：编码 1B（0=ISO-8859-1，1=UTF-16，2=UTF-16BE，3=UTF-8）+ MIME（NUL 终止）
     * + 图片类型 1B + 描述（NUL 终止）+ 图片数据（到帧尾）。类型优先取 0x06（封面）。
     */
    private fun apicPictureBytes(data: ByteArray): ByteArray? {
        if (data.size < 5) return null
        var i = 1 // 跳过文本编码字节
        val mimeEnd = nulIndex(data, i) ?: return null
        i = mimeEnd + 1
        if (i >= data.size) return null
        val pictureType = data[i].toInt() and 0xFF
        i += 1
        i = nulIndex(data, i) ?: return null // 描述（可能紧跟图片数据，NUL 在 i 处）
        i += 1
        if (i >= data.size) return null
        // pictureType 不筛：本案只取文件里的第一个 APIC 帧（多帧文件罕见，遍历多帧不值这点成本），
        // 0x06（封面）在绝大多数文件里就是它。
        return data.copyOfRange(i, data.size)
    }

    // ── FLAC ──

    /**
     * fLaC 魔数 + STREAMINFO（块类型 0）后依次数元数据块，找 LAST flag=0 的 type=6（PICTURE）。
     * 块体：type(7b)|last(1b) + 长度 3B(大端) + 体。Picture 体：类型 4B + MIME 长 4B + MIME
     * + 描述长 4B + 描述 + 宽 4 + 高 4 + 色深 4 + 索引数 4 + 数据长 4 + 数据。
     */
    private fun flacPicture(file: File): ByteArray? {
        file.inputStream().use { input ->
            val magic = readN(input, 4) ?: return null
            if (String(magic, 0, 4, Charsets.ISO_8859_1) != "fLaC") return null
            while (true) {
                val blockHeader = readN(input, 4) ?: return null
                val type = blockHeader[0].toInt() and 0x7F
                val last = blockHeader[0].toInt() and 0x80 != 0
                // 每个位移项都加括号：Kotlin 的 shl 与 or 同为同级中缀函数、左结合，
                // 裸写 `a shl 16 or b shl 8 or c` 会算成 `(((a shl 16) or b) shl 8) or c`（真机判红 12-24）
                val size = ((blockHeader[1].toInt() and 0xFF) shl 16) or
                    ((blockHeader[2].toInt() and 0xFF) shl 8) or
                    (blockHeader[3].toInt() and 0xFF)
                if (size > MAX_EMBEDDED_BYTES) return null
                if (type == 6) {
                    val body = readN(input, size) ?: return null
                    return flacPictureBytes(body)
                }
                if (last) return null
                skipN(input, size)
            }
        }
    }

    /**
     * 字段全按**大端**读——FLAC 所有元数据都是大端（与 ID3v2 的 Picture 块同为 32 位大端）。
     * 这条口径是真样本逼出来的：先按小端构造过一份样本，ffmpeg 读它当场报
     * `Invalid picture type: 50331648`（=0x03000000，即把大端 3 读成小端 3），
     * 据此把我方实现从 `leAt` 改成 `beInt`（取证见状态根 evidence）。
     */
    private fun flacPictureBytes(body: ByteArray): ByteArray? {
        if (body.size < 20) return null
        var i = 4 // 类型（32b）——不筛类型，PICTURE 块里的第一张就是它
        val mimeLen = beInt(body, i)
        if (mimeLen < 0 || mimeLen > body.size - i - 4) return null
        i += 4 + mimeLen
        if (i + 4 > body.size) return null
        val descLen = beInt(body, i)
        if (descLen < 0 || descLen > body.size - i - 4) return null
        i += 4 + descLen + 16 // 宽高/色深/索引数各 4B
        if (i + 4 > body.size) return null
        val dataLen = beInt(body, i)
        i += 4
        if (dataLen < 0 || dataLen > body.size - i) return null
        return body.copyOfRange(i, i + dataLen)
    }

    // ── MP4 / M4A（covr）──

    /**
     * 路径 `moov/udta/meta/ilst/covr/data`（QuickTime 风格允许 `meta` 直接在 `moov` 下）。
     * 真样本逐字节取证：covr 是普通 Box（8B 头），内含一个 `data` FullBox
     * （8B 头 + 4B version/flags + 4B locale + 图片字节），`ffd8ffe0…` 12718 B 与源 JPEG 逐字节一致。
     * 用 [RandomAccessFile] 按 box 头跳转，不把整份 m4a（可能几百 MB）读进内存。
     *
     * size==1 走 64 位 largesize；size==0 表示到父盒尾；任何越界/怪值一律回 null 走占位。
     */
    private fun m4aArtwork(file: File): ByteArray? = RandomAccessFile(file, "r").use { raf ->
        val end = raf.length()
        val moov = findBox(raf, 0L, end, "moov") ?: return@use null
        val udta = findBox(raf, moov.bodyStart, moov.end, "udta")
        val meta = findBox(
            raf,
            if (udta != null) udta.bodyStart else moov.bodyStart,
            if (udta != null) udta.end else moov.end,
            "meta",
        ) ?: return@use null
        // meta 是 FullBox：8B 头后还有 4B version/flags
        val ilst = findBox(raf, meta.bodyStart + 4, meta.end, "ilst") ?: return@use null
        val covr = findBox(raf, ilst.bodyStart, ilst.end, "covr") ?: return@use null
        val data = findBox(raf, covr.bodyStart, covr.end, "data") ?: return@use null
        // data 是 FullBox：8B 头 + 4B version/flags（低字节是类型 13=JPEG/14=PNG）+ 4B locale
        val start = data.bodyStart + 8
        val rawLength = data.end - start
        if (rawLength <= 0 || rawLength > MAX_EMBEDDED_BYTES) return@use null
        val length = rawLength.toInt()
        raf.seek(start)
        raf.readFullyOrNull(length)
    }

    private data class Mp4Box(val bodyStart: Long, val end: Long)

    /** 从 [from] 到 [to] 顺序找名为 [name] 的直接子盒；找不到或盒长越界回 null。 */
    private fun findBox(raf: RandomAccessFile, from: Long, to: Long, name: String): Mp4Box? {
        var off = from
        while (off + 8 <= to) {
            raf.seek(off)
            val size32 = raf.readInt().toLong() and 0xFFFFFFFFL
            val type = ByteArray(4)
            if (raf.read(type) != 4) return null
            var header = 8L
            var size = size32
            if (size == 1L) {
                if (off + 16 > to) return null
                size = raf.readLong()
                header = 16L
            } else if (size == 0L) {
                size = to - off
            }
            if (size < header || off + size > to) return null
            if (String(type, Charsets.ISO_8859_1) == name) return Mp4Box(off + header, off + size)
            off += size
        }
        return null
    }

    private fun RandomAccessFile.readFullyOrNull(n: Int): ByteArray? = try {
        ByteArray(n).also { readFully(it) }
    } catch (_: Throwable) {
        null
    }

    // ── Ogg / Opus（Vorbis comment METADATA_BLOCK_PICTURE）──

    /**
     * Ogg 页头 `OggS` + 1B 类型 + 8B granule + 4B serial + 4B 序号 + 4B CRC + 1B 段数 + 段长表；
     * 连续段长 255 属于同一个逻辑包，遇到 <255 即包尾。Vorbis/Opus 的 comment header 是第 2 个包
     * （第 1 个是 identification header），形状：1B 包类型(3) + "vorbis"/"OpusTag" + vendor +
     * 4B 小端 comment 条数 + 逐条「4B 小端长度 + 文本」。
     * `METADATA_BLOCK_PICTURE=<base64>` 解出的就是 FLAC PICTURE 块体，直接复用 [flacPictureBytes]。
     * 只扫前若干页找 comment header，只读头部与图片段，不解码音频。
     */
    private fun oggArtwork(file: File): ByteArray? = RandomAccessFile(file, "r").use { raf ->
        val fileEnd = raf.length()
        var off = 0L
        var packetsSeen = 0
        var packet = ByteArrayOutputStream()
        while (off + 27 <= fileEnd && packetsSeen < 8) {
            raf.seek(off)
            val magic = ByteArray(4)
            if (raf.read(magic) != 4 || String(magic, Charsets.ISO_8859_1) != "OggS") return@use null
            raf.seek(off + 26)
            val segCount = raf.read() and 0xFF
            if (segCount == 0 || off + 27 + segCount > fileEnd) return@use null
            val seg = ByteArray(segCount)
            if (raf.read(seg) != segCount) return@use null
            var bodyLen = 0
            for (v in seg) bodyLen += v.toInt() and 0xFF
            val bodyStart = off + 27 + segCount
            if (bodyStart + bodyLen > fileEnd) return@use null
            raf.seek(bodyStart)
            val body = raf.readFullyOrNull(minOf(bodyLen, MAX_EMBEDDED_BYTES)) ?: return@use null
            var p = 0
            for (v in seg) {
                val n = v.toInt() and 0xFF
                if (p + n > body.size) return@use null
                packet.write(body, p, n)
                p += n
                if (n < 255) {
                    val found = vorbisCommentPicture(packet.toByteArray())
                    if (found != null) return@use found
                    packet = ByteArrayOutputStream()
                    packetsSeen++
                    if (packetsSeen >= 8) break
                }
            }
            off = bodyStart + bodyLen
        }
        null
    }

    private fun vorbisCommentPicture(packet: ByteArray): ByteArray? {
        // Vorbis：`0x03` + "vorbis"；Opus：直接 "OpusTags"（无包类型字节）。两者后面都是 4B 小端 vendor 长度。
        val isVorbis = packet.size >= 8 && packet[0] == 3.toByte() &&
            String(packet, 1, 6, Charsets.ISO_8859_1) == "vorbis"
        val isOpus = packet.size >= 8 && String(packet, 0, 8, Charsets.ISO_8859_1) == "OpusTags"
        if (!isVorbis && !isOpus) return null
        var i = if (isVorbis) 7 else 8
        val vendorLen = leInt(packet, i).toLong(); i += 4
        if (vendorLen < 0 || vendorLen > packet.size - i) return null
        i += vendorLen.toInt()
        val count = leInt(packet, i).toLong(); i += 4
        if (count < 0 || count > 1024) return null
        for (n in 0 until count.toInt()) {
            if (i + 4 > packet.size) return null
            val len = leInt(packet, i).toLong(); i += 4
            if (len < 0 || len > packet.size - i) return null
            val comment = String(packet, i, len.toInt(), Charsets.UTF_8)
            i += len.toInt()
            if (comment.startsWith("METADATA_BLOCK_PICTURE=")) {
                val b64 = comment.substring("METADATA_BLOCK_PICTURE=".length)
                val block = java.util.Base64.getDecoder().decode(b64)
                return flacPictureBytes(block)
            }
        }
        return null
    }

    // ── WAV（RIFF `id3 ` chunk）──

    /** RIFF 头 `RIFF` + 4B 长度 + `WAVE`，随后一串「4B id + 4B 小端长度 + 数据（奇数补 1B）」；
     *  `id3 ` chunk 里就是整份 ID3v2 tag，直接复用 [id3ArtworkFrom]。 */
    private fun wavArtwork(file: File): ByteArray? = RandomAccessFile(file, "r").use { raf ->
        val end = raf.length()
        if (end < 12) return@use null
        raf.seek(0)
        val head = ByteArray(12)
        if (raf.read(head) != 12 || String(head, 0, 4, Charsets.ISO_8859_1) != "RIFF" ||
            String(head, 8, 4, Charsets.ISO_8859_1) != "WAVE") return@use null
        var off = 12L
        while (off + 8 <= end) {
            raf.seek(off)
            val id = ByteArray(4)
            if (raf.read(id) != 4) return@use null
            // RIFF chunk 长度是小端（与 MP4 的大端相反）
            val sizeBytes = ByteArray(4)
            if (raf.read(sizeBytes) != 4) return@use null
            val size = leInt(sizeBytes, 0).toLong() and 0xFFFFFFFFL
            val dataStart = off + 8
            if (size < 0 || dataStart + size > end) return@use null
            if (String(id, Charsets.ISO_8859_1) == "id3 " && size <= MAX_EMBEDDED_BYTES) {
                raf.seek(dataStart)
                val data = raf.readFullyOrNull(size.toInt()) ?: return@use null
                return@use id3ArtworkFrom(data.inputStream())
            }
            off = dataStart + size + (size and 1L)
        }
        null
    }

    // ── 小工具 ──

    private fun readN(input: InputStream, n: Int): ByteArray? {
        if (n <= 0) return null
        val buf = ByteArray(n)
        var off = 0
        while (off < n) {
            val r = input.read(buf, off, n - off)
            if (r <= 0) return null
            off += r
        }
        return buf
    }

    private fun skipN(input: InputStream, n: Int) {
        var left = n.toLong()
        while (left > 0) {
            val s = input.skip(left)
            if (s <= 0) {
                if (input.read() < 0) return
                left -= 1
            } else left -= s
        }
    }

    private fun nulIndex(data: ByteArray, from: Int): Int? {
        var i = from
        while (i < data.size) {
            if (data[i] == 0.toByte()) return i
            i += 1
        }
        return null
    }

    /** 逐项加括号——`shl` 与 `or` 同级左结合，裸写会把高字节挪错（见 [flacPicture] 处注释）。 */
    private fun synchsafe(b: ByteArray, off: Int): Int =
        ((b[off].toInt() and 0x7F) shl 21) or
            ((b[off + 1].toInt() and 0x7F) shl 14) or
            ((b[off + 2].toInt() and 0x7F) shl 7) or
            (b[off + 3].toInt() and 0x7F)

    private fun beInt(b: ByteArray, off: Int): Int =
        ((b[off].toInt() and 0xFF) shl 24) or
            ((b[off + 1].toInt() and 0xFF) shl 16) or
            ((b[off + 2].toInt() and 0xFF) shl 8) or
            (b[off + 3].toInt() and 0xFF)

    private fun leInt(b: ByteArray, off: Int): Int =
        (b[off].toInt() and 0xFF) or
            ((b[off + 1].toInt() and 0xFF) shl 8) or
            ((b[off + 2].toInt() and 0xFF) shl 16) or
            ((b[off + 3].toInt() and 0xFF) shl 24)

    /**
     * 按目标边长降采样解码（缩略图口径：上区 64dp、列表行 48dp，采样 128px 覆盖 2x–3x 屏）。
     * 先 `inJustDecodeBounds` 算 inSampleSize 再解码，不把全图进内存（提案「避免滚动时逐帧全图解码」的一半；
     * 另一半是 [MusicCoverThumbnails] 的内存缓存）。
     */
    fun decodeThumbnail(bytes: ByteArray, targetPx: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        val opts = BitmapFactory.Options().apply { inSampleSize = sampleSizeFor(bounds.outWidth, bounds.outHeight, targetPx) }
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
    }

    private fun sampleSizeFor(w: Int, h: Int, targetPx: Int): Int {
        var s = 1
        while (w / (s * 2) >= targetPx && h / (s * 2) >= targetPx) s *= 2
        return s
    }
}
