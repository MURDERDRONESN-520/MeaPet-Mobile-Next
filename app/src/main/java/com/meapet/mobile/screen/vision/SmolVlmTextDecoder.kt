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

package com.meapet.mobile.screen.vision

import android.util.Log
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * SmolVLM2 的词表 → 文本（**只做解码**）。
 *
 * 运行期不需要 BPE 编码：本地识图档的提示词是固定串，token id 已在开发期用 HF tokenizer
 * 离线算好并硬编码（见 [SmolVlmPrompt]）。解码则必须有词表，故从 `tokenizer.json` 读
 * `model.vocab` 与 `added_tokens`，再按 GPT-2 的 **byte-level** 规则把 token 还原成字节、UTF-8 拼回文本。
 */
class SmolVlmTextDecoder(tokenizerJson: ByteArray) {

    private val idToToken: Map<Int, String>
    private val byteDecoder: Map<Char, Byte>
    private val specialIds: Set<Int>

    init {
        val root = Json { ignoreUnknownKeys = true }.parseToJsonElement(String(tokenizerJson, Charsets.UTF_8)).jsonObject
        val vocab = HashMap<Int, String>(64 * 1024)
        root["model"]?.jsonObject?.get("vocab")?.jsonObject?.forEach { (token, id) ->
            vocab[id.jsonPrimitive.int] = token
        }
        val added = HashSet<Int>()
        root["added_tokens"]?.jsonArray?.forEach { t ->
            val o = t.jsonObject
            val id = o["id"]?.jsonPrimitive?.int ?: return@forEach
            val content = o["content"]?.jsonPrimitive?.contentOrNullSafe() ?: return@forEach
            vocab[id] = content
            if (o["special"]?.jsonPrimitive?.contentOrNullSafe() == "true") added.add(id)
        }
        idToToken = vocab
        specialIds = added
        byteDecoder = buildByteDecoder()
        Log.i(TAG, "词表就绪 ${idToToken.size} 项，特殊 token ${specialIds.size} 个")
    }

    /** 遇到这些 id 就停止解码（`<end_of_utterance>` / `<|im_end|>`）。 */
    fun isStop(id: Int): Boolean = id == STOP_END_OF_UTTERANCE || id == STOP_IM_END

    /** 把生成的 token 依次转成文本；特殊 token 丢弃，字节级 token 拼回 UTF-8。 */
    fun decode(ids: List<Int>): String {
        val bytes = ArrayList<Byte>(ids.size * 4)
        for (id in ids) {
            if (id in specialIds) continue
            val token = idToToken[id] ?: continue
            for (ch in token) {
                byteDecoder[ch]?.let { bytes.add(it) }
            }
        }
        return try {
            String(bytes.toByteArray(), Charsets.UTF_8).trim()
        } catch (e: Exception) {
            Log.w(TAG, "字节解码失败", e)
            ""
        }
    }

    private fun kotlinx.serialization.json.JsonPrimitive.contentOrNullSafe(): String? =
        runCatching { content }.getOrNull()

    companion object {
        private const val TAG = "SmolVlmDecoder"

        const val STOP_END_OF_UTTERANCE = 49279
        const val STOP_IM_END = 2

        /** GPT-2 byte↔unicode 映射的逆表（与 HF `bytes_to_unicode()` 一一对应）。 */
        private fun buildByteDecoder(): Map<Char, Byte> {
            val bs = ArrayList<Int>(256)
            bs += 33..126
            bs += 161..172
            bs += 174..255
            val cs = ArrayList<Int>(256)
            cs += bs
            var n = 0
            for (b in 0 until 256) {
                if (b !in bs) {
                    bs.add(b)
                    cs.add(256 + n)
                    n++
                }
            }
            return bs.indices.associate { i -> cs[i].toChar() to bs[i].toByte() }
        }
    }
}
