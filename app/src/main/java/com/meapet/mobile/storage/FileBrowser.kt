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

package com.meapet.mobile.storage

import java.io.File

/**
 * 内置文件选择器的浏览核心（built-in-file-picker）。
 *
 * **抄的是 AOSP DocumentsUI 的交互语义**（Apache-2.0，见 NOTICE.md 的登记），不是搬它的代码——
 * DocumentsUI 是系统应用（`privileged: true` / `certificate: "platform"` / `sdk_version: system_current`），
 * 编译不进普通 APK，且它是 View 体系而本仓全 Compose。所以这里只把「浏览一个目录」这件事的
 * 判定规则定下来（纯函数、可 JVM 反证），渲染归 Compose 层。
 *
 * 对齐的语义（逐条在 DocumentsUI 里都有对应物）：
 * - 目录排在文件前，同组内按选定的排序维度（DocumentsUI 的 DirectoryListFragment 也是目录优先）；
 * - 默认不显示点开头的隐藏文件（DocumentsUI 的 `filterHiddenFiles` 默认 true）；
 * - 过滤按 MIME 组（对应 SAF 的 `OpenDocument(arrayOf(...))`——九个入口现用的那几组）；
 * - 不导航进 `Android/data`、`Android/obb`（`MANAGE_EXTERNAL_STORAGE` 自己也不给访问这两处，
 *   列出来只会得到一个点开就失败的目录，比不列更坏）。
 */
object FileBrowser {

    /** Android 11+ 连「所有文件访问权限」也不给访问的两处（列出来是给用户一个点不开的目录）。 */
    val OFF_LIMITS = listOf("Android/data", "Android/obb")

    data class Entry(val file: File, val isDirectory: Boolean, val size: Long, val lastModified: Long) {
        val name: String get() = file.name
    }

    enum class SortBy { NAME, SIZE, DATE }

    /**
     * MIME 组 → 允许的扩展名（小写、不含点）。返回 null = 不过滤（对应 SAF 的全通配）。
     *
     * 照九个入口现行传给 SAF 的那几组核出来（搜 `launch(arrayOf`）：
     * 备份包 / DLC / 语音包 = zip + octet-stream；形象 = image 族 + zip + octet-stream；
     * 头像 = image 族；聊天附件 = 全通配；导出侧是我们给文件名、不走选择器过滤。
     * octet-stream 在 SAF 里是「什么都收」的兜底，这里同理：出现它就不按扩展名卡。
     *
     * （注：这里刻意不写那个「星号斜杠星号」的字面形式——它含 `*` 紧跟 `/`，
     *  会把本块注释提前终止，编译器随后把整段当代码。同类坑见 pitfall。）
     */
    fun extensionsFor(mimeGroups: List<String>): Set<String>? {
        if (mimeGroups.isEmpty() || mimeGroups.contains("*/*") || mimeGroups.contains("application/octet-stream")) return null
        val out = mutableSetOf<String>()
        for (m in mimeGroups) {
            when {
                m == "application/zip" || m == "application/x-zip-compressed" -> out += "zip"
                m == "image/*" -> out += setOf("jpg", "jpeg", "png", "webp", "gif", "bmp")
                m == "application/json" -> out += "json"
                m == "text/*" -> out += setOf("txt", "md", "json", "csv", "log")
                m.endsWith("/*") -> return null // 没登记过的通配族：不猜，放行全部
                else -> out += m.substringAfterLast('/').lowercase()
            }
        }
        return out
    }

    /** 一个 File 能不能被这个 MIME 组选中（目录恒 true——目录是可导航的，不是候选项）。 */
    fun accepts(entry: Entry, extensions: Set<String>?): Boolean =
        entry.isDirectory || extensions == null ||
            entry.name.substringAfterLast('.', "").lowercase() in extensions

    /** 点开头的隐藏文件与越界目录一律不进清单（DocumentsUI 的 filterHiddenFiles 同口径）。 */
    fun hidden(name: String): Boolean = name.startsWith(".")

