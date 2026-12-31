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

import com.meapet.mobile.R
import net.lingala.zip4j.ZipFile
import net.lingala.zip4j.model.FileHeader
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream

/** 校验通过的包内容：manifest + 按包内路径可取的条目头。 */
data class BackupContents(
    val manifest: BackupManifest,
    val createdAt: String,
    /** 类别 → (包内路径, 条目头)。一个类别只允许出现一次。 */
    val perCategory: Map<BackupCategory, Pair<String, FileHeader>>,
) {
    val categories: Set<BackupCategory> get() = perCategory.keys
}

/**
 * 读包 + 两级版本校验（`format` 与逐条目 `schema` 都是**不等即拒**，零迁移口径）。
 *
 * 口令在这里**不清零**——UI 侧一次输入要跨"校验→落地"两步用，清在它自己收尾。
 * 读侧用 `ZipFile`（不是 ZipInputStream）：SAF 的 Uri 流不可随机重读，所以先
 * 整份暂存到 cacheDir 再按中央目录读，这正是本案"cacheDir 暂存"那一步的用途。
 */
object BackupInspector {

    /**
     * **文本**条目解压后的上限——这是内存闸，不是对用户包体积的裁判。
     *
     * 文本条目走 `readBytes` 整读进堆（manifest 与 设置/对话/记忆 三类 JSON），
     * 而 manifest 的 `bytes` 与 zip 头里的 `uncompressedSize` 都是包方自报
     * （两者对账只保证互相一致，不保证真实），deflate 对全零正文能压到千倍级——
     * 不设这道闸，一个几百 KB 的包就能把堆撑爆。
     *
     * 二进制条目（壁纸、形象内嵌 bundle）**不受这个上限管**：它们流式写盘，
     * 吃的磁盘不是堆。形象是一个条目装整个 `filesDir/pet`，原画质一套 8192×2 纹理
     * 实测就在 100 MB 上下——给它套 64 MiB 等于「用户自己的包导不回自己的机器」，
     * 所以 2026-11-05 按人裁把体积校验从导入侧整个撤掉（见 BackupService.stageForRead）。
     */
    private const val MAX_TEXT_ENTRY_BYTES = 64L * 1024 * 1024

    private const val COPY_BUFFER_BYTES = 8 * 1024

    private fun oversize(text: (res: Int, args: Array<out Any?>) -> String): Nothing = throw ManifestRejectException(
        text(R.string.backup_inspect_oversize_fmt, arrayOf(MAX_TEXT_ENTRY_BYTES / 1024 / 1024))
    )

    /** 边读边计数，越界即抛（调用方的中间体清理由 [BackupImporter] 的 finally 负责）。 */
    private fun InputStream.readBounded(text: (res: Int, args: Array<out Any?>) -> String): ByteArray {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(COPY_BUFFER_BYTES)
        var total = 0L
        while (true) {
            val n = read(buf)
            if (n < 0) break
            total += n
            if (total > MAX_TEXT_ENTRY_BYTES) oversize(text)
            out.write(buf, 0, n)
        }
        return out.toByteArray()
    }

    /** 二进制条目：流式写盘，不设字节上限（磁盘才是它的边界，写不下会自己出声）。 */
    private fun InputStream.extractStreamTo(target: File) {
        target.outputStream().use { sink -> this.copyTo(sink) }
    }

    fun inspect(
        stageFile: File,
        password: CharArray,
        text: (res: Int, args: Array<out Any?>) -> String,
    ): BackupContents {
        ZipFile(stageFile, password).use { zip ->
            val headers: List<FileHeader> = zip.fileHeaders
            val byPath = headers.associateBy { it.fileName }

            val manifestHeader = byPath[BackupExporter.MANIFEST_ENTRY]
                ?: throw ManifestRejectException(text(R.string.backup_inspect_missing_manifest, emptyArray()))
            val manifest = BackupFormat.decode(zip.readEntryText(manifestHeader, text), text)

            val perCategory = mutableMapOf<BackupCategory, Pair<String, FileHeader>>()
            headers.forEach { header ->
                if (header.fileName == BackupExporter.MANIFEST_ENTRY) return@forEach
                val path = header.fileName
                val category = BackupCategory.fromPath(path) ?: run {
                    // 只忽略显式登记的外部环境类别（llz 的 files/compaction）；
                    // 其余未知路径（含篡改包）仍整包拒——不放宽安全边界。
                    if (BackupCategory.isIgnorableExternalPath(path)) return@forEach
                    throw ManifestRejectException(text(R.string.backup_inspect_unknown_path_fmt, arrayOf(path)))
                }
                val entry = manifest.entries.firstOrNull { it.path == path }
                    ?: throw ManifestRejectException(text(R.string.backup_inspect_unregistered_fmt, arrayOf(path)))
                if (!BackupFormat.entrySupported(entry)) {
                    throw ManifestRejectException(
                        text(
                            R.string.backup_inspect_schema_unsupported_fmt,
                            arrayOf<Any?>(entry.name, entry.schema, BackupFormat.SUPPORTED_SCHEMA[entry.name]),
                        )
                    )
                }
                if (perCategory.containsKey(category)) {
                    throw ManifestRejectException(text(R.string.backup_inspect_duplicate_entry_fmt, arrayOf(path)))
                }
                // bytes 只做合理性对账（不当校验和用，完整性由解密失败兜）
                if (entry.bytes != header.uncompressedSize) {
                    throw ManifestRejectException(
                        text(
                            R.string.backup_inspect_size_mismatch_fmt,
                            arrayOf<Any?>(entry.name, entry.bytes, header.uncompressedSize),
                        )
                    )
                }
                perCategory[category] = path to header
            }
            return BackupContents(manifest, manifest.createdAt, perCategory.toMap())
        }
    }

    /** 选定类别 → 内容文本；未选的类别不解密。 */
    fun readText(
        contents: BackupContents,
        category: BackupCategory,
        stageFile: File,
        password: CharArray,
        text: (res: Int, args: Array<out Any?>) -> String,
    ): String? {
        val pair = contents.perCategory[category] ?: return null
        return ZipFile(stageFile, password).use { zip -> zip.readEntryText(zip.getFileHeader(pair.first), text) }
    }

    /** 选定类别 → 把条目解出到目标文件（壁纸这类二进制不走内存）。 */
    fun extractTo(
        contents: BackupContents,
        category: BackupCategory,
        stageFile: File,
        password: CharArray,
        target: File,
    ): Boolean {
        val pair = contents.perCategory[category] ?: return false
        ZipFile(stageFile, password).use { zip ->
            zip.getInputStream(zip.getFileHeader(pair.first)).use { input ->
                input.extractStreamTo(target)
            }
        }
        return true
    }

    private fun ZipFile.readEntryText(header: FileHeader, text: (res: Int, args: Array<out Any?>) -> String): String =
        getInputStream(header).use { it.readBounded(text).toString(Charsets.UTF_8) }
}
