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
 * 形象目录（`filesDir/pet` 下的全部内容）与备份包之间的搬运。
 *
 * 备份格式是「一个类别只允许一个条目」（见 [BackupInspector.BackupContents.perCategory]），
 * 而形象是**多套目录**，所以整个目录先打成**一个内嵌 zip** 再进包。
 *
 * 包内结构：`meta/selected.txt` 记导出时选中的形象键（`live2d:<id>` / `png:<id>`），
 * 其余是 `pet/<id>/...` 的原样拷贝（跳过 `.tmp-*` 半成品目录与 `.bak-*` 补完回滚残留）。
 *
 * 安全：解压一律走 zip-slip 拦截（拒绝绝对路径、`..`、空段），且只允许落在目标根内。
 */
object PetFormsBundle {
    /** 选中的形象键所在条目（包内相对路径）。 */
    const val SELECTED_ENTRY = "meta/selected.txt"

    /** [readSelected] 最多读这么多字节——那一格只是一个形象键。 */
    private const val SELECTED_READ_LIMIT = 8 * 1024

    /**
     * 把 [petRoot] 打成 [out]。
     * @return 是否写出（目录里没有任何已导入形象时返回 false）
     */
    fun build(petRoot: File, selected: String?, out: File): Boolean {
        val forms = petRoot.listFiles { f ->
            f.isDirectory && !f.name.startsWith(".tmp-") && !f.name.startsWith(".bak-") &&
                File(f, "meta.json").isFile
        }?.toList().orEmpty()
        if (forms.isEmpty()) return false

        out.parentFile?.mkdirs()
        ZipOutputStream(out.outputStream().buffered()).use { zip ->
            zip.putNextEntry(ZipEntry(SELECTED_ENTRY))
            zip.write((selected ?: "").toByteArray(Charsets.UTF_8))
            zip.closeEntry()

            forms.forEach { dir ->
                val base = dir.name
                dir.walkTopDown().forEach { f ->
                    if (!f.isFile) return@forEach
                    val rel = f.relativeTo(dir).path.replace(File.separatorChar, '/')
                    zip.putNextEntry(ZipEntry("pet/$base/$rel"))
                    f.inputStream().use { it.copyTo(zip) }
                    zip.closeEntry()
                }
            }
        }
        return true
    }

    /**
     * 读导出时选中的形象键；没有或为空则 null。
     *
     * 只读前 [SELECTED_READ_LIMIT] 字节：这一格装的是一个形象键（几十字节），
     * 而整包的体积校验已经按人裁撤掉了（2026-11-05），`readBytes()` 在这里就等于
     * "包方指多大我就往堆里读多大"。截断不是拒绝——超量本身说明这个条目不是我们的
     * 形象键，按"没记"处理，形象目录照常解出来，选中态由调用方的 exists() 兜。
     */
    fun readSelected(bundle: File): String? = runCatching {
        ZipInputStream(bundle.inputStream().buffered()).use { zis ->
            while (true) {
                val e = zis.nextEntry ?: break
                if (e.name == SELECTED_ENTRY) {
                    val buf = ByteArray(SELECTED_READ_LIMIT)
                    var read = 0
                    while (read < buf.size) {
                        val n = zis.read(buf, read, buf.size - read)
                        if (n < 0) break
                        read += n
                    }
                    return@use String(buf, 0, read, Charsets.UTF_8).trim().ifBlank { null }
                }
                zis.closeEntry()
            }
            null
        }
    }.getOrNull()

    /** 选中的键在恢复后的目录里是否真的存在（目录 + meta.json）。 */
    fun exists(petRoot: File, selectedKey: String): Boolean {
        val id = selectedKey.substringAfter(':', "")
        if (id.isBlank()) return false
        val dir = File(petRoot, id)
        return dir.isDirectory && File(dir, "meta.json").isFile
    }

    /**
     * 把 bundle 解到 [petRoot]（父目录已存在）。整体失败即抛，由调用方回滚。
     */
    fun restore(bundle: File, petRoot: File) {
        val root = petRoot.canonicalFile
        if (!root.exists() && !root.mkdirs()) throw IOException("建形象目录失败")
        ZipInputStream(bundle.inputStream().buffered()).use { zis ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val e: ZipEntry = zis.nextEntry ?: break
                if (e.isDirectory) { zis.closeEntry(); continue }
                if (e.name == SELECTED_ENTRY) { zis.closeEntry(); continue }
                val name = e.name.replace('\\', '/')
                val parts = name.split('/')
                require(!name.startsWith("/") && parts.none { it == ".." || it.isEmpty() }) {
                    "非法条目：${e.name}"
                }
                // 只收 pet/<id>/... 这一层
                require(parts.size >= 3 && parts[0] == "pet") { "非法条目（不在 pet/ 下）：${e.name}" }
                val rel = parts.drop(1).joinToString("/")
                val target = File(root, rel)
                require(target.canonicalPath.startsWith(root.path + File.separator)) {
                    "非法条目（越界）：${e.name}"
                }
                target.parentFile?.mkdirs()
                target.outputStream().use { out ->
                    while (true) {
                        val n = zis.read(buf)
                        if (n <= 0) break
                        out.write(buf, 0, n)
                    }
                }
                zis.closeEntry()
            }
        }
    }
}
