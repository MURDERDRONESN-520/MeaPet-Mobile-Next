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

import android.content.Context
import org.json.JSONObject
import java.io.File

/**
 * 表情改名的持久化（用户 2027-01：设置里可把表情改成 AI 好懂的名字）。
 *
 * 存储：`filesDir/pet_expression_aliases.json`，结构 `{ <模型键>: { <原名>: <显示名> } }`。
 * 模型键：用户导入形象 = 模型目录名（= 形象 id），内置 = [BUILTIN_KEY]。
 * 只存有改名的条目；改回原名即删除该条。
 *
 * 改名是「显示名」：提示词里的可用表情列表、主界面按钮列表、回复里的（/名称）都用显示名；
 * 触发时由 [com.meapet.mobile.live2d.core.PetRenderBackend] 映射回原名（JNI 按原名装载）。
 */
object PetExpressionAliases {

    /** 语料文件名（app filesDir 下）。 */
    const val FILE_NAME = "pet_expression_aliases.json"

    /** 内置模型的键（assets 里没有可写的模型目录）。 */
    const val BUILTIN_KEY = "builtin"

    /** 表情名长度上限（与 [com.meapet.mobile.chat.PetExpressionProtocol] 的标记正则 {1,32} 对齐）。 */
    const val MAX_NAME_LEN = 32

    /** 模型目录 → 改名键（用户导入 = 目录名；内置/assets = "builtin"）。 */
    fun modelKey(modelDir: String): String {
        val trimmed = modelDir.trimEnd('/')
        if (!trimmed.startsWith("/")) return BUILTIN_KEY
        return File(trimmed).name.ifBlank { BUILTIN_KEY }
    }

    /**
     * 改名是否合法：非空、≤ [MAX_NAME_LEN]、不含会破坏（/名称）标记的字符
     * （斜杠、圆括号全角/半角、换行）。
     */
    fun isValidName(raw: String): Boolean {
        val s = raw.trim()
        if (s.isEmpty() || s.length > MAX_NAME_LEN) return false
        return s.none {
            it == '/' || it == '(' || it == ')' || it == '（' || it == '）' ||
                it == '\n' || it == '\r' || it == '／'
        }
    }

    /** 显示名：有合法改名用改名，否则原名。 */
    fun displayName(alias: String?, original: String): String =
        alias?.trim()?.takeIf { it.isNotEmpty() } ?: original

    private fun file(context: Context): File = File(context.filesDir, FILE_NAME)

    /** 某模型的原名 → 显示名 改名表（只含改过名的条目）。 */
    @Synchronized
    fun aliasesFor(context: Context, modelKey: String): Map<String, String> {
        val root = runCatching { JSONObject(file(context).readText()) }.getOrNull() ?: return emptyMap()
        val m = root.optJSONObject(modelKey) ?: return emptyMap()
        val out = HashMap<String, String>()
        for (k in m.keys()) {
            val v = m.optString(k).trim()
            if (v.isNotEmpty()) out[k] = v
        }
        return out
    }

    /**
     * 设置/清除某条表情的显示名。alias 传 null、空白或与原名相同 = 恢复原名（删除条目）。
     * 写入走临时文件 + rename：写一半崩溃不会留下坏 JSON。
     */
    @Synchronized
    fun setAlias(context: Context, modelKey: String, original: String, alias: String?) {
        val f = file(context)
        val root = runCatching { JSONObject(f.readText()) }.getOrNull() ?: JSONObject()
        val existing = root.optJSONObject(modelKey)
        val m = existing ?: JSONObject().also { root.put(modelKey, it) }
        val clean = alias?.trim().orEmpty()
        if (clean.isEmpty() || clean == original) m.remove(original) else m.put(original, clean)
        if (m.length() == 0) root.remove(modelKey)
        val tmp = File(context.filesDir, "$FILE_NAME.tmp")
        tmp.writeText(root.toString())
        if (!tmp.renameTo(f)) {
            // 某些文件系统 rename 不能覆盖已存在文件：先删旧再 rename；再失败就把临时文件删掉
            f.delete()
            if (!tmp.renameTo(f)) {
                tmp.delete()
                throw java.io.IOException("写入表情改名文件失败")
            }
        }
    }
}
