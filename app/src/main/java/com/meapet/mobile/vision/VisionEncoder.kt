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

package com.meapet.mobile.vision

import android.graphics.Bitmap
import android.util.Log
import java.io.ByteArrayOutputStream
import java.util.Base64
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * 整屏帧 → `data:` URL（统一识图模块的编码层，原 screen/VisionPayload）。
 *
 * 只做编码，不碰网络与隐私判定：能不能取帧、要不要发，全由调用方在这之前裁
 * （现消费者：`screen/ScreenRecognitionController.readScreenVision`、`chat/AttachmentStore`、`screen/VisionProbe`）。
 *
 * 体积策略：整屏原图（720×1600 级）按长边 [MAX_EDGE] 降采样、JPEG 质量 [QUALITY]；
 * 若 base64 前的字节仍超 [MAX_BYTES]，退到 [FALLBACK_MAX_EDGE]／[FALLBACK_QUALITY] 再编一次。
 * 目的是把请求体压在可接受范围内——整屏高分辨率既贵又慢，而识屏只要求"看得清布局与文字"。
 *
 * `java.util.Base64`（API 26+，与 minSdk 一致）而非 `android.util.Base64`：后者在 JVM 单测里是空桩。
 */
object VisionEncoder {

    private const val TAG = "VisionEncoder"

    const val MIME_JPEG = "image/jpeg"

    const val MAX_EDGE = 1024
    const val QUALITY = 80
    const val MAX_BYTES = 1_200_000
    const val FALLBACK_MAX_EDGE = 768
    const val FALLBACK_QUALITY = 60

    /** data URL 里 base64 载荷的起点标记（[dataUrl] 的拼法与之对齐）。 */
    private const val BASE64_MARKER = ";base64,"

    /** 拼 `data:<mime>;base64,<payload>`。纯函数，便于单测。 */
    fun dataUrl(mime: String, base64: String): String = "data:$mime;base64,$base64"

    /** [dataUrl] 的逆：取回原始字节；不是 `data:…;base64,` 形状或解码失败返回 null。 */
    fun decodeDataUrlBytes(dataUrl: String): ByteArray? {
        val idx = dataUrl.indexOf(BASE64_MARKER)
        if (idx < 0) return null
        return runCatching { Base64.getDecoder().decode(dataUrl.substring(idx + BASE64_MARKER.length)) }.getOrNull()
    }

    /** 整帧编码成可直接塞进 `image_url.url` 的 data URL。位图由调用方持有与回收。 */
    fun encodeJpegDataUrl(
        bitmap: Bitmap,
        maxEdge: Int = MAX_EDGE,
        quality: Int = QUALITY,
    ): String =
        dataUrl(MIME_JPEG, Base64.getEncoder().encodeToString(encodeJpegBytes(bitmap, maxEdge, quality)))

    /** 同 [encodeJpegDataUrl] 的口径，但返回 JPEG 字节——聊天附件落盘用（回放时免再解码）。 */
    fun encodeJpegBytes(
        bitmap: Bitmap,
        maxEdge: Int = MAX_EDGE,
        quality: Int = QUALITY,
    ): ByteArray {
        var bytes = compress(bitmap, maxEdge, quality)
        if (bytes.size > MAX_BYTES) {
            Log.i(TAG, "整屏编码 ${bytes.size}B 超限，降级重编")
            bytes = compress(bitmap, FALLBACK_MAX_EDGE, FALLBACK_QUALITY)
        }
        return bytes
    }

    private fun compress(bitmap: Bitmap, maxEdge: Int, quality: Int): ByteArray {
        val scaled = scaleToMaxEdge(bitmap, maxEdge)
        return try {
            ByteArrayOutputStream().use { out ->
                scaled.compress(Bitmap.CompressFormat.JPEG, quality, out)
                out.toByteArray()
            }
        } finally {
            if (scaled !== bitmap) scaled.recycle()
        }
    }

    /** 长边超过 [maxEdge] 时等比缩小；否则原样返回（调用方据 `!==` 判断要不要回收）。 */
    internal fun scaleToMaxEdge(bitmap: Bitmap, maxEdge: Int): Bitmap {
        val longest = max(bitmap.width, bitmap.height)
        if (longest <= maxEdge) return bitmap
        val ratio = maxEdge.toFloat() / longest
        val w = (bitmap.width * ratio).roundToInt().coerceAtLeast(1)
        val h = (bitmap.height * ratio).roundToInt().coerceAtLeast(1)
        return runCatching { Bitmap.createScaledBitmap(bitmap, w, h, true) }
            .onFailure { Log.w(TAG, "降采样失败，改用原图", it) }
            .getOrDefault(bitmap)
    }
}
