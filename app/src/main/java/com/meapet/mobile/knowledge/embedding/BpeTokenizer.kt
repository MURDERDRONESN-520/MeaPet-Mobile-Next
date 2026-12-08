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

package com.meapet.mobile.knowledge.embedding

import java.text.Normalizer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * Qwen3 `tokenizer.json`（HF tokenizers 格式）的**纯 Kotlin 编码器**——dlc-path 反证第 1 行的主体。
 *
 * 管线五步，与 HF `encode` 对拍（BpeTokenizerTest 用离线 HF 算好的 ids 钉死）：
 * ① NFC 归一（Qwen3 normalizer=NFC，组合符并成预组合形，ids 才对得上）；
 * ② 预切分——正则**从 JSON 里读**（pre_tokenizer 的 Qwen2 形：数字逐位切、字母带单前缀、
 *   缩写排除），不硬编码，换词表重导出时跟着包走；
 * ③ byte-level 字节映射（GPT-2 bytes_to_unicode 表：每个 UTF-8 字节映到一个"可打印"字符）；
 * ④ BPE 合并（merges 按 rank，每轮并掉全词中 rank 最小的相邻对）；
 * ⑤ 词表映射 + 模板补 EOS（Qwen3-Embedding 模板在尾部补 id 151643——探针已验它是
 *   末 token 池化的锚，缺它整个向量就错了）。
 *
 * 为什么自建不引库：SmolVLM 侧只有解码（SmolVlmTextDecoder，提示词 id 离线硬编码），
 * BPE 编码是净新增；DJL tokenizers JNI 要按 ABI 背 .so，这段算法约两百行。
 * added_tokens（26 个特殊/工具 token）不参与正文编码：日记事件与查询不含它们；
 * 切分用 findAll 加**间隙兜底**——间隙段也进 BPE，正则万一不覆盖整串也不静默丢字。
 */
class BpeTokenizer private constructor(
    private val vocab: Map<String, Int>,
    private val mergeRanks: Map<String, Int>,
    private val splitRegex: Regex,
    private val eosId: Int,
) {

    fun encode(text: String): List<Int> {
        val normalized = Normalizer.normalize(text, Normalizer.Form.NFC)
        val out = ArrayList<Int>(normalized.length / 2 + 2)
        var last = 0
        for (m in splitRegex.findAll(normalized)) {
            if (m.range.first > last) bpeInto(normalized.substring(last, m.range.first), out)
            bpeInto(m.value, out)
            last = m.range.last + 1
        }
        if (last < normalized.length) bpeInto(normalized.substring(last), out)
        out.add(eosId)
        return out
    }

    /** 一个预切分段 → byte-level → BPE 合并 → ids，追加进 [out]。 */
    private fun bpeInto(word: String, out: MutableList<Int>) {
        if (word.isEmpty()) return
        var symbols = ArrayList<String>(word.length)
        var i = 0
        while (i < word.length) {
            val cp = word.codePointAt(i)
            // 按**码点**转 UTF-8 字节再逐字节映射——按 UTF-16 char 迭代会把代理对拆碎（emoji 之类）
            for (b in String(Character.toChars(cp)).toByteArray(Charsets.UTF_8)) {
                symbols.add(BYTE_TO_CHAR[b.toInt() and 0xFF].toString())
            }
            i += Character.charCount(cp)
        }

        while (symbols.size >= 2) {
            var bestRank = Int.MAX_VALUE
            var bestIdx = -1
            for (j in 0 until symbols.size - 1) {
                val rank = mergeRanks[symbols[j] + MERGE_SEP + symbols[j + 1]]
                if (rank != null && rank < bestRank) {
                    bestRank = rank
                    bestIdx = j
                }
            }
            if (bestIdx < 0) break
            val left = symbols[bestIdx]
            val right = symbols[bestIdx + 1]
            val merged = ArrayList<String>(symbols.size)
            var k = 0
            while (k < symbols.size) {
                if (k < symbols.size - 1 && symbols[k] == left && symbols[k + 1] == right) {
                    merged.add(left + right)
                    k += 2
                } else {
                    merged.add(symbols[k])
                    k++
                }
            }
            symbols = merged
        }

        for (sym in symbols) {
            val id = vocab[sym]
            if (id != null) {
                out.add(id)
            } else {
                // 合并产物不在词表：退回单字符（全部 256 个 byte-level 字符必在词表）
                for (ch in sym) {
                    out.add(
                        vocab[ch.toString()]
                            ?: throw IllegalStateException("token 不在词表：U+${ch.code.toString(16)}"),
                    )
                }
            }
        }
    }

    companion object {
        /**
         * merges 键的分隔符：NUL（U+0000）。byte-level 词表键只含可见/映射字符，
         * NUL 不会出现在任何 token 里，做拼接键安全。
         * 刻意用 Char(0) 运行时构造：源码里不写 NUL 的转义字面量，
         * 那个写法在生成链路里会被解码成真 NUL 字节、把源文件变二进制。
         */
        private val MERGE_SEP: String = Char(0).toString()

        private val BYTE_TO_CHAR: Array<Char> = run {
            // GPT-2 bytes_to_unicode：可打印三段恒等映射，其余按字节序升到 U+100 起
            val table = arrayOfNulls<Char>(256)
            var extra = 0
            for (b in 0..255) {
                table[b] = (if (b in 33..126 || b in 161..172 || b in 174..255) b else 256 + extra++).toChar()
            }
            @Suppress("UNCHECKED_CAST")
            table as Array<Char>
        }

        fun fromJson(tokenizerJson: ByteArray): BpeTokenizer {
            val root = Json { ignoreUnknownKeys = true }
                .parseToJsonElement(String(tokenizerJson, Charsets.UTF_8))
                .jsonObject

            val model = root.getValue("model").jsonObject
            val vocab = HashMap<String, Int>(model.getValue("vocab").jsonObject.size * 2)
            model.getValue("vocab").jsonObject.forEach { (token, id) -> vocab[token] = id.jsonPrimitive.int }

            val mergeRanks = HashMap<String, Int>(16_000)
            model.getValue("merges").jsonArray.forEachIndexed { rank, entry ->
                val pair = when (entry) {
                    is JsonArray -> listOf(entry[0].jsonPrimitive.content, entry[1].jsonPrimitive.content)
                    is JsonPrimitive -> entry.content.split(" ")
                    else -> error("merges 条目形状不认识：$entry")
                }
                mergeRanks[pair[0] + MERGE_SEP + pair[1]] = rank
            }

            val pattern = findValueByKey(root["pre_tokenizer"], "Regex")
                ?.jsonPrimitive?.content
                ?: error("tokenizer.json pre_tokenizer 里没有 Regex 预切分")
            val eosId = findValueByKey(root["post_processor"], "special_tokens")
                ?.jsonObject?.entries?.firstOrNull()?.value?.jsonObject
                ?.get("ids")?.jsonArray?.firstOrNull()?.jsonPrimitive?.int
                ?: error("tokenizer.json post_processor 里没有模板补尾的特殊 token")

            return BpeTokenizer(vocab, mergeRanks, Regex(pattern), eosId)
        }

        /** 在 JSON 子树里找第一个带 [key] 的对象并返回其值（pre_tokenizer/post_processor 形状不锁死）。 */
        private fun findValueByKey(element: JsonElement?, key: String): JsonElement? = when (element) {
            is JsonObject -> element[key]
                ?: element.values.firstNotNullOfOrNull { findValueByKey(it, key) }
            is JsonArray -> element.firstNotNullOfOrNull { findValueByKey(it, key) }
            else -> null
        }
    }
}
