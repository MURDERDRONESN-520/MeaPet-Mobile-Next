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

package com.meapet.mobile.live2d

import org.json.JSONObject
import java.io.File

/**
 * 表情文件（exp3.json）识别。
 *
 * 两路来源，按名字去重，model3 声明优先：
 * 1. `model3.json` 的 `FileReferences.Expressions`：
 *    - 标准 Cubism 写法是数组：`[{"Name":"smile","File":"exp/smile.exp3.json"}]`；
 *    - 旧式 map 写法 `{"smile":[{"File":"..."}]}` 也兼容（本仓 [PetFormStore] 的引用改写
 *      一直按 map 处理，两种都得认得）。
 * 2. 目录递归扫描 `*.exp3.json`：实测不少模型（如《乐魂娘》）model3.json 根本没有
 *    Expressions 段，表情文件散在 `exp/` 子目录里 —— 名字取文件名去掉 `.exp3.json`。
 *
 * 这里只做纯文件/JSON 识别（无 Android 依赖，可单测）；读取内容并喂给 JNI 在
 * [com.meapet.mobile.live2d.core.PetRenderBackend] 里做。
 */
object PetExpressions {

    /** 表情文件扩展名（小写比较）。 */
    const val EXT = ".exp3.json"

    /** 单模型最多加载多少条表情（防异常包撑爆提示词/内存）。 */
    const val MAX_FILES = 64

    /** 单条 exp3.json 文本上限（正常文件几百字节，512KB 已极宽松）。 */
    const val MAX_FILE_BYTES = 512 * 1024

    /**
     * 从 model3.json 的 `FileReferences` 对象取声明的表情。
     * @return 按声明顺序的 (表情名 → 相对模型目录的路径)；坏项跳过。
     */
    fun fromRefs(refs: JSONObject): List<Pair<String, String>> {
        val expr = refs.opt("Expressions") ?: return emptyList()
        val out = LinkedHashMap<String, String>()
        when (expr) {
            is org.json.JSONArray -> {
                for (i in 0 until expr.length()) {
                    val item = expr.optJSONObject(i) ?: continue
                    val file = item.optString("File").takeIf { it.isNotBlank() } ?: continue
                    val name = item.optString("Name").takeIf { it.isNotBlank() }
                        ?: nameFromPath(file)
                    out.putIfAbsent(name, file)
                }
            }
            is JSONObject -> {
                for (key in expr.keys()) {
                    val arr = expr.optJSONArray(key) ?: continue
                    for (i in 0 until arr.length()) {
                        val item = arr.optJSONObject(i) ?: continue
                        val file = item.optString("File").takeIf { it.isNotBlank() } ?: continue
                        val name = item.optString("Name").takeIf { it.isNotBlank() } ?: key
                        out.putIfAbsent(name, file)
                    }
                }
            }
            else -> return emptyList()
        }
        return out.entries.map { it.key to it.value }
    }

    /** 从 model3.json 全文取声明的表情（[fromRefs] 的便捷包装）。 */
    fun fromModelJson(text: String): List<Pair<String, String>> {
        val refs = runCatching { JSONObject(text).optJSONObject("FileReferences") }.getOrNull()
            ?: return emptyList()
        return fromRefs(refs)
    }

    /**
     * 递归扫描 [dir] 里的 `*.exp3.json`。
     * @param prefix 相对路径前缀（去水印派生形象回源目录时传 `"../<源id>/"`）
     * @return (文件名去后缀 → prefix+相对路径)，按相对路径排序保证稳定
     */
    fun scanDir(dir: File, prefix: String = ""): List<Pair<String, String>> {
        if (!dir.isDirectory) return emptyList()
        val out = LinkedHashMap<String, String>()
        val files = runCatching {
            dir.walkTopDown()
                .filter { it.isFile && it.name.endsWith(EXT, ignoreCase = true) }
                .sortedBy { it.relativeTo(dir).path }
                .take(MAX_FILES * 2) // 扫描上限；真加载还会再截 MAX_FILES
                .toList()
        }.getOrDefault(emptyList())
        for (f in files) {
            val rel = f.relativeTo(dir).path.replace(File.separatorChar, '/')
            val name = nameFromPath(f.name)
            if (name.isNotBlank()) out.putIfAbsent(name, prefix + rel)
        }
        return out.entries.map { it.key to it.value }
    }

