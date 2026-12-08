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

import ai.onnxruntime.OnnxJavaType
import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import ai.onnxruntime.TensorInfo
import android.util.Log
import java.nio.ByteBuffer
import java.nio.FloatBuffer
import java.nio.LongBuffer

/**
 * 语义嵌入引擎（Qwen3-Embedding-0.6B **int8** 单图，栈内 ONNX Runtime）——dense 腿的推理底座。
 *
 * 图形状（onnx-community 导出，generation 式带 KV cache）：
 * `input_ids`/`attention_mask`/`position_ids` [1,seq] int64 + 28 组空 `past_key_values`
 * [1,8,0,128]（首跑即满上下文，不做增量），输出只取 `last_hidden_state` [1,seq,1024] fp32——
 * 池化在图外做：取**末 token**（BpeTokenizer 编码时模板已补 EOS 151643，探针已验它是池化锚）
 * 的隐状态，L2 归一化。调用方拿到的是 1024 维单位向量，点积即 cosine。
 *
 * 读数底座照探针（rag-embedding-sidecar-probe，finished）：int8 峰 RSS 1070MB、
 * 34t 稳态 0.35–0.52s。**SessionOptions 不设线程数**——探针读数就是 ORT 默认（物理核数），
 * 显式设小会改变延迟特性、读数失去对拍基准；要调是装机轮之后的事。
 *
 * 失败一律返回 null，绝不抛：语义腿缺席时检索退化为字面路，不该让可选增强崩掉主流程。
 */
class EmbeddingEngine(
    private val modelManager: EmbeddingModelManager,
) : TextEmbedder {

    private val env: OrtEnvironment by lazy { OrtEnvironment.getEnvironment() }
    private val lock = Any()

    private var session: OrtSession? = null
    private var tokenizer: BpeTokenizer? = null

    private var kvKeys: List<String> = emptyList()
    private var kvType: OnnxJavaType = OnnxJavaType.FLOAT
    private var kvEmptyShape: LongArray = longArrayOf(1, 8, 0, 128)

    override val ready: Boolean
        get() = isReady()

    fun isReady(): Boolean = modelManager.isModelReady()

    private fun ensureLoaded() {
        synchronized(lock) {
            if (session != null && tokenizer != null) return
            modelManager.ensureNativeLoaded()
            val modelFile = modelManager.modelFile(EmbeddingModelManager.MODEL)
            val s = env.createSession(modelFile.absolutePath, OrtSession.SessionOptions())
            session = s

            kvKeys = s.inputNames
                .filter { it.startsWith("past_key_values.") && it.endsWith(".key") }
                .sortedBy { it.removeSuffix(".key").substringAfterLast('.').toInt() }
            val kvInfo = s.getInputInfo()[kvKeys[0]]!!.info as TensorInfo
            kvType = kvInfo.type
            val shape = kvInfo.shape // [batch, heads, past_len, head_dim]
            kvEmptyShape = longArrayOf(1, shape[1], 0, shape[3])

            tokenizer = BpeTokenizer.fromJson(modelManager.modelFile(EmbeddingModelManager.TOKENIZER).readBytes())
            Log.i(TAG, "语义嵌入引擎就绪（KV ${kvKeys.size} 层，dim ${shape[3]}）")
        }
    }

    /**
     * 一段文本 → 1024 维 L2 归一化向量。模型未导入 / 未就绪 / 推理失败 → null。
     * **查询侧与被存侧共用这一个入口**：instruct 前缀（查询带、被存不带）是调用方的措辞
     * 责任，引擎只管「这段文本的向量」，两种调用才不会各自长出一套隐藏约定。
     */
    override fun embed(text: String): FloatArray? {
        if (!isReady()) return null
        return try {
            ensureLoaded()
            val ids = tokenizer!!.encode(text)
            runOnce(ids)
        } catch (e: OutOfMemoryError) {
            Log.e(TAG, "语义嵌入内存不足", e)
            null
        } catch (e: Exception) {
            Log.e(TAG, "语义嵌入失败", e)
            null
        }
    }

    /** 单次前向：空 KV + 单句 ids → 末 token 隐状态 → L2 归一化。 */
    private fun runOnce(ids: List<Int>): FloatArray {
        val s = session ?: return FloatArray(0)
        val seq = ids.size
        val primitive = LongArray(seq) { ids[it].toLong() }
        OnnxTensor.createTensor(env, LongBuffer.wrap(primitive), longArrayOf(1, seq.toLong())).use { idsT ->
            OnnxTensor.createTensor(
                env, LongBuffer.wrap(LongArray(seq) { 1 }), longArrayOf(1, seq.toLong()),
            ).use { maskT ->
                OnnxTensor.createTensor(
                    env, LongBuffer.wrap(LongArray(seq) { it.toLong() }), longArrayOf(1, seq.toLong()),
                ).use { posT ->
                    OnnxTensor.createTensor(env, emptyBuffer(kvType), kvEmptyShape, kvType).use { kv ->
                        val inputs = HashMap<String, OnnxTensor>()
                        inputs["input_ids"] = idsT
                        inputs["attention_mask"] = maskT
                        inputs["position_ids"] = posT
                        // 28 组 key/value 全指向同一个空张量：past_len=0，ORT 不读内容
                        kvKeys.forEach { key ->
                            inputs[key] = kv
                            inputs[key.replace(".key", ".value")] = kv
                        }
                        s.run(inputs, setOf("last_hidden_state")).use { out ->
                            val t = out.get(0) as OnnxTensor
                            val dim = t.info.shape[2].toInt()
                            // 只读最后一行（池化锚），1024 float——整块 [1,seq,1024] 不拷
                            val buf = t.floatBuffer
                            val last = FloatArray(dim)
                            buf.position((seq - 1) * dim)
                            buf.get(last)
                            var norm = 0f
                            for (v in last) norm += v * v
                            norm = Math.sqrt(norm.toDouble()).toFloat()
                            return FloatArray(dim) { last[it] / norm }
                        }
                    }
                }
            }
        }
    }

    private fun emptyBuffer(type: OnnxJavaType): ByteBuffer = when (type) {
        OnnxJavaType.FLOAT16 -> ByteBuffer.allocateDirect(0)
        else -> ByteBuffer.allocateDirect(0).order(java.nio.ByteOrder.nativeOrder())
    }

    fun close() {
        synchronized(lock) {
            runCatching { session?.close() }
            session = null
            tokenizer = null
        }
    }

    companion object {
        private const val TAG = "EmbeddingEngine"

        /** 隐藏维（Qwen3-Embedding-0.6B 的 hidden_size，探针实测 [1,seq,1024]）。向量表 dim 列与索引门用它。 */
        const val EMBED_DIM = 1024
    }
}