    /**
     * 列一个目录：目录在前、文件在后，组内按 [sortBy] 排；
     * 读不到（权限不够 / 目录被删）返回空表而不是抛——选择器对单目录失败的处理是「这个目录没有东西」。
     * 排序稳定：同维度同值再按名字，避免每次刷新顺序抖。
     */
    fun listDir(
        dir: File,
        mimeGroups: List<String>,
        sortBy: SortBy = SortBy.NAME,
        showHidden: Boolean = false,
    ): List<Entry> {
        val extensions = extensionsFor(mimeGroups)
        val raw: List<File> = runCatching { dir.listFiles()?.toList() }.getOrNull() ?: emptyList()
        val entries = raw
            .filter { showHidden || !hidden(it.name) }
            .filter { !isOffLimits(it) }
            .map { f ->
                Entry(
                    file = f,
                    isDirectory = f.isDirectory,
                    // 目录的 size 不是它的体量（那是块数），给 0：排序按大小时目录不参与比大小
                    size = if (f.isFile) runCatching { f.length() }.getOrDefault(0L) else 0L,
                    lastModified = runCatching { f.lastModified() }.getOrDefault(0L),
                )
            }
            .filter { accepts(it, extensions) }
        val byName = compareBy<Entry>({ it.name.lowercase() })
        val order = when (sortBy) {
            SortBy.NAME -> byName
            SortBy.SIZE -> compareByDescending<Entry> { it.size }.then(byName)
            SortBy.DATE -> compareByDescending<Entry> { it.lastModified }.then(byName)
        }
        return entries.sortedWith(compareByDescending<Entry> { it.isDirectory }.then(order))
    }

    /** 这个条目是不是「本权限也不给访问」的那两处（按路径尾段判）。 */
    private fun isOffLimits(candidate: File): Boolean =
        OFF_LIMITS.any { candidate.absolutePath.endsWith("/$it") }

    /**
     * 面包屑（DocumentsUI 的 NavigationViewManager）：把绝对路径拆成可点回去的段。
     * 首段是挂载根（`/storage/emulated/0` 这类），它不是一个「可点的文件夹名」，单独给根标签。
     */
    fun breadcrumbs(path: File, volumeRoot: File): List<String> {
        val root = volumeRoot.absolutePath.trimEnd('/')
        val rest = path.absolutePath.removePrefix(root).trim('/')
        val segments = if (rest.isEmpty()) emptyList() else rest.split('/')
        return listOf(root.substringAfterLast('/')) + segments
    }

    /**
     * 搜索框过滤（DocumentsUI 的搜索框同口径）：目录恒留——它是往回/往里走的手段，
     * 不是候选项；名字不匹配的只把文件滤掉。
     */
    fun filterQuery(entries: List<Entry>, query: String): List<Entry> {
        val q = query.trim().lowercase()
        if (q.isEmpty()) return entries
        return entries.filter { it.isDirectory || it.name.lowercase().contains(q) }
    }

    /**
     * 写侧（选目录 + 输入文件名）的落点计算。返回 null = 这个名字不能用，UI 不给保存按钮。
     *
     * 这里是我方代码第一次往公共目录写文件，所以把「名字里塞路径」挡死：
     * 带斜杠的输入只取最后一段（`../../x` 不能爬出所选目录），点开头的名字也挡掉
     * （选择器不该产隐藏文件）。扩展名缺了才补；已有但大小写不同**一律归成请求的那一种**——
     * 读侧过滤按小写扩展名判，留 `a.ZIP` 会产出一个「列出来却选不上」的文件。
     */
    fun saveTarget(dir: File, typedName: String, extension: String): File? {
        val raw = typedName.trim()
        if (raw.isEmpty()) return null
        val name = raw.substringAfterLast('/').substringAfterLast('\\')
        if (name.isEmpty() || name.startsWith(".") || name == "..") return null
        val ext = extension.trim().removePrefix(".")
        if (ext.isEmpty()) return File(dir, name)
        val stem = if (name.lowercase().endsWith(".${ext.lowercase()}")) name.dropLast(ext.length + 1) else name
        return File(dir, "$stem.$ext")
    }

    /** 返回上一级；已在挂载根时返回 null（不越过根往上钻）。 */
    fun parentOf(dir: File, volumeRoot: File): File? {
        val root = volumeRoot.absolutePath.trimEnd('/')
        val cur = dir.absolutePath.trimEnd('/')
        if (cur == root) return null
        val parent = dir.parentFile ?: return null
        // 不爬出挂载根：根之上（/storage/emulated）不是用户能浏览的地方
        return if (parent.absolutePath.trimEnd('/').length >= root.length && parent.absolutePath.startsWith(root)) parent else null
    }
}
