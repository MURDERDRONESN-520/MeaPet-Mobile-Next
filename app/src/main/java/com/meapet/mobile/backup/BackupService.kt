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

package com.meapet.mobile.backup

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.meapet.mobile.R
import java.io.File
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

/**
 * SAF 与导出/导入核心之间的薄服务层：暂存、取名、清扫、上限。
 *
 * 口令不在这里出现——它由 UI 收集、按次传给 exporter/importer，本层只管字节搬运。
 */
class BackupService(private val context: Context) {

    private val resolver = context.contentResolver

    /** 暂存目录：导入包体、解出的壁纸中间体、以及换图时旧图的临时副本都落在这里。 */
    val stagingDir: File = File(context.cacheDir, "backup").apply { mkdirs() }

    companion object {
        private val UTC_COMPACT = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HHmmss'Z'")
            .withZone(ZoneOffset.UTC)

        /** 导出默认名的时间戳部分（人工裁决的命名口径：<UTC紧凑>_MeaPet-Android.zip）。 */
        fun utcCompactNow(): String = UTC_COMPACT.format(Instant.now())
    }

    /**
     * 把 SAF 选来的 zip 整份暂存到 cacheDir，返回本地文件（可随机重读，供中央目录解析）。
     *
     * **不校验体积**（用户 2026-11-05 裁「已经不应该校验体积了」）。原来这里有两道 128 MiB 的闸，
     * 而 1.8.0 的包把导入形象一起装了进来——原画质一套 8192×2 纹理实测 102 MB 上下，
     * 两套就必然越界，于是**用户自己的包导不回自己的机器**。暂存只是往 cacheDir 拷字节，
     * 吃的不是堆而是磁盘；磁盘真不够时会从写入本身出声，不需要一个凭经验拍的常数替它挡。
     */
    fun stageForRead(uri: Uri): File {
        val target = File(stagingDir, "in_${System.currentTimeMillis()}.zip")
        resolver.openInputStream(uri).use { input ->
            // IllegalArgumentException 类型保持不变：BackupViewModel 靠它识别「打开输入流失败」的前缀分类
            input ?: throw IllegalArgumentException(context.getString(R.string.backup_open_input_failed))
            target.outputStream().use { input.copyTo(it) }
        }
        return target
    }

    /** 打开 SAF「创建文档」给出的目标流（导出写这里，明文不落盘）。 */
    fun openWriteSink(uri: Uri) = resolver.openOutputStream(uri)
        ?: throw ManifestRejectException(context.getString(R.string.backup_open_output_failed))

    /**
     * 进页清扫：删掉暂存目录里剩下的东西。
     *
     * 导入的包体（含解密前的密文与解出的壁纸中间体）只在一次操作里有用；
     * 崩溃/被杀留下的残料下次进这一页就清掉。异常吞掉——清扫失败不该挡住页面打开，
     * cacheDir 本身也会被系统在空间不足时回收。
     */
    fun sweepStaleStaging() {
        runCatching { stagingDir.listFiles()?.forEach { it.delete() } }
    }

    /**
     * SAF Uri 的显示名。各家 provider 的 `lastPathSegment` 形态不一（有的是
     * `content/document/1234`），所以只认 DISPLAY_NAME，取不到就返回 null 由调用方兜。
     */
    fun displayName(uri: Uri): String? = runCatching {
        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0)?.takeIf { it.isNotBlank() } else null
        }
    }.getOrNull()
}
