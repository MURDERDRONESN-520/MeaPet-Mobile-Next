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

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OnnxJavaType
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.util.Log
import java.nio.LongBuffer
import java.nio.ShortBuffer

/**
 * Hy-MT3 q4f16 ONNX 翻译引擎（基础 onnxruntime，零新依赖）。
 *
 * 移植自 PC 验证工具 ~/rust/hymt3-onnx 的手写 KV-cache 循环（逐 token id 与 Python genai 一致）。
 * 坑经验（hymt-tran + PC 实测）：
 * - 65 个输出顺序 = logits + 32 个 present.key + 32 个 present.value（按层连续！不是交替）
 * - past/present KV = [1, 4, past_len, 128] float16（4 kv heads，128 head_dim）
 * - 显式 EOS token id（120020/120021）停 + 剥 `<|hy_` 残片
 * - 上下文 ≤2048（KV cache 内存），超时看门狗
 *
 * 线程：Entrance 由调用方保证（Engine 建/释在同一线程，native use-after-free 教训）。
 */
class TranslationEngine(
    private val modelManager: TranslationModelManager,
) : AutoCloseable {
    private val env: OrtEnvironment = OrtEnvironment.getEnvironment()

    companion object {
        private const val TAG = "TranslationEngine"
        const val N_LAYERS = 32
        const val KV_HEADS = 4
        const val HEAD_DIM = 128
        const val VOCAB = 120818
        const val MAX_CTX = 2048
        const val MAX_NEW = 128
    }

    private val session: OrtSession = env.createSession(
        modelManager.modelFile(TranslationModelManager.MODEL_GRAPH).absolutePath,
        OrtSession.SessionOptions().apply { setIntraOpNumThreads(2) },
    )
    private val tokenizer: HyMtTokenizer = HyMtTokenizer.fromJson(
        modelManager.modelFile(TranslationModelManager.TOKENIZER).readBytes(),
    )

    /** 单步结果：logits 最后一行（float）+ 更新后的 K/V（float16 位）。 */
    private data class Step(val logits: FloatArray, val pk: Array<ShortArray>, val pv: Array<ShortArray>)

    /** 跑一步：inputIds 长度 = prompt（首遍）或 1（后续）；pastK/pastV 每层 [1,4,len,128] 的 half 位。 */
    private fun step(inputIds: LongArray, pk: Array<ShortArray>, pv: Array<ShortArray>): Step {
        val seq = inputIds.size
        val pastLen = if (pk.isNotEmpty()) pk[0].size / (KV_HEADS * HEAD_DIM) else 0
        val total = pastLen + seq

        val inputs = LinkedHashMap<String, OnnxTensor>()
        fun i64(name: String, data: LongArray, vararg shape: Long) {
            inputs[name] = OnnxTensor.createTensor(env, LongBuffer.wrap(data), shape)
        }
        fun f16(name: String, data: ShortArray, vararg shape: Long) {
            // ShortBuffer 默认按 int16 识别，须显式指定 FLOAT16（真机 ORT_INVALID_ARGUMENT 踩坑）
            inputs[name] = OnnxTensor.createTensor(env, ShortBuffer.wrap(data), shape, OnnxJavaType.FLOAT16)
        }
        i64("input_ids", inputIds, 1L, seq.toLong())
        i64("attention_mask", LongArray(total) { 1L }, 1L, total.toLong())
        i64("position_ids", LongArray(seq) { (pastLen + it).toLong() }, 1L, seq.toLong())
        for (l in 0 until N_LAYERS) {
            f16("past_key_values.$l.key", pk[l], 1L, KV_HEADS.toLong(), pastLen.toLong(), HEAD_DIM.toLong())
            f16("past_key_values.$l.value", pv[l], 1L, KV_HEADS.toLong(), pastLen.toLong(), HEAD_DIM.toLong())
        }

        val result = session.run(inputs)
        inputs.values.forEach { it.close() }
        result.use { res ->
            // 输出 0 = logits [1, seq, VOCAB]（float16 位）→ 取最后一行转 float
            val logitsTensor = (res.get(0) ?: throw IllegalStateException("logits 输出缺失")) as OnnxTensor
            val lb = logitsTensor.shortBuffer
            lb.rewind()
            val offset = (seq - 1) * VOCAB
            val logits = FloatArray(VOCAB) { Half.fromHalf(lb.get(offset + it)) }

            // 输出 1..32 = present.key（按层连续），输出 33..64 = present.value
            val nk = Array(N_LAYERS) { l ->
                val t = (res.get(1 + l) ?: throw IllegalStateException("present key $l 缺失")) as OnnxTensor
                val b = t.shortBuffer; b.rewind()
                ShortArray(KV_HEADS * total * HEAD_DIM).also { b.get(it) }
            }
            val nv = Array(N_LAYERS) { l ->
                val t = (res.get(1 + N_LAYERS + l) ?: throw IllegalStateException("present value $l 缺失")) as OnnxTensor
                val b = t.shortBuffer; b.rewind()
                ShortArray(KV_HEADS * total * HEAD_DIM).also { b.get(it) }
            }
            return Step(logits, nk, nv)
        }
    }

    /** 翻译：返回译文文本（已剥残片）。 */
    fun translate(source: String, targetLang: String = "English"): String {
        // 照 FA MtPrompt 官方句式：英文指令 + enName（官方全名）+ 空行 + 原文。
        // 长输入坍缩是 Hy-MT3 的已知弱点——调用方应逐框短段喂，这里只负责单段翻译。
        val userMessage = TranslationLang.userMessage(targetLang, source)
        val userIds = tokenizer.encode(userMessage)
        val ids = tokenizer.buildPrompt(userIds).map { it.toLong() }.toLongArray()
        if (ids.size > MAX_CTX) throw IllegalArgumentException("输入超长 ${ids.size} > $MAX_CTX")

        val layerBytes = KV_HEADS * HEAD_DIM
        var pk = Array(N_LAYERS) { ShortArray(0) }
        var pv = Array(N_LAYERS) { ShortArray(0) }

        var s = step(ids, pk, pv)
        pk = s.pk; pv = s.pv
        var token = argmax(s.logits)

        val outIds = ArrayList<Int>()
        val deadline = System.currentTimeMillis() + 60_000L
        while (outIds.size < MAX_NEW && ids.size + outIds.size < MAX_CTX) {
            if (System.currentTimeMillis() > deadline) { Log.w(TAG, "生成超时"); break }
            if (tokenizer.isEos(token)) break                 // 坑 #2：显式 token id 停
            outIds.add(token)
            s = step(longArrayOf(token.toLong()), pk, pv)
            pk = s.pk; pv = s.pv
            token = argmax(s.logits)
        }
        // 坑：BPE 子词跨字节边界，必须一次性 decode
        return tokenizer.decode(outIds).replace("<|hy_", "").trim()
    }

    private fun argmax(logits: FloatArray): Int {
        var best = 0; var bestV = Float.NEGATIVE_INFINITY
        for (i in logits.indices) if (logits[i] > bestV) { bestV = logits[i]; best = i }
        return best
    }

    override fun close() { session.close() }
}
