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

import java.io.File
import java.io.IOException
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * 聊天附件目录（`filesDir/chat_attachments` 下的全部落盘文件）与备份包之间的搬运
 * （attachment-input：人裁「附件随备份走」）。
 *
 * 备份格式是「一个类别只允许一个条目」，而附件是**多个文件**，所以整个目录先打成
 * 一个内嵌 zip 再进包（PET_FORM 先例）。文件名就是附件 id（`<id>.<ext>`），
 * 历史消息里的 `AttachmentRef.id` 靠它认回文件——包内不另存清单。
 *
 * 安全：解压走 zip-slip 拦截（拒绝绝对路径、`..`、空段），条目只允许直接落在目标根目录，
 * 落盘名再收窄一次（只留 [a-z0-9._-]），防包内怪名在本地目录里作乱。
 */
object AttachmentBundle {

    /**
     * 把 [attachmentsDir] 打成 [out]。
     * @return 是否写出（目录里没有附件文件时返回 false，这一类不进包）
     */
    fun build(attachmentsDir: File, out: File): Boolean {
        val files = attachmentsDir.listFiles { f -> f.isFile }?.toList().orEmpty()
        if (files.isEmpty()) return false
        out.parentFile?.mkdirs()
        ZipOutputStream(out.outputStream().buffered()).use { zip ->
            files.forEach { f ->
                zip.putNextEntry(ZipEntry("attachments/${f.name}"))
                f.inputStream().use { it.copyTo(zip) }
                zip.closeEntry()
            }
        }
        return true
    }

    /**
     * 把 bundle 解到 [attachmentsDir]（父目录由调用方保证存在）。整体失败即抛，由调用方回滚。
     */
    fun restore(bundle: File, attachmentsDir: File) {
        val root = attachmentsDir.canonicalFile
        if (!root.exists() && !root.mkdirs()) throw IOException("建附件目录失败")
        ZipInputStream(bundle.inputStream().buffered()).use { zis ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val e: ZipEntry = zis.nextEntry ?: break
                if (e.isDirectory) { zis.closeEntry(); continue }
                val name = e.name.replace('\\', '/')
                val parts = name.split('/')
                require(!name.startsWith("/") && parts.none { it == ".." || it.isEmpty() }) {
                    "非法条目：${e.name}"
                }
                // 只收 attachments/<file> 这一层（不嵌套）
                require(parts.size == 2 && parts[0] == "attachments") { "非法条目（不在 attachments/ 下）：${e.name}" }
                val leaf = sanitizeFileName(parts[1])
                val target = File(root, leaf)
                require(target.canonicalPath.startsWith(root.path + File.separator)) {
                    "非法条目（越界）：${e.name}"
                }
                target.outputStream().use { sink ->
                    while (true) {
                        val n = zis.read(buf)
                        if (n <= 0) break
                        sink.write(buf, 0, n)
                    }
                }
                zis.closeEntry()
            }
        }
    }

    /** 落盘名收窄：只留 [A-Za-z0-9._-]，防绝对段与控制字符；空名拒（附件名必带 id）。 */
    private fun sanitizeFileName(leaf: String): String {
        val cleaned = leaf.filter { it in 'A'..'Z' || it in 'a'..'z' || it in '0'..'9' || it == '.' || it == '_' || it == '-' }
        require(cleaned.isNotBlank() && cleaned != "." && cleaned != "..") { "非法附件名：$leaf" }
        return cleaned
    }
}
