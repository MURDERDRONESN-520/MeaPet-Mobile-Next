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

import ai.onnxruntime.OnnxJavaType
import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OnnxValue
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.graphics.Bitmap
import android.util.Log
import java.nio.ByteBuffer
import java.nio.FloatBuffer
import java.nio.LongBuffer

/**
 * 端侧识图引擎（SmolVLM2-256M int8，三个 ONNX 分开跑）：
 * `vision_encoder` 出每块 64 个视觉特征 → `embed_tokens` 出词嵌入 → 把特征按 `<image>` 位置拼进去
 * → `decoder` 贪心解码。
 *
 * 部署细节（全部有真机/本机读数支撑）：
 * - 视觉塔输入 `(1, frames, 3, 512, 512)` FLOAT + `(1, frames, 512, 512)` **BOOL**（掩码全 1）；
 * - 解码器是带 KV cache 的 merged decoder：63 个输入 = 3 基础 + 30 层 × (key,value)，
 *   输出 `logits` + 60 个 `present.*`（下一轮按 `past_key_values.*` 喂回）；
 * - **logits 只有最后一个位置有用**，但导出会算全部（627 token × 49280 词表 ≈ 123MB），
 *   故用 `getFloatBuffer()` 直接按偏移读最后一行，不做整块拷贝，读完立即 close。
 *
 * 失败一律返回 null，绝不抛：识屏主流程不能因为一个可选增强崩掉。
 */
