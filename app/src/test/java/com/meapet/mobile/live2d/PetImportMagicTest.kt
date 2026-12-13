package com.meapet.mobile.live2d

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 文件头嗅探的判据。
 *
 * 这一格之所以值得测，是因为它替换掉了"看扩展名"那条路，而后者错的方式都很日常：
 * 微信把 `model.zip` 存成 `model.bin`、iOS 传来的 HEIC 被改名、`*.zip.1`、无扩展名……
 * 分类一旦错，用户看到的就是一句说错话的报错。所以这里逐格式钉住，并额外钉住
 * "头部不足 16 字节不许抛异常"（空文件、管道型 Provider 都会给出不足的头部）。
 */
class PetImportMagicTest {

    private fun bytes(vararg values: Int): ByteArray = ByteArray(values.size) { values[it].toByte() }

    private fun ascii(text: String): ByteArray = text.toByteArray(Charsets.US_ASCII)

    private fun head(vararg parts: ByteArray): ByteArray {
        val out = ByteArray(parts.sumOf { it.size })
        var offset = 0
        for (part in parts) {
            part.copyInto(out, offset)
            offset += part.size
        }
        return out
    }

    @Test
    fun pngSignatureIsImage() {
        val png = head(
            bytes(0x89),
            ascii("PNG"),
            bytes(0x0D, 0x0A, 0x1A, 0x0A),
            ascii("IHDR"),
        )
        assertEquals(PetImportMagic.Container.IMAGE, PetImportMagic.classify(png))
        assertFalse(PetImportMagic.isZip(png))
    }

    @Test
    fun jpegSignatureIsImage() {
        val jpeg = head(bytes(0xFF, 0xD8, 0xFF), ascii("Exif"), bytes(0, 0))
        assertEquals(PetImportMagic.Container.IMAGE, PetImportMagic.classify(jpeg))
    }

    @Test
    fun webpSignatureIsImage() {
        // "RIFF" + 4 字节长度 + "WEBP"
        val webp = head(ascii("RIFF"), bytes(0x24, 0x00, 0x00, 0x00), ascii("WEBP"), ascii("VP8 "))
        assertEquals(PetImportMagic.Container.IMAGE, PetImportMagic.classify(webp))
    }

    @Test
    fun heifAndAvifBrandsAreImages() {
        // iPhone 直出：4 字节长度 + "ftyp" + brand
        val heic = head(bytes(0x00, 0x00, 0x00, 0x18), ascii("ftyp"), ascii("heic"), bytes(0, 0, 0, 0))
        val avif = head(bytes(0x00, 0x00, 0x00, 0x1C), ascii("ftyp"), ascii("avif"), bytes(0, 0, 0, 0))
        assertEquals(PetImportMagic.Container.IMAGE, PetImportMagic.classify(heic))
        assertEquals(PetImportMagic.Container.IMAGE, PetImportMagic.classify(avif))
    }

    @Test
    fun gifAndBmpAreImages() {
        assertEquals(PetImportMagic.Container.IMAGE, PetImportMagic.classify(ascii("GIF89a") + bytes(1, 2)))
        assertEquals(PetImportMagic.Container.IMAGE, PetImportMagic.classify(ascii("BM") + bytes(0, 0, 0, 0)))
    }

    @Test
    fun mp4IsNotMistakenForImage() {
        // 同为 ISO-BMFF 容器，但 brand=isom 是视频；误判成图片会让用户拿到"这不是能解码的图片"
        val mp4 = head(bytes(0x00, 0x00, 0x00, 0x20), ascii("ftyp"), ascii("isom"), bytes(0, 0, 0, 0))
        assertEquals(PetImportMagic.Container.UNKNOWN, PetImportMagic.classify(mp4))
    }

    @Test
    fun zipLocalHeaderIsZip() {
        assertEquals(PetImportMagic.Container.ZIP, PetImportMagic.classify(bytes(0x50, 0x4B, 0x03, 0x04, 0x14, 0x00)))
    }

    @Test
    fun emptyZipArchiveStillCountsAsZip() {
        // 空归档（PK\5\6）：判成 zip 之后会以"包里没有 .model3.json"报出来，比"认不出"准
        assertEquals(PetImportMagic.Container.ZIP, PetImportMagic.classify(bytes(0x50, 0x4B, 0x05, 0x06)))
    }

    @Test
    fun shortHeadsDoNotThrow() {
        // 空文件 / 只有两字节 / 只有三字节：越界访问必须返回 UNKNOWN 而不是抛异常
        assertEquals(PetImportMagic.Container.UNKNOWN, PetImportMagic.classify(ByteArray(0)))
        assertEquals(PetImportMagic.Container.UNKNOWN, PetImportMagic.classify(bytes(0x50)))
        assertEquals(PetImportMagic.Container.UNKNOWN, PetImportMagic.classify(bytes(0x50, 0x4B)))
        assertEquals(PetImportMagic.Container.UNKNOWN, PetImportMagic.classify(bytes(0xFF, 0xD8)))
    }

    @Test
    fun textFileIsUnknown() {
        assertEquals(PetImportMagic.Container.UNKNOWN, PetImportMagic.classify(ascii("{\"version\":3}")))
        assertEquals(PetImportMagic.Container.UNKNOWN, PetImportMagic.classify(ascii("moc3")))
    }

    @Test
    fun headBytesBudgetCoversHeifBrand() {
        // HEAD_BYTES 必须容得下 ftyp 的 brand（偏移 8..11），否则 HEIC 会被判成 UNKNOWN
        assertTrue(PetImportMagic.HEAD_BYTES >= 12)
    }
}
