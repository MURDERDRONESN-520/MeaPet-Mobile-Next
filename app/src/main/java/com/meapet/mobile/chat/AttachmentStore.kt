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

package com.meapet.mobile.chat

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Log
import com.meapet.mobile.screen.VisionPayload
import java.io.File
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable

/** 附件种类：图片（走多模态 image_url）/ 文本类文档（读出来拼进 content）。 */
@Serializable
enum class AttachmentKind { IMAGE, TEXT_DOC }

/**
 * 一条附件消息的元数据（attachment-input：DSH 解耦——每个附件就是一条独立 ChatMessage）。
 * 正文/字节都在磁盘（`chat_attachments/<id>.*`），这里只放引用与展示所需的最小事实。
 */
@Serializable
data class AttachmentRef(
    val id: String = UUID.randomUUID().toString(),
    val kind: AttachmentKind,
    val fileName: String,
    val mimeType: String,
    /** 文本类读取超上限被截断——组装时给模型注明。 */
    val truncated: Boolean = false,
)

/**
 * 聊天附件的落盘存取（attachment-input）。
 *
 * - 选图器给的是 content URI，不长期有效——**复制一份**进 App 私有目录才进历史；
 * - 图片先按 [VisionPayload] 口径压缩再存（存 JPEG 字节，回放免再解码）；
 * - 文本类 UTF-8 读取、超 [MAX_TEXT_CHARS] 截断（存的是截断后的正文，回放一致）；
 * - 白名单（[kindOf]）外的选择当场 [Ingest.Unsupported]，UI 负责说明原因。
 *
 * 级联删除不在本类职责里：谁删消息谁来调 [deleteAttachments]（ConversationManager 保持低耦合，
 * 不认文件）。重试的整轮清理**不调**这里——重试要把同轮附件重发，文件必须活着。
 */
class AttachmentStore(private val context: Context) {

    private val dir = File(context.filesDir, CHAT_ATTACHMENTS_DIR).apply { mkdirs() }

    sealed interface Ingest {
        data class Accepted(val ref: AttachmentRef) : Ingest
        /** 白名单外（如 PDF）：mime 是解析出来的类型（可能 null）。 */
        data class Unsupported(val mime: String?) : Ingest
        /**
         * 选回来的是图片、但当前模型声明不吃图片（[allowImage]=false）。
         * 判在**落盘之前**，所以这一支不留孤儿文件（人裁 2026-12-03：闸的对象是「这一颗是不是图片」，
         * text-only 模型的文本附件照收，入口不因图片被拦）。
         */
        data object ImageBlocked : Ingest
        data class Failed(val reason: String) : Ingest
    }

    /**
     * content URI → 分类 → 复制/压缩落盘 → 附件引用。IO 全在 IO 线程。
     *
     * @param allowImage 当前模型是否吃图片（真值源 `ProviderStore.supportsImageInput`）。
     *                   false 只拦 IMAGE 这一支，文本类不受该闸。
     */
    suspend fun ingest(uri: Uri, allowImage: Boolean = true): Ingest = withContext(Dispatchers.IO) {
        val name = displayName(uri) ?: "attachment"
        val mime = resolveMime(uri, name)
        when (kindOf(mime)) {
            AttachmentKind.IMAGE -> if (allowImage) ingestImage(uri, name) else Ingest.ImageBlocked
            AttachmentKind.TEXT_DOC -> ingestText(uri, name, mime)
            null -> Ingest.Unsupported(mime)
        }
    }

    fun exists(ref: AttachmentRef): Boolean = fileFor(ref.id) != null

    /** 气泡缩略解码用：落盘绝对路径；文件已不在返回 null（气泡回落文件名占位）。 */
    fun pathFor(ref: AttachmentRef): String? = fileFor(ref.id)?.absolutePath

    /** 回放用：读回落盘的 JPEG 字节；文件不在返回 null（调用侧降级占位文本）。 */
    fun imageBytes(ref: AttachmentRef): ByteArray? = runCatching {
        fileFor(ref.id)?.readBytes()
    }.getOrNull()

    /** 回放用：落盘字节 → `data:` URL（与识屏同一拼法）。 */
    fun imageDataUrl(ref: AttachmentRef): String? =
        imageBytes(ref)?.let { VisionPayload.dataUrl(VisionPayload.MIME_JPEG, java.util.Base64.getEncoder().encodeToString(it)) }

    /** 回放用：读回文本正文（落盘即截断后的正文）。 */
    fun textContent(ref: AttachmentRef): String? = runCatching {
        fileFor(ref.id)?.readText()
    }.getOrNull()

    /** 级联删除：删这些附件的落盘文件。@return 实际删掉的文件数。 */
    fun deleteAttachments(refs: List<AttachmentRef>): Int = refs.sumOf { ref ->
        runCatching { fileFor(ref.id)?.delete() ?: false }.getOrDefault(false)
            .let { if (it) 1 else 0 }
    }

    /** 备份导出用（ATTACHMENTS 类别）：全部落盘文件。 */
    fun allFiles(): List<File> = dir.listFiles()?.toList().orEmpty()

    /**
     * 数据管理用（data-category-clear）：直接清空落盘目录。@return 实际删掉的文件数。
     *
     * 与按引用删（[deleteAttachments]）的区别：按 kind 清文件时消息行**保留**（只剩文件名占位），
     * 没有"引用清单"可用，只能扫目录。调用侧的口径：消息行还在、字节没了 → 气泡与组装回落
     * 文件名占位/`[附件缺失: 名]`（attachment-input 既有降级），引用列原样不动。
     */
    fun clearAllFiles(): Int = dir.listFiles()?.count { runCatching { it.delete() }.getOrDefault(false) } ?: 0

