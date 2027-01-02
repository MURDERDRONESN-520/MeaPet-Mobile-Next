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

import java.io.File
import java.io.InputStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * 封面字节读取（[MusicCover]）的钉法：每份样本都先由**权威工具**验过「封面确实在文件里、别的工具读得出」，
 * 再断本案读得出同样的字节。取证见状态根 `evidence/music-player/2026-12-23-ui-batch-cover-parsing-and-tests.md`。
 *
 * 样本口径（2026-12-23 重建，理由见同一份 evidence 的「样本清单更正」节）：
 * - 音频轨一律本机 lavfi 合成（`sine` / `gradients` / `testsrc`），不把个人曲库内容提交进仓；
 * - 封面块由权威工具写：mp3 走 ffmpeg `-disposition:v attached_pic`（v2.3 四字节大端 / v2.4 syncsafe）、
 *   flac 走 `metaflac --import-picture-from`，并由 `ffprobe` / `metaflac --list` / `--export-picture-to` 复核；
 * - m4a 的 `covr` 由人 2026-12-24 验收轮加裁接入（`moov/udta/meta/ilst/covr/data`），
 *   与源 JPEG 逐字节对齐；未接的 wav（`pcm_f32le` 形状）、ogg（vorbis）断言回 null。
 *
 * 一条实测更正钉在下面：FLAC 块内字段是**大端**。我方起初按小端读，把小端口径做成样本喂 ffmpeg，
 * 它当场报 `Invalid picture type: 50331648`（=0x03000000）⇒ 改回大端才与权威读数一致。
 */
@RunWith(RobolectricTestRunner::class)
class MusicCoverTest {

    // 样本落 TemporaryFolder（仓内惯例）：测后 JUnit 自动删整目录，不在 /tmp 留残渣。
    // （此前用 File.createTempFile 且无清理，每轮跑测在 /tmp 留下 9 个 cover-* 音频文件。）
    @get:Rule
    val tmp = TemporaryFolder()

    private fun fixture(name: String): ByteArray =
        checkNotNull(javaClass.getResourceAsStream("/music/$name")) { "missing fixture music/$name" }
            .use(InputStream::readBytes)

    private fun fixtureFile(name: String): File =
        tmp.newFile(name).apply { writeBytes(fixture(name)) }

    /** 封面 PNG 指纹：mp3 两份样本里嵌的就是这 99 字节的 PNG（32×32 单色）。 */
    private val coverPng: ByteArray by lazy { fixture("cover.png") }

    /** 封面 JPEG 指纹：flac（jpg 那份）与 m4a 样本里嵌的就是这张 450×253 的确定性 JPEG。 */
    private val coverJpeg: ByteArray by lazy { fixture("cover450.jpg") }

    @Test
    fun `ID3v2 两种长度编码各读对各的：v2、3 与 v2、4 的 APIC 都取到同一张封面`() {
        for (name in listOf("cover-mp3v23.mp3", "cover-mp3v24.mp3")) {
            val got = MusicCover.read(fixtureFile(name))
            assertNotNull("$name 应读出封面", got)
            assertArrayEquals("$name 的封面字节应与源 PNG 一致", coverPng, got)
        }
    }

    @Test
    fun `FLAC PICTURE 块按大端读：手工样本与 metaflac 样本都与源图逐字节一致`() {
        // 手工块（大端字段、PNG 封面）：这条钉的是上面那条实测更正
        assertArrayEquals("手工 flac 样本", coverPng, MusicCover.read(fixtureFile("cover-flac.flac")))
        // metaflac 写入的 JPEG 封面：权威侧 metaflac --export-picture-to 导出的就是这 12718 字节
        val got = MusicCover.read(fixtureFile("cover-flac.jpg.flac"))
        assertNotNull("metaflac 写的 PICTURE 块应读得出", got)
        assertArrayEquals("与 metaflac --export-picture-to 的字节一致", coverJpeg, got)
    }

