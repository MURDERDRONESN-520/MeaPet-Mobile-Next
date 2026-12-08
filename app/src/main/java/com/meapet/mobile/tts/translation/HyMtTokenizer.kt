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

package com.meapet.mobile.tts.translation

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.int
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.JsonElement
import java.text.Normalizer

/**
 * Hy-MT3 `tokenizer.json`（HF tokenizers 格式）的**纯 Kotlin 编解码器**。
 *
 * 管线（与 Python tokenizers 对拍，PC 验证工具 ~/rust/hymt3-onnx 钉死 token id）：
 * ① NFC 归一；② pre_tokenizer 的 3 段 Split（数字 1-3 / 中日韩文字 / 复杂正则）依次
 * Isolated 切分，正则**从 JSON 读**不硬编码；③ ByteLevel（GPT-2 bytes_to_unicode，
 * add_prefix_space=false）；④ BPE merges 按 rank 合并；⑤ added_tokens（818 个 special）优先匹配。
 * decode 反向：id → token → ByteLevel 反转 → UTF-8 拼接，special token 原样输出（清洗层剥残片）。
 *
 * 不引库（BpeTokenizer 同款纪律）：DJL tokenizers JNI 要按 ABI 背 .so，这里约两百行纯 Kotlin。
 */
class HyMtTokenizer private constructor(
    private val vocab: Map<String, Int>,
    private val idToToken: Map<Int, String>,
    private val mergeRanks: Map<String, Int>,
    private val splitPatterns: List<Regex>,
    private val addedTokens: Map<String, Int>,
) {
    companion object {
        private const val MERGE_SEP = " "  // HF merges 里两 token 以空格分隔

        fun fromJson(jsonBytes: ByteArray): HyMtTokenizer {
            val root = Json.parseToJsonElement(String(jsonBytes, Charsets.UTF_8)).jsonObject
            val model = root["model"]!!.jsonObject
            val vocabObj = model["vocab"]!!.jsonObject
            val vocab: Map<String, Int> = vocabObj.entries.associate { (k, v) -> k to v.jsonPrimitive.int }
            val idToToken = vocab.entries.associate { (k, v) -> v to k }
            val merges: List<Pair<String, String>> = model["merges"]!!.jsonArray.map { pair ->
                val arr = pair.jsonArray
                arr[0].jsonPrimitive.content to arr[1].jsonPrimitive.content
            }
            val mergeRanks = merges.mapIndexed { idx, pair ->
                "${pair.first}$MERGE_SEP${pair.second}" to idx
            }.toMap()

            // pre_tokenizer：Sequence → 各 Split 的 Regex（ByteLevel 不算 Split）
            val patterns = ArrayList<Regex>()
            val pre = root["pre_tokenizer"]?.jsonObject
            val list = pre?.get("pretokenizers")?.jsonArray ?: pre?.let { jsonArrayOf(it) }
            list?.forEach { el ->
                val obj = el.jsonObject
                if (obj["type"]?.jsonPrimitive?.content == "Split") {
                    val regex = obj["pattern"]?.jsonObject?.get("Regex")?.jsonPrimitive?.content
                    if (regex != null) patterns.add(Regex(regex))
                }
            }

            val added: Map<String, Int> = (root["added_tokens"]?.jsonArray ?: JsonArray(emptyList())).map { el ->
                val o = el.jsonObject
                o["content"]!!.jsonPrimitive.content to o["id"]!!.jsonPrimitive.int
            }.toMap()

            return HyMtTokenizer(vocab, idToToken, mergeRanks, patterns, added)
        }

        private fun jsonArrayOf(obj: JsonObject): JsonArray = JsonArray(listOf(kotlinx.serialization.json.JsonPrimitive(obj.toString())))

        // GPT-2 bytes_to_unicode：0-255 byte → 可打印字符
        private val BYTE_TO_CHAR: CharArray = buildByteToChar()
        private val CHAR_TO_BYTE: Map<Char, Int> = BYTE_TO_CHAR.mapIndexed { i, c -> c to i }.toMap()

        private fun buildByteToChar(): CharArray {
            val bs = (33..126) + (161..172) + (174..255)
            val out = CharArray(256)
            var n = 0
            for (b in bs) { out[b] = b.toChar(); n++ }
            var extra = 256
            for (b in 0..255) {
                if (out[b] == '\u0000') { out[b] = extra.toChar(); extra++ }
            }
            return out
        }
    }

    /** 编码：返回 token id 序列（不含 BOS/USER/ASSISTANT——由 buildPrompt 拼）。 */
    fun encode(text: String): List<Int> {
        val normalized = Normalizer.normalize(text, Normalizer.Form.NFC)
        val out = ArrayList<Int>(normalized.length / 2 + 2)
        // added_tokens 优先：若整串是某个 special token，直接出 id（坑 #1 场景）
        addedTokens[normalized]?.let { return listOf(it) }

        // 3 段 Split 依次 Isolated：每段在前一段结果上继续切
        var segments = listOf(normalized)
        for (pattern in splitPatterns) {
            val next = ArrayList<String>()
            for (seg in segments) {
                var last = 0
                for (m in pattern.findAll(seg)) {
                    if (m.range.first > last) next.add(seg.substring(last, m.range.first))
                    next.add(m.value)
                    last = m.range.last + 1
                }
                if (last < seg.length) next.add(seg.substring(last))
            }
            segments = next
        }
        for (seg in segments) bpeInto(seg, out)
        return out
    }

    private fun bpeInto(word: String, out: MutableList<Int>) {
        if (word.isEmpty()) return
        var symbols = ArrayList<String>(word.length)
        var i = 0
        while (i < word.length) {
            val cp = word.codePointAt(i)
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
                if (rank != null && rank < bestRank) { bestRank = rank; bestIdx = j }
            }
            if (bestIdx < 0) break
            val left = symbols[bestIdx]; val right = symbols[bestIdx + 1]
            val merged = ArrayList<String>(symbols.size)
            var k = 0
            while (k < symbols.size) {
                if (k < symbols.size - 1 && symbols[k] == left && symbols[k + 1] == right) {
                    merged.add(left + right); k += 2
                } else { merged.add(symbols[k]); k++ }
            }
            symbols = merged
        }
        for (sym in symbols) {
            val id = vocab[sym]
            if (id != null) out.add(id)
            else for (ch in sym) vocab[ch.toString()]?.let { out.add(it) }
        }
    }

    /** 解码：token id 序列 → 文本。special token 原样输出，ByteLevel token 反转成 UTF-8。 */
    fun decode(ids: List<Int>): String {
        val sb = StringBuilder()
        val bytes = ArrayList<Byte>()
        fun flushBytes() {
            if (bytes.isEmpty()) return
            sb.append(String(bytes.toByteArray(), Charsets.UTF_8))
            bytes.clear()
        }
        for (id in ids) {
            val tok = idToToken[id] ?: continue
            if (addedTokens.containsKey(tok)) { flushBytes(); sb.append(tok); continue }
            for (ch in tok) {
                val b = CHAR_TO_BYTE[ch]
                if (b != null) bytes.add(b.toByte()) else { flushBytes(); sb.append(ch) }
            }
        }
        flushBytes()
        return sb.toString()
    }

    fun tokenToId(token: String): Int? = addedTokens[token] ?: vocab[token]

    fun buildPrompt(userIds: List<Int>): List<Int> {
        val bos = tokenToId("<｜hy_begin▁of▁sentence｜>") ?: 120000
        val usr = tokenToId("<｜hy_User｜>") ?: 120006
        val ast = tokenToId("<｜hy_Assistant｜>") ?: 120007
        return listOf(bos, usr) + userIds + listOf(ast)
    }

    fun isEos(id: Int): Boolean {
        val t = idToToken[id] ?: return false
        // 坑 #2：显式比对 EOS token id（120020/120021），不靠 decoder 的 eog
        return id == 120020 || id == 120021 || t.contains("end▁of▁sentence")
    }
}
