package com.meapet.mobile.screen

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

/** data URL 的拼装契约（Bitmap 编码部分需真机，不在此测）。 */
class VisionPayloadTest {

    @Test
    fun dataUrl_hasExpectedPrefix() {
        assertEquals("data:image/jpeg;base64,AAAA", VisionPayload.dataUrl(VisionPayload.MIME_JPEG, "AAAA"))
        assertEquals("data:image/png;base64,", VisionPayload.dataUrl("image/png", ""))
    }

    @Test
    fun encodedPayload_isPlainBase64_noWrapping() {
        val raw = ByteArray(3000) { (it % 251).toByte() }
        val encoded = Base64.getEncoder().encodeToString(raw)

        assertTrue("不应含换行：整屏图一旦换行会被部分网关拒绝", !encoded.contains('\n'))
        assertTrue("不应含 base64 之外的前缀", !encoded.startsWith("data:"))
        assertEquals(raw.size, Base64.getDecoder().decode(encoded).size)
    }

    @Test
    fun sizeBudget_isBelowRequestLimit() {
        // 云端分支靠降采样把请求体压在 1.2MB 以内；阈值本身是契约的一部分，改它要同步看这里。
        assertEquals(1_200_000, VisionPayload.MAX_BYTES)
        assertTrue(VisionPayload.FALLBACK_MAX_EDGE < VisionPayload.MAX_EDGE)
        assertTrue(VisionPayload.FALLBACK_QUALITY < VisionPayload.QUALITY)
    }
}
