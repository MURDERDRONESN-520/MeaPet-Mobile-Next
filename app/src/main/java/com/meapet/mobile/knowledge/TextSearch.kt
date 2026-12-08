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

import kotlin.math.ln

/**
 * 通用文本检索（从 [DiarySearch] 抽出，词项切分 + OR + IDF 加权，纯函数）。
 *
 * 与日记检索同算法：查询切成词项（CJK 用重叠 bigram），逐词独立匹配、命中任一即返回、
 * 稀有词权重高。调用方给"id + 可搜文本"，拿回命中的 id 与分数——不绑任何具体数据类型，
 * 故日记 [DiarySearch] 与 notes-todo 的记事搜索都能复用（共用一套召回质量）。
 */
object TextSearch {

    /** 一条命中。 */
    data class Hit(val id: String, val index: Int, val score: Double, val matchedTerms: List<String>)

    internal fun tokenize(query: String): List<String> {
        val segments = query.lowercase().split(Regex("[\\s,，。.!！?？/、;；:：]+")).filter { it.isNotBlank() }
        val out = mutableListOf<String>()
        for (seg in segments) {
            val chars = seg.toList()
            if (chars.size >= 2 && chars.all { isCjk(it) }) {
                for (i in 0 until chars.size - 1) out += "${chars[i]}${chars[i + 1]}"
            } else {
                out += seg
            }
        }
        return out.distinct()
    }

    private fun isCjk(c: Char): Boolean =
        c in '\u4e00'..'\u9fff' || c in '\u3400'..'\u4dbf' || c in '\u3040'..'\u30ff'

    /**
     * @param documents 待搜文档（id 唯一，text 为可搜文本，调用方已 lowercase 或未均可，内部统一 lowercase）
     * @param query 查询词
     * @param extraGate 可选的额外门控（如日记空日只允许日期精确命中）；true=允许该条参与结果
     */
    fun search(
        documents: List<Pair<String, String>>,
        query: String,
        extraGate: (index: Int, hits: List<String>) -> Boolean = { _, _ -> true },
    ): List<Hit> {
        val terms = tokenize(query)
        if (terms.isEmpty()) return emptyList()
        val texts = documents.map { it.second.lowercase() }
        val n = documents.size.coerceAtLeast(1)
        val idf = terms.associateWith { term ->
            val df = texts.count { term in it }.coerceAtLeast(1)
            ln(1.0 + (n - df + 0.5) / (df + 0.5))
        }
        return documents.mapIndexedNotNull { index, doc ->
            val text = texts[index]
            val hits = terms.filter { it in text }
            if (hits.isEmpty() || !extraGate(index, hits)) return@mapIndexedNotNull null
            val score = hits.sumOf { idf[it] ?: 0.0 } + hits.size * 0.1
            Hit(doc.first, index, score, hits)
        }.sortedByDescending { it.score }
    }
}
