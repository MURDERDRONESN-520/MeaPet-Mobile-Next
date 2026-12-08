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

package com.meapet.mobile.knowledge

/**
 * 搜索历史（diary-recent-search）：**查询词**气泡记录，绝非落盘搜索结果。
 *
 * 纯逻辑，无 Android 依赖，便于 JVM 反证。持久化载体见 settings/DiarySearchHistoryStore。
 * 语义对齐主流惯例（Apple HIG / Material / 电商 App）：
 * - 记录单元是 query 本身；重复词移到最前（最近使用），上限 [MAX_ITEMS]；
 * - 结果由调用方实时重算，历史里没有结果快照。
 */
object DiarySearchHistory {
    const val MAX_ITEMS = 10

    /** 分隔符取 NUL——用户输入（搜索词）不可能含它，避免 CSV 式拆分歧义。 */
    private const val SEP = '\u0000'

    /** 落盘形态：最近在前，NUL 分隔。空查询与空白不入库。 */
    fun encode(items: List<String>): String = items.joinToString(SEP.toString())

    /** 读回时去重、去空白、截断到上限，防历史被外部写坏。 */
    fun decode(raw: String?): List<String> {
        if (raw.isNullOrEmpty()) return emptyList()
        return raw.split(SEP)
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
            .take(MAX_ITEMS)
    }

    /** 记录一次查询：去空白、丢弃空词、重复词提到最前、保留上限。 */
    fun record(items: List<String>, query: String): List<String> {
        val q = query.trim()
        if (q.isEmpty()) return items
        return (listOf(q) + items.filter { it != q }).take(MAX_ITEMS)
    }

    /** 删除一条（气泡尾部的 ×）。 */
    fun remove(items: List<String>, query: String): List<String> = items - query
}
