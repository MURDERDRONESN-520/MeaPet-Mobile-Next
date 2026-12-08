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

package com.meapet.mobile.avatar

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

/**
 * 助手头像（图片档）的取图、落地与清理——形状照 `core/WallpaperStore`，出口形状不同。
 *
 * 相册 PhotoPicker 给的是 `content://` URI，读取权限是进程级**临时**授权，所以选图回调里
 * 必须立刻把图取进 `filesDir/avatar/`，设置只存该文件的绝对路径（与壁纸同一条理由）。
 *
 * 与壁纸的两点差别：
 * - 壁纸存原图（JPEG，保留构图），头像存**裁好的正方形成品**——裁剪是一次性的用户动作，
 *   落地就该是最终形状，显示侧不再做第二次裁；
 * - 头像很小（[EDGE_PX] 单边封顶），存 PNG 不膨胀，也不必留 EXIF 方向。
 *
 * 圆形不是这里的事：显示处本来就是圆容器，文件是方图。裁剪界面里那圈遮罩只是预览。
 */
class AvatarStore(private val context: Context) {

    private val dir: File get() = File(context.filesDir, DIR_NAME).apply { mkdirs() }

    /**
     * 把选中的图解码成**可供交互裁剪**的位图：采样到单边 ≤ [MAX_SOURCE_EDGE]、按 EXIF 转正。
     * 失败（读不到、解不出）返回 null，由调用方出声。
     */
    suspend fun decodeForCrop(uri: Uri): Bitmap? = withContext(Dispatchers.IO) {
        val resolver = context.contentResolver ?: return@withContext null

        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@withContext null

        val orientation = resolver.openInputStream(uri)?.use {
            runCatching {
                ExifInterface(it).getAttributeInt(
                    ExifInterface.TAG_ORIENTATION,
                    ExifInterface.ORIENTATION_NORMAL
                )
            }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)
        } ?: ExifInterface.ORIENTATION_NORMAL

        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= MAX_SOURCE_EDGE) sample *= 2
        val decoded = resolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.ARGB_8888
            })
        } ?: return@withContext null

        val rotated = rotate(decoded, orientation)
        if (rotated !== decoded) decoded.recycle()
        rotated
    }

    /**
     * 从 [source] 里取 [square] 这块正方形，缩到单边 ≤ [EDGE_PX] 后落盘，返回绝对路径。
     * 只保留最新一张（旧文件随即删除），失败返回 null 且不留下半成品。
     */
    suspend fun installCropped(source: Bitmap, square: IntSquare): String? = withContext(Dispatchers.IO) {
        val x = square.x.coerceIn(0, (source.width - square.side).coerceAtLeast(0))
        val y = square.y.coerceIn(0, (source.height - square.side).coerceAtLeast(0))
        val side = square.side.coerceAtMost(minOf(source.width - x, source.height - y)).coerceAtLeast(1)
        // 取满幅正方形时 createBitmap 会**原样返回 source**，所以回收只能挑自己造的那份：
        // 把调用方还在用的位图 recycle 掉，裁剪界面下一帧就炸在已回收的 bitmap 上。
        val cropped = Bitmap.createBitmap(source, x, y, side, side)
        val scaled = if (cropped.width > EDGE_PX) {
            Bitmap.createScaledBitmap(cropped, EDGE_PX, EDGE_PX, true)
        } else {
            cropped
        }

        val out = File(dir, "avatar_${System.currentTimeMillis()}.png")
        try {
            FileOutputStream(out).use { scaled.compress(Bitmap.CompressFormat.PNG, 100, it) }
        } catch (_: Exception) {
            out.delete()
            if (scaled !== source) scaled.recycle()
            return@withContext null
        }
        if (scaled !== source) scaled.recycle()

        dir.listFiles()?.filter { it != out && it.isFile }?.forEach { it.delete() }
        out.absolutePath
    }

    /**
     * 导出用：把设置里的头像路径解析成**本目录内**的现有文件，否则 null。
     * 目录外一律不导——那是设备本地路径，指到别处时把任意文件打进导出包不是本案要的行为。
     */
    fun backupFileFor(path: String?): File? {
        if (path.isNullOrBlank()) return null
        val target = runCatching { File(path).canonicalFile }.getOrNull() ?: return null
        val root = runCatching { File(context.filesDir, DIR_NAME).canonicalPath }.getOrNull()
            ?: return null
        return if (target.parentFile?.canonicalPath == root && target.isFile) target else null
    }

    /** 备份导入用：把包内文件装进本目录，返回绝对路径（形状与 WallpaperStore.installLocally 一致）。 */
    suspend fun installLocally(source: File): String? = withContext(Dispatchers.IO) {
        val out = File(dir, "avatar_${System.currentTimeMillis()}.png")
        runCatching { source.copyTo(out, overwrite = true) }.getOrElse { return@withContext null }
        dir.listFiles()?.filter { it != out && it.isFile }?.forEach { it.delete() }
        out.absolutePath
    }

    /** 回落文本档 / 换图前清场：清空头像目录。 */
    fun clearAll() {
        runCatching { File(context.filesDir, DIR_NAME).listFiles()?.forEach { it.delete() } }
    }

    private fun rotate(src: Bitmap, orientation: Int): Bitmap {
        val degrees = when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> 90f
            ExifInterface.ORIENTATION_ROTATE_180 -> 180f
            ExifInterface.ORIENTATION_ROTATE_270 -> 270f
            else -> 0f
        }
        if (degrees == 0f) return src
        return Bitmap.createBitmap(src, 0, 0, src.width, src.height, Matrix().apply { postRotate(degrees) }, true)
    }

    private companion object {
        const val DIR_NAME = "avatar"

        /** 成品单边上限：28dp 圆点在任何密度（含 4K 屏 3.5x ≈ 98px）都不糊，又不至于白占盘。 */
        const val EDGE_PX = 256

        /** 解码上限：只服务裁剪时的预览与取块，比壁纸保守（头像不需要原图分辨率）。 */
        const val MAX_SOURCE_EDGE = 2048
    }
}