class SmolVlmEngine(
    private val modelManager: SmolVlmModelManager,
    private val threads: Int = 4,
) {

    private val env: OrtEnvironment by lazy { OrtEnvironment.getEnvironment() }
    private val lock = Any()

    private var vision: OrtSession? = null
    private var embed: OrtSession? = null
    private var decoder: OrtSession? = null
    private var textDecoder: SmolVlmTextDecoder? = null

    private var pastInputNames: List<String> = emptyList()
    private var presentOutputNames: List<String> = emptyList()

    fun isReady(): Boolean = modelManager.isModelReady()

    private fun ensureLoaded() {
        synchronized(lock) {
            if (vision != null && embed != null && decoder != null && textDecoder != null) return
            modelManager.ensureNativeLoaded()
            if (embed == null) embed = open(modelManager.modelFile(SmolVlmModelManager.EMBED_TOKENS).absolutePath)
            if (vision == null) vision = open(modelManager.modelFile(SmolVlmModelManager.VISION_ENCODER).absolutePath)
            if (decoder == null) {
                val s = open(modelManager.modelFile(SmolVlmModelManager.DECODER).absolutePath)
                decoder = s
                pastInputNames = s.inputNames.filter { it.startsWith("past_key_values.") }.sorted()
                presentOutputNames = s.outputNames.filter { it.startsWith("present.") }.sorted()
            }
            if (textDecoder == null) {
                textDecoder = SmolVlmTextDecoder(modelManager.modelFile(SmolVlmModelManager.TOKENIZER).readBytes())
            }
            Log.i(TAG, "本地识图引擎就绪（过去态 ${pastInputNames.size} / 现态 ${presentOutputNames.size}）")
        }
    }

    private fun open(path: String): OrtSession {
        val opts = OrtSession.SessionOptions()
        opts.setIntraOpNumThreads(threads)
        return try {
            env.createSession(path, opts)
        } finally {
            runCatching { opts.close() }
        }
    }

    /**
     * 看一眼这张截图，返回一句描述；模型未导入/推理失败/空结果返回 null。
     * 调用方负责 `bitmap.recycle()`。
     */
    fun describe(bitmap: Bitmap, maxNewTokens: Int = 48): String? {
        if (!isReady()) return null
        return try {
            ensureLoaded()
            val pre = Idefics3Preprocessor.preprocess(bitmap)
            val features = runVision(pre) ?: return null
            val ids = SmolVlmPrompt.build(pre.rows, pre.cols)
            val embeds = runEmbed(ids) ?: return null
            spliceImageFeatures(embeds, ids, features, EMBED_DIM)
            val outIds = runDecoder(embeds, ids.size.toLong(), maxNewTokens)
            val text = textDecoder?.decode(outIds).orEmpty()
            if (text.isBlank()) null else text
        } catch (e: OutOfMemoryError) {
            Log.e(TAG, "本地识图内存不足", e)
            null
        } catch (e: Exception) {
            Log.e(TAG, "本地识图失败", e)
            null
        }
    }

    /** 视觉塔：返回按帧拼接的特征 `(frames*64, 576)`（行优先，与提示词里的 `<image>` 顺序一致）。 */
    private fun runVision(pre: Idefics3Preprocessor.Input): FloatArray? {
        val side = Idefics3Preprocessor.MAX_IMAGE_SIZE
        val pixelTensor = OnnxTensor.createTensor(
            env,
            FloatBuffer.wrap(pre.pixels),
            longArrayOf(1, pre.numFrames.toLong(), 3, side.toLong(), side.toLong()),
        )
        val maskBytes = ByteBuffer.allocate(1 * pre.numFrames * side * side)
        java.util.Arrays.fill(maskBytes.array(), 1)
        val maskTensor = OnnxTensor.createTensor(
            env,
            maskBytes,
            longArrayOf(1, pre.numFrames.toLong(), side.toLong(), side.toLong()),
            OnnxJavaType.BOOL,
        )
        return try {
            val res = vision!!.run(
                mapOf(
                    "pixel_values" to pixelTensor,
                    "pixel_attention_mask" to maskTensor,
                )
            )
            try {
                val t = res[0] as OnnxTensor
                val shape = t.info.shape
                val tokens = shape[0] * shape[1]
                val dim = shape[2]
                val buf = t.floatBuffer
                FloatArray((tokens * dim).toInt()).also { out ->
                    for (i in out.indices) out[i] = buf.get(i)
                }
            } finally {
                res.close()
            }
        } finally {
            pixelTensor.close()
            maskTensor.close()
        }
    }

    private fun runEmbed(ids: LongArray): FloatArray? {
        val idsTensor = OnnxTensor.createTensor(env, LongBuffer.wrap(ids), longArrayOf(1, ids.size.toLong()))
        return try {
            val res = embed!!.run(mapOf("input_ids" to idsTensor))
            try {
                val t = res[0] as OnnxTensor
                val n = t.info.shape[0] * t.info.shape[1] * t.info.shape[2]
                val buf = t.floatBuffer
                FloatArray(n.toInt()).also { out -> for (i in out.indices) out[i] = buf.get(i) }
            } finally {
                res.close()
            }
        } finally {
            idsTensor.close()
        }
    }

    /** 把视觉特征按 `<image>` 出现顺序写回词嵌入（原地）。 */
    private fun spliceImageFeatures(embeds: FloatArray, ids: LongArray, features: FloatArray, dim: Int) {
        var row = 0
        for (i in ids.indices) {
            if (ids[i] != SmolVlmPrompt.IMAGE_TOKEN) continue
            if (row * dim + dim > features.size) break
            System.arraycopy(features, row * dim, embeds, i * dim, dim)
            row++
        }
    }

    /** 贪心解码（带 KV cache）。返回新生成的 token（含终止符）。 */
    private fun runDecoder(embeds: FloatArray, seqLen: Long, maxNewTokens: Int): List<Int> {
        val d = decoder!!
        val dim = EMBED_DIM
        var past: Map<String, OnnxTensor> = pastInputNames.associateWith {
            OnnxTensor.createTensor(env, FloatBuffer.allocate(0), longArrayOf(1, 3, 0, 64))
        }
        val generated = ArrayList<Int>(maxNewTokens)
        var total = seqLen
        var nextInputEmbeds = embeds
        var nextLen = seqLen

        try {
            for (step in 0 until maxNewTokens) {
                val embedsTensor = OnnxTensor.createTensor(
                    env, FloatBuffer.wrap(nextInputEmbeds),
                    longArrayOf(1, nextLen, dim.toLong()),
                )
                val maskTensor = OnnxTensor.createTensor(
                    env, LongBuffer.wrap(LongArray(total.toInt()) { 1 }),
                    longArrayOf(1, total),
                )
                val posTensor = OnnxTensor.createTensor(
                    env, LongBuffer.wrap(LongArray(nextLen.toInt()) { (total - nextLen + it) }),
                    longArrayOf(1, nextLen),
                )
                val feeds = HashMap<String, OnnxTensor>(past.size + 3)
                feeds["inputs_embeds"] = embedsTensor
                feeds["attention_mask"] = maskTensor
                feeds["position_ids"] = posTensor
                feeds.putAll(past)

                val res = try {
                    d.run(feeds)
                } finally {
                    embedsTensor.close()
                    maskTensor.close()
                    posTensor.close()
                }
                val values = HashMap<String, OnnxValue>()
                for (e in res) values[e.key] = e.value

                val logits = values["logits"] as OnnxTensor
                val next = argMaxLastPosition(logits, nextLen.toInt())
                logits.close()
                generated.add(next)

                val nextPast = HashMap<String, OnnxTensor>(presentOutputNames.size)
                for (name in presentOutputNames) {
                    val v = values[name] as? OnnxTensor ?: continue
                    nextPast[name.replace("present.", "past_key_values.")] = v
                }
                // 上一轮的过去态用完即释放（feeds 里引用的是同一批对象，不能重复 close）
                past.values.forEach { runCatching { it.close() } }
                past = nextPast

                if (textDecoder?.isStop(next) == true) break

                val single = runEmbed(longArrayOf(next.toLong())) ?: break
                nextInputEmbeds = single
                nextLen = 1
                total += 1
            }
        } finally {
            past.values.forEach { runCatching { it.close() } }
        }
        return generated
    }

    /** 只读最后一个位置的 argmax（logits 是 `(1, seq, vocab)`，整块拷贝太重）。 */
    private fun argMaxLastPosition(logits: OnnxTensor, seqLen: Int): Int {
        val vocab = logits.info.shape[2].toInt()
        val buf: FloatBuffer = logits.floatBuffer
        val base = (seqLen - 1) * vocab
        var best = 0
        var bestVal = Float.NEGATIVE_INFINITY
        for (i in 0 until vocab) {
            val v = buf.get(base + i)
            if (v > bestVal) {
                bestVal = v
                best = i
            }
        }
        return best
    }

    fun close() {
        synchronized(lock) {
            runCatching { vision?.close() }
            runCatching { embed?.close() }
            runCatching { decoder?.close() }
            vision = null; embed = null; decoder = null; textDecoder = null
        }
    }

    companion object {
        private const val TAG = "SmolVlmEngine"

        /** 隐藏维（config.json 的 hidden_size）。 */
        private const val EMBED_DIM = 576
    }
}
