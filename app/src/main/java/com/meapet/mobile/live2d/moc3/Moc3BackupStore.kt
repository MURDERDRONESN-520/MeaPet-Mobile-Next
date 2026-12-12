/*
 * Copyright (c) 2026 MURDERDRONESN-520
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

package com.meapet.mobile.live2d.moc3

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

/**
 * 源文件备份仓库：把待修的 `.moc3` 原样复制到公共下载目录。
 *
 * 两条通路（按系统版本与权限切换，都落到 `Download/MeaPet-moc3/`）：
 * - **MediaStore**（API 29+，无需任何权限）：`MediaStore.Downloads` 是官方给这类
 *   「用户可见的导出产物」准备的入口，写进去的文件在系统文件管理器里可见、可拷走；
 * - **直接路径**（API 28 及以下）：`Environment.getExternalStoragePublicDirectory(DIRECTORY_DOWNLOADS)`。
 *
 * 备份**永远是第一步**：修补写回源路径前必须先有这份副本，否则用户再也拿不回原模型。
 */
internal object Moc3BackupStore {

    private const val TAG = "Moc3BackupStore"

    /** 下载目录下的子目录名。所有备份放一处，方便用户在文件管理器里一次性找到。 */
    private const val SUB_DIR = "MeaPet-moc3"

    /** 备份结果。 */
    data class Backup(val uri: Uri?, val displayPath: String, val bytes: Long)

    /** 把 [bytes] 备份到下载目录；[fileName] 由调用方保证唯一（带时间戳）。 */
    suspend fun backup(context: Context, bytes: ByteArray, fileName: String): Backup =
        withContext(Dispatchers.IO) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                backupViaMediaStore(context, bytes, fileName)
            } else {
                backupViaPath(bytes, fileName)
            }
        }

    private fun backupViaMediaStore(context: Context, bytes: ByteArray, fileName: String): Backup {
        val resolver = context.contentResolver
        val relativePath = "${Environment.DIRECTORY_DOWNLOADS}/$SUB_DIR"
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
            put(MediaStore.MediaColumns.MIME_TYPE, "application/octet-stream")
            put(MediaStore.MediaColumns.RELATIVE_PATH, relativePath)
            // 写完再取消 pending：避免别的应用在写一半时读到残缺文件
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val collection = MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val uri = resolver.insert(collection, values)
            ?: throw IOException("MediaStore 拒绝创建条目（下载目录不可写？）")
        try {
            resolver.openOutputStream(uri)?.use { out -> out.write(bytes) }
                ?: throw IOException("MediaStore 打不开输出流")
            val done = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
            resolver.update(uri, done, null, null)
            Log.i(TAG, "备份完成（MediaStore）：$relativePath/$fileName，${bytes.size} 字节")
            return Backup(uri = uri, displayPath = "Download/$SUB_DIR/$fileName", bytes = bytes.size.toLong())
        } catch (t: Throwable) {
            // 半成品条目必须删掉，否则下载目录里留一个 0 字节的同名文件
            runCatching { resolver.delete(uri, null, null) }
            throw t
        }
    }

    private fun backupViaPath(bytes: ByteArray, fileName: String): Backup {
        @Suppress("DEPRECATION")
        val downloads = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        val dir = File(downloads, SUB_DIR)
        if (!dir.exists() && !dir.mkdirs()) throw IOException("无法创建下载目录：${dir.absolutePath}")
        val target = File(dir, fileName)
        target.writeBytes(bytes)
        Log.i(TAG, "备份完成（直接路径）：${target.absolutePath}，${bytes.size} 字节")
        return Backup(uri = null, displayPath = "Download/$SUB_DIR/$fileName", bytes = bytes.size.toLong())
    }
}