    /**
     * 汇总某模型全部表情：model3 声明优先 + 目录扫描，按原名去重。
     *
     * 去水印派生形象目录只有差异文件——散装 exp3 留在源目录，照 meta.json 的 derivedFrom
     * 回源目录合并扫（前缀 `../<源id>/`）。model3 声明那路已由 PetFormStore 改写成 `../源id/` 路径。
     *
     * 加载端（PetRenderBackend）与设置页表情列表共用这一份发现逻辑。
     *
     * @param modelDir 用户导入模型的绝对路径目录；内置模型（assets）传 null（只认声明）
     * @return 原名 → 相对模型目录的路径（保持发现顺序）
     */
    fun discover(modelDir: File?, refs: JSONObject): LinkedHashMap<String, String> {
        val found = LinkedHashMap<String, String>()
        for ((n, f) in fromRefs(refs)) found.putIfAbsent(n, f)
        if (modelDir != null && modelDir.isDirectory) {
            for ((n, f) in scanDir(modelDir)) found.putIfAbsent(n, f)
            val derivedFrom = runCatching {
                val meta = File(modelDir, "meta.json").takeIf { it.isFile }?.readText()
                    ?: return@runCatching null
                JSONObject(meta).optString("derivedFrom").takeIf { it.isNotBlank() }
            }.getOrNull()
            if (derivedFrom != null && !derivedFrom.contains('/') && derivedFrom != "..") {
                val srcDir = File(modelDir.parentFile, derivedFrom)
                if (srcDir.isDirectory) {
                    for ((n, f) in scanDir(srcDir, prefix = "../$derivedFrom/")) {
                        found.putIfAbsent(n, f)
                    }
                }
            }
        }
        return found
    }

    /**
     * 删除一条表情（**不可逆**，用户 2027-01 要求：设置页长按 → 删除）。
     *
     * 1) 删掉 exp3 文件本体（[rel] 相对 [modelDir]；派生形象的 `../源id/...` 路径会落到源目录，
     *    即源形象也一并失去该表情——与派生共享文件的事实一致）；
     * 2) 若 model3.json 的 `Expressions` 声明了这条（数组或 map 写法），把声明条目一并移除，
     *    不留悬空引用。
     *
     * 安全：目标文件 canonical 必须落在 [allowedRoot]（pet 根目录）内，越界一律拒绝。
     * @return true = 已删除（文件不存在且声明也不存在时返回 false）
     */
    fun deleteExpression(
        modelDir: File,
        modelJsonFile: File,
        original: String,
        rel: String,
        allowedRoot: File,
    ): Boolean {
        val target = runCatching { File(modelDir, rel).canonicalFile }.getOrNull() ?: return false
        val rootCanon = runCatching { allowedRoot.canonicalFile }.getOrNull() ?: return false
        val inside = target.path == rootCanon.path ||
            target.path.startsWith(rootCanon.path + File.separator)
        if (!inside) return false

        var removed = false
        if (target.exists()) {
            if (!target.delete()) return false
            removed = true
        }
        // model3.json 声明清理（只在真改到时才写盘）
        val rewritten = removeExpressionDeclaration(
            runCatching { modelJsonFile.takeIf { it.isFile }?.readText() }.getOrNull(),
            original,
        )
        if (rewritten != null) {
            val tmp = File(modelJsonFile.parentFile, modelJsonFile.name + ".tmp")
            runCatching { tmp.writeText(rewritten) }.getOrElse { return removed }
            if (!tmp.renameTo(modelJsonFile)) {
                modelJsonFile.delete()
                if (!tmp.renameTo(modelJsonFile)) {
                    tmp.delete()
                    return removed
                }
            }
            removed = true
        }
        return removed
    }

    /**
     * 从 model3.json 文本里移除名为 [original] 的 Expressions 声明。
     * @return 改写后的全文；没有可移除的条目 / 文本不可解析时返回 null
     */
    internal fun removeExpressionDeclaration(modelText: String?, original: String): String? {
        if (modelText.isNullOrBlank()) return null
        val root = runCatching { JSONObject(modelText) }.getOrNull() ?: return null
        val refs = root.optJSONObject("FileReferences") ?: return null
        var changed = false
        fun matches(item: JSONObject): Boolean {
            val name = item.optString("Name")
            if (name == original) return true
            val file = item.optString("File")
            return file.isNotBlank() && nameFromPath(file) == original
        }
        when (val expr = refs.opt("Expressions")) {
            is org.json.JSONArray -> {
                for (i in expr.length() - 1 downTo 0) {
                    val item = expr.optJSONObject(i) ?: continue
                    if (matches(item)) {
                        expr.remove(i)
                        changed = true
                    }
                }
                if (changed && expr.length() == 0) refs.remove("Expressions")
            }
            is JSONObject -> {
                for (key in expr.keys().asSequence().toList()) {
                    val arr = expr.optJSONArray(key) ?: continue
                    var groupChanged = false
                    for (i in arr.length() - 1 downTo 0) {
                        val item = arr.optJSONObject(i) ?: continue
                        if (matches(item) || (item.optString("Name").isBlank() && key == original)) {
                            arr.remove(i)
                            groupChanged = true
                            changed = true
                        }
                    }
                    if (groupChanged && arr.length() == 0) expr.remove(key)
                }
                if (changed && expr.length() == 0) refs.remove("Expressions")
            }
            else -> return null
        }
        return if (changed) root.toString() else null
    }

    /** 文件名/路径 → 表情名（去目录、去 `.exp3.json` 后缀）。 */
    fun nameFromPath(path: String): String {
        val base = path.substringAfterLast('/').substringAfterLast('\\')
        return if (base.endsWith(EXT, ignoreCase = true)) base.dropLast(EXT.length) else base
    }
}
