package com.meapet.mobile.backup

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

    private fun oversize(): Nothing = throw ManifestRejectException(
        "文本条目解压后超过 ${MAX_TEXT_ENTRY_BYTES / 1024 / 1024} MiB，拒绝整读进内存"
    )

    /** 边读边计数，越界即抛（调用方的中间体清理由 [BackupImporter] 的 finally 负责）。 */
    private fun InputStream.readBounded(): ByteArray {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(COPY_BUFFER_BYTES)
        var total = 0L
        while (true) {
            val n = read(buf)
            if (n < 0) break
            total += n
            if (total > MAX_TEXT_ENTRY_BYTES) oversize()
            out.write(buf, 0, n)
        }
        return out.toByteArray()
    }

    /** 二进制条目：流式写盘，不设字节上限（磁盘才是它的边界，写不下会自己出声）。 */
    private fun InputStream.extractStreamTo(target: File) {
        target.outputStream().use { sink -> this.copyTo(sink) }
    }

    fun inspect(stageFile: File, password: CharArray): BackupContents {
        ZipFile(stageFile, password).use { zip ->
            val headers: List<FileHeader> = zip.fileHeaders
            val byPath = headers.associateBy { it.fileName }

            val manifestHeader = byPath[BackupExporter.MANIFEST_ENTRY]
                ?: throw ManifestRejectException("缺 manifest.json")
            val manifest = BackupFormat.decode(zip.readEntryText(manifestHeader))

            val perCategory = mutableMapOf<BackupCategory, Pair<String, FileHeader>>()
            headers.forEach { header ->
                if (header.fileName == BackupExporter.MANIFEST_ENTRY) return@forEach
                val path = header.fileName
                val category = BackupCategory.fromPath(path)
                    ?: throw ManifestRejectException("包内未知路径: $path")
                val entry = manifest.entries.firstOrNull { it.path == path }
                    ?: throw ManifestRejectException("manifest 未登记该条目: $path")
                if (!BackupFormat.entrySupported(entry)) {
                    throw ManifestRejectException(
                        "条目 ${entry.name} schema=${entry.schema} 不支持" +
                            "（支持值 ${BackupFormat.SUPPORTED_SCHEMA[entry.name]}）"
                    )
                }
                if (perCategory.containsKey(category)) {
                    throw ManifestRejectException("同类别重复条目: $path")
                }
                // bytes 只做合理性对账（不当校验和用，完整性由解密失败兜）
                if (entry.bytes != header.uncompressedSize) {
                    throw ManifestRejectException(
                        "条目 ${entry.name} 字节数不符: manifest=${entry.bytes} 实际=${header.uncompressedSize}"
                    )
                }
                perCategory[category] = path to header
            }
            return BackupContents(manifest, manifest.createdAt, perCategory.toMap())
        }
    }

    /** 选定类别 → 内容文本；未选的类别不解密。 */
    fun readText(contents: BackupContents, category: BackupCategory, stageFile: File, password: CharArray): String? {
        val pair = contents.perCategory[category] ?: return null
        return ZipFile(stageFile, password).use { zip -> zip.readEntryText(zip.getFileHeader(pair.first)) }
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

    private fun ZipFile.readEntryText(header: FileHeader): String =
        getInputStream(header).use { it.readBounded().toString(Charsets.UTF_8) }
}