    /** 备份导入用：确保目录在。 */
    fun prepareImportDir(): File = dir.apply { mkdirs() }

    private fun ingestImage(uri: Uri, name: String): Ingest {
        val bitmap: Bitmap = context.contentResolver.openInputStream(uri)?.use { input ->
            BitmapFactory.decodeStream(input)
        } ?: return Ingest.Failed("图片解码失败")
        try {
            // 统一转 JPEG 落盘（VisionPayload 口径：长边 1024/质量 80，超限退 768/60）
            val bytes = VisionPayload.encodeJpegBytes(bitmap)
            val ref = AttachmentRef(kind = AttachmentKind.IMAGE, fileName = name, mimeType = VisionPayload.MIME_JPEG)
            File(dir, "${ref.id}.jpg").writeBytes(bytes)
            return Ingest.Accepted(ref)
        } catch (e: Exception) {
            Log.w(TAG, "图片附件落盘失败", e)
            return Ingest.Failed("图片保存失败")
        } finally {
            bitmap.recycle()
        }
    }

    private fun ingestText(uri: Uri, name: String, mime: String?): Ingest {
        val text = try {
            context.contentResolver.openInputStream(uri)?.use { input ->
                // 读入封顶：防把几十 MB 的"文本"整读进内存（截断口径见 MAX_TEXT_CHARS）
                val buffer = ByteArray(TEXT_READ_CAP_BYTES)
                var size = 0
                while (size < buffer.size) {
                    val n = input.read(buffer, size, buffer.size - size)
                    if (n < 0) break
                    size += n
                }
                String(buffer, 0, size, Charsets.UTF_8)
            } ?: return Ingest.Failed("文件读取失败")
        } catch (e: Exception) {
            Log.w(TAG, "文本附件读取失败", e)
            return Ingest.Failed("文件读取失败")
        }
        val truncated = text.length > MAX_TEXT_CHARS
        val kept = if (truncated) text.take(MAX_TEXT_CHARS) else text
        val ref = AttachmentRef(
            kind = AttachmentKind.TEXT_DOC,
            fileName = name,
            mimeType = mime ?: "text/plain",
            truncated = truncated,
        )
        File(dir, "${ref.id}.${safeExtension(name)}").writeText(kept, Charsets.UTF_8)
        return Ingest.Accepted(ref)
    }

    /** content URI 的展示名（SAF 元数据），拿不到退回路径末段。 */
    private fun displayName(uri: Uri): String? {
        val fromMetadata = runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst() && !c.isNull(0)) c.getString(0) else null
            }
        }.getOrNull()
        return fromMetadata ?: uri.lastPathSegment?.substringAfterLast('/')
    }

    private fun resolveMime(uri: Uri, name: String): String? =
        context.contentResolver.getType(uri) ?: guessMimeFromExtension(name)

    companion object {
        private const val TAG = "AttachmentStore"

        /** 备份导出/导入共用的目录名（ATTACHMENTS 类别的磁盘事实源）。 */
        const val CHAT_ATTACHMENTS_DIR = "chat_attachments"

        /** 文本附件进消息的上限（人裁 32 KB；超出截断并在消息里注明）。 */
        const val MAX_TEXT_CHARS = 32_000

        /** 读入封顶（截断上限的 2 字节/字符余量再多一点，防超大文件整读）。 */
        private const val TEXT_READ_CAP_BYTES = 64_000

        /**
         * MIME → 种类。白名单：image 系直接收；text 系 + json/markdown 收。
         * PDF 等需解析库的格式首批不做（null = 拒）。
         */
        fun kindOf(mime: String?): AttachmentKind? = when {
            mime == null -> null
            mime.startsWith("image/") -> AttachmentKind.IMAGE
            mime.startsWith("text/") -> AttachmentKind.TEXT_DOC
            mime in setOf(
                "application/json", "application/markdown", "application/x-markdown",
                "application/x-ndjson", "application/xml", "application/sql",
            ) -> AttachmentKind.TEXT_DOC
            else -> null
        }

        /** contentResolver.getType 给不出时按扩展名猜（SAF 对部分文件类型会返 null）。 */
        fun guessMimeFromExtension(name: String): String? {
            val ext = name.substringAfterLast('.', "").lowercase()
            return when (ext) {
                "png", "jpg", "jpeg", "webp", "gif", "bmp" -> "image/$ext"
                "txt", "md", "markdown", "csv", "log", "yaml", "yml", "html", "xml", "sql", "json" ->
                    if (ext == "json") "application/json" else "text/plain"
                else -> null
            }
        }

        /** 落盘文件名的扩展名：只留 [a-z0-9]、最多 8 位，防路径注入与怪名。 */
        private fun safeExtension(name: String): String =
            name.substringAfterLast('.', "").lowercase().filter { it in 'a'..'z' || it in '0'..'9' }
                .take(8)
                .ifEmpty { "txt" }

        /**
         * UI 侧静态解析：附件落盘绝对路径（气泡缩略解码用，不必持有 store 实例）。
         * 文件已不在返回 null，由气泡回落文件名占位。
         */
        fun resolvePath(context: android.content.Context, ref: AttachmentRef): String? {
            val d = File(context.filesDir, CHAT_ATTACHMENTS_DIR)
            return d.listFiles { f -> f.name.startsWith("${ref.id}.") }?.firstOrNull()?.absolutePath
        }
    }

    /** 落盘文件：<id>.<ext>——ext 可能来自原文件名，所以按 `<id>.` 前缀找。 */
    private fun fileFor(id: String): File? =
        dir.listFiles { f -> f.name.startsWith("$id.") }?.firstOrNull()
}