    @Test
    fun `真机样本 450x253 JPEG 的 APIC 逐字节读得出`() {
        val got = MusicCover.read(fixtureFile("cover-mp3-jpeg450.mp3"))
        assertNotNull("真机 450×253 JPEG APIC 应读得出", got)
        assertArrayEquals("与源 cover.jpg 逐字节一致", fixture("cover.jpg"), got!!)
    }

    @Test
    fun `m4a 的 covr data 盒按 MP4 盒长读：与源 JPEG 逐字节一致`() {
        val got = MusicCover.read(fixtureFile("cover.m4a"))
        assertNotNull("m4a 内含真 covr，应读得出", got)
        assertArrayEquals("与 metaflac/ffprobe 验过的源 JPEG 一致", coverJpeg, got!!)
    }

    @Test
    fun `ogg 与 opus 的 Vorbis comment 封面与源 JPEG 逐字节一致`() {
        for (name in listOf("cover-ogg-pic.ogg", "cover-opus-pic.opus")) {
            val got = MusicCover.read(fixtureFile(name))
            assertNotNull("$name 应读出封面", got)
            assertArrayEquals("$name 的封面字节应与源 JPEG 一致", fixture("cover.jpg"), got!!)
        }
    }

    @Test
    fun `wav 的 id3 chunk 与源 JPEG 逐字节一致`() {
        val got = MusicCover.read(fixtureFile("cover-wav-id3.wav"))
        assertNotNull("wav 的 id3 chunk 应读出封面", got)
        assertArrayEquals("与源 JPEG 一致", fixture("cover.jpg"), got!!)
    }

    @Test
    fun `无封面的样本回 null：无 APIC 的 mp3、无图 ogg 与 wav 都不硬造`() {
        assertNull("无 APIC 帧的 mp3 必须回 null（走占位回落）", MusicCover.read(fixtureFile("silent.mp3")))
        assertNull("无封面块的 ogg", MusicCover.read(fixtureFile("cover.ogg")))
        assertNull("无 id3 chunk 的 wav", MusicCover.read(fixtureFile("cover.wav")))
        assertNull("无封面块的 opus", MusicCover.read(fixtureFile("a.opus")))
    }

    @Test
    fun `封面解得出可画的位图`() {
        val png = MusicCover.decodeThumbnail(coverPng, MusicCoverThumbnails.THUMB_PX)
        assertNotNull("PNG 应解得出位图", png)
        assertEquals("样本本就是 32×32，不放大", 32, png!!.width)
        assertEquals(32, png.height)

        val jpeg = MusicCover.decodeThumbnail(coverJpeg, MusicCoverThumbnails.THUMB_PX)
        assertNotNull("真 JPEG（450×253）应解得出位图", jpeg)
        // 「降采样到 ≤ THUMB_PX」与「垃圾字节解不出位图」两格都不钉在这里：Robolectric 的 BitmapFactory
        // 影子忽略 inSampleSize（实测 decodeThumbnail(450×253 JPEG, 128) 回 450×253）、
        // 且对任意垃圾字节回一张 100×100 的假位图。钉它们等于钉影子自己的行为。
        // 降采样是否真生效、垃圾字节是否真回 null，归真机验收行（提案反证表「歌列表行形状」那格）。
        assertEquals("影子环境不降采样，这里只钉解得出位图", 450, jpeg!!.width)
    }

    @Test
    fun `怪值不带着整份文件进内存：APIC 声明的长度越界即回 null`() {
        // ID3v2.3 头 + 一帧声明长度远超 tag 实际范围的 APIC
        val header = byteArrayOf('I'.code.toByte(), 'D'.code.toByte(), '3'.code.toByte(), 3, 0, 0, 0, 0, 0, 20)
        val frame = byteArrayOf('A'.code.toByte(), 'P'.code.toByte(), 'I'.code.toByte(), 'C'.code.toByte()) +
            byteArrayOf(0, 0, 1, 0) + byteArrayOf(0, 0, 0, 0) // 声明 256 字节，实际只剩 0
        val file = tmp.newFile("怪-封面.mp3").apply { writeBytes(header + frame) }
        assertNull("按字段夹读，不信文件里的怪值", MusicCover.read(file))
    }
}
