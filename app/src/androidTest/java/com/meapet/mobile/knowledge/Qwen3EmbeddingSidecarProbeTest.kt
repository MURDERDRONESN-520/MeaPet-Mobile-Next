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

import ai.onnxruntime.OnnxJavaType
import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import ai.onnxruntime.TensorInfo
import android.os.Build
import android.os.Debug
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.ByteBuffer
import java.nio.FloatBuffer
import java.nio.LongBuffer
import java.util.Locale

/**
 * Qwen3-Embedding-0.6B 端侧推理探针（athena 项 rag-embedding-sidecar-probe）。
 * 一次性测量装置，不落生产代码：生产落地归 rag-embedding-dlc-path。
 *
 * 前置：模型文件经 adb push 到 /data/local/tmp 后 run-as 拷进应用 filesDir
 * （model_fp16.onnx + model_fp16.onnx_data / model_int8.onnx，缺哪个跳哪个）。
 *
 * 图形状（onnx-community/Qwen3-Embedding-0.6B-ONNX 导出，generation 式带 KV cache）：
 * input_ids/attention_mask/position_ids [batch,seq] int64，28 组 past_key_values
 * [batch,8,past_len,128]（fp16 模型为 fp16 张量），输出 last_hidden_state
 * [batch,seq,1024] fp32——池化在图外做（transformers.js 同款约定），取末 token
 * （tokenizer 模板自带 `，预计算 ids 已含）后 L2 归一化。
 *
 * token ids 由桌面用同份 tokenizer.json 预计算（探针只测推理运行时，不含 tokenize）。
 */
@RunWith(AndroidJUnit4::class)
class Qwen3EmbeddingSidecarProbeTest {

    private val env: OrtEnvironment = OrtEnvironment.getEnvironment()

    @Test
    fun probeFp16() {
        probe("model_fp16.onnx")
    }

    @Test
    fun probeInt8() {
        probe("model_int8.onnx")
    }

    private fun probe(modelName: String) {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val modelFile = File(context.filesDir, modelName)
        assumeTrue("model not pushed to filesDir: $modelName", modelFile.exists())

        val result = JSONObject()
        result.put("model", modelName)
        // 外部数据文件（model.onnx_data）才是体量大头，onnx 本体只是图定义
        val dataSize = File(modelFile.absolutePath + "_data").takeIf { it.exists() }?.length() ?: 0
        result.put("file_size_mb", (modelFile.length() + dataSize) / 1e6)
        result.put("device", "${Build.MODEL} api${Build.VERSION.SDK_INT}")
        result.put("cores", Runtime.getRuntime().availableProcessors())

        val rssBefore = vmRssMb()
        val loadT0 = System.nanoTime()
        val opts = OrtSession.SessionOptions()
        val session = env.createSession(modelFile.absolutePath, opts)
        val loadMs = (System.nanoTime() - loadT0) / 1e6
        result.put("load_ms", loadMs)
        result.put("rss_mb_before", rssBefore)
        result.put("rss_mb_after_load", vmRssMb())
        result.put("native_heap_mb_after_load", Debug.getNativeHeapAllocatedSize() / 1e6)
        result.put("pss_mb_after_load", Debug.getPss())

        val kvKeys = session.inputNames
            .filter { it.startsWith("past_key_values.") && it.endsWith(".key") }
            .sortedBy { it.removeSuffix(".key").substringAfterLast('.').toInt() }
        val kvInfo = session.getInputInfo()[kvKeys[0]]!!.info as TensorInfo
        val kvShape = kvInfo.shape // [batch, heads, past_len, head_dim]
        val emptyKvShape = longArrayOf(1, kvShape[1], 0, kvShape[3])
        result.put("kv_layers", kvKeys.size)
        result.put("kv_empty_shape", emptyKvShape.joinToString(","))

        val cases = JSONArray()
        val outputs = mapOf(
            "query_34t" to QUERY_IDS,
            "doc_xlong_557t" to DOC_XLONG_IDS,
        )
        val embeds = mutableMapOf<String, FloatArray>()
        for ((name, ids) in outputs) {
            val timings = mutableListOf<Double>()
            var pooled: FloatArray = FloatArray(0)
            for (attempt in 0..WARMUP_PLUS_RUNS) {
                val t0 = System.nanoTime()
                pooled = runOnce(session, kvKeys, emptyKvShape, kvInfo.type, ids)
                timings.add((System.nanoTime() - t0) / 1e6)
            }
            val case = JSONObject()
            case.put("name", name)
            case.put("tokens", ids.size)
            case.put("first_ms", timings.first())
            case.put("rest_ms", JSONArray(timings.drop(1)))
            cases.put(case)
            embeds[name] = pooled
        }
        result.put("cases", cases)

        // 语义哨兵：查询命中同话题文档应显著高于无关文档——模型真的在编码语义，
        // 不是产出一堆合法形状的噪声
        if (embeds.containsKey("query_34t")) {
            val q = embeds.getValue("query_34t")
            val sea = runOnce(session, kvKeys, emptyKvShape, kvInfo.type, DOC_SEA_IDS)
            val printer = runOnce(session, kvKeys, emptyKvShape, kvInfo.type, DOC_PRINTER_IDS)
            val cosSea = cosine(q, sea)
            val cosPrinter = cosine(q, printer)
            result.put("dim", q.size)
            result.put("cosine_query_vs_doc_sea", cosSea)
            result.put("cosine_query_vs_doc_printer", cosPrinter)
            assertEquals("embedding dim must be 1024", 1024, q.size)
            assertTrue(
                "cosine(query,sea)=$cosSea must beat cosine(query,printer)=$cosPrinter by 0.1",
                cosSea > cosPrinter + 0.1f,
            )
        }

        val rssAfterRun = vmRssMb()
        result.put("rss_mb_after_run", rssAfterRun)
        result.put("peak_rss_mb", maxOf(rssAfterRun, vmRssPeakMb()))

        session.close()
        System.gc()

        val out = File(context.filesDir, "probe_results_${modelName}.json")
        out.writeText(result.toString(2))
        Log.i(TAG, "PROBE $modelName -> ${result}")
        println("PROBE_RESULT $modelName ${result}")
    }

    /** 单次前向：空 KV + 单句 ids → 末 token 隐状态 → L2 归一化。 */
    private fun runOnce(
        session: OrtSession,
        kvKeys: List<String>,
        emptyKvShape: LongArray,
        kvType: OnnxJavaType,
        ids: LongArray,
    ): FloatArray {
        val seq = ids.size
        OnnxTensor.createTensor(env, LongBuffer.wrap(ids), longArrayOf(1, seq.toLong())).use { idsT ->
            OnnxTensor.createTensor(
                env, LongBuffer.wrap(LongArray(seq) { 1 }), longArrayOf(1, seq.toLong()),
            ).use { maskT ->
                OnnxTensor.createTensor(
                    env, LongBuffer.wrap(LongArray(seq) { it.toLong() }), longArrayOf(1, seq.toLong()),
                ).use { posT ->
                    OnnxTensor.createTensor(env, emptyBuffer(kvType), emptyKvShape, kvType).use { kv ->
                        val inputs = HashMap<String, OnnxTensor>()
                        inputs["input_ids"] = idsT
                        inputs["attention_mask"] = maskT
                        inputs["position_ids"] = posT
                        kvKeys.forEach { key ->
                            inputs[key] = kv
                            inputs[key.replace(".key", ".value")] = kv
                        }
                        session.run(inputs, setOf("last_hidden_state")).use { out ->
                            @Suppress("UNCHECKED_CAST")
                            val hidden = (out.get(0).value as Array<Array<FloatArray>>)
                            val last = hidden[0][seq - 1]
                            var norm = 0f
                            for (v in last) norm += v * v
                            norm = Math.sqrt(norm.toDouble()).toFloat()
                            return FloatArray(last.size) { last[it] / norm }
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

    private fun cosine(a: FloatArray, b: FloatArray): Float {
        var dot = 0f
        for (i in a.indices) dot += a[i] * b[i]
        return dot // 双方都已 L2 归一化
    }

    private fun vmRssMb(): Double =
        File("/proc/self/status").readLines()
            .firstOrNull { it.startsWith("VmRSS") }
            ?.trim()?.split(Regex("\\s+"))?.get(1)?.toLong()?.div(1024.0) ?: -1.0

    private fun vmRssPeakMb(): Double =
        File("/proc/self/status").readLines()
            .firstOrNull { it.startsWith("VmHWM") }
            ?.trim()?.split(Regex("\\s+"))?.get(1)?.toLong()?.div(1024.0) ?: -1.0

    private companion object {
        private const val TAG = "EmbeddingProbe"
        private const val WARMUP_PLUS_RUNS = 3

        /** "Instruct: 给定一个用户的问题，从该用户的日记条目中找出能回答该问题的相关日记\nQuery:上周三我去了海边吗" */
        private val QUERY_IDS = longArrayOf(
            641, 1235, 25, 44054, 247, 22382, 46944, 20002, 103936, 3837, 45181, 75882,
            107494, 108666, 38989, 29732, 15946, 109363, 26232, 102104, 75882, 86119,
            106730, 108666, 198, 2859, 25, 108125, 44991, 35946, 102149, 113146, 101037, 151643,
        )

        /** "周三去了海边，捡了很多贝壳，天气很好。" */
        private val DOC_SEA_IDS = longArrayOf(
            115569, 102149, 113146, 3837, 106591, 104686, 118513, 3837, 104307, 101243, 1773, 151643,
        )

        /** "办公室的打印机坏了，修了一下午。" */
        private val DOC_PRINTER_IDS = longArrayOf(
            104113, 9370, 117648, 108525, 3837, 23081, 99593, 102172, 1773, 151643,
        )

        /** 长日记散文 ×4（557 token，测延迟伸缩）。 */
        private val DOC_XLONG_IDS = longArrayOf(
            100644, 99278, 30709, 100472, 85336, 106481, 3837, 103998, 36587, 99652, 101484,
            34187, 99369, 102374, 3837, 30534, 100359, 99450, 32757, 1773, 104122, 100309,
            105275, 100472, 38989, 3837, 99652, 102351, 99882, 18947, 101677, 1773, 102172,
            104387, 34187, 90286, 99630, 3837, 100712, 20221, 99562, 13343, 9370, 110412,
            3837, 100420, 104792, 99164, 104298, 85336, 104130, 9370, 39953, 94444, 1773,
            112018, 85336, 99800, 99345, 3837, 117700, 44991, 99922, 109519, 102374, 3837,
            105275, 108709, 1773, 104030, 50930, 112096, 77959, 99273, 3837, 35568, 82166,
            99622, 13343, 99631, 99733, 3837, 63431, 38989, 99913, 102070, 104611, 1773,
            115273, 89012, 99232, 103228, 34187, 52510, 3837, 99679, 101799, 99518, 45861,
            20221, 104195, 16628, 100027, 1773, 104807, 94237, 34187, 91777, 101181, 104636,
            3837, 104766, 22382, 18493, 101133, 105511, 99212, 45629, 100410, 99800, 99682,
            3837, 99650, 45629, 9370, 52510, 104783, 100655, 20412, 104035, 101171, 107645,
            3837, 102173, 85336, 104278, 107510, 114483, 1773, 100644, 99278, 30709, 100472,
            85336, 106481, 3837, 103998, 36587, 99652, 101484, 34187, 99369, 102374, 3837,
            30534, 100359, 99450, 32757, 1773, 104122, 100309, 105275, 100472, 38989, 3837,
            99652, 102351, 99882, 18947, 101677, 1773, 102172, 104387, 34187, 90286, 99630,
            3837, 100712, 20221, 99562, 13343, 9370, 110412, 3837, 100420, 104792, 99164,
            104298, 85336, 104130, 9370, 39953, 94444, 1773, 112018, 85336, 99800, 99345,
            3837, 117700, 44991, 99922, 109519, 102374, 3837, 105275, 108709, 1773, 104030,
            50930, 112096, 77959, 99273, 3837, 35568, 82166, 99622, 13343, 99631, 99733,
            3837, 63431, 38989, 99913, 102070, 104611, 1773, 115273, 89012, 99232, 103228,
            34187, 52510, 3837, 99679, 101799, 99518, 45861, 20221, 104195, 16628, 100027,
            1773, 104807, 94237, 34187, 91777, 101181, 104636, 3837, 104766, 22382, 18493,
            101133, 105511, 99212, 45629, 100410, 99800, 99682, 3837, 99650, 45629, 9370,
            52510, 104783, 100655, 20412, 104035, 101171, 107645, 3837, 102173, 85336,
            104278, 107510, 114483, 1773, 100644, 99278, 30709, 100472, 85336, 106481,
            3837, 103998, 36587, 99652, 101484, 34187, 99369, 102374, 3837, 30534, 100359,
            99450, 32757, 1773, 104122, 100309, 105275, 100472, 38989, 3837, 99652, 102351,
            99882, 18947, 101677, 1773, 102172, 104387, 34187, 90286, 99630, 3837, 100712,
            20221, 99562, 13343, 9370, 110412, 3837, 100420, 104792, 99164, 104298, 85336,
            104130, 9370, 39953, 94444, 1773, 112018, 85336, 99800, 99345, 3837, 117700,
            44991, 99922, 109519, 102374, 3837, 105275, 108709, 1773, 104030, 50930, 112096,
            77959, 99273, 3837, 35568, 82166, 99622, 13343, 99631, 99733, 3837, 63431,
            38989, 99913, 102070, 104611, 1773, 115273, 89012, 99232, 103228, 34187, 52510,
            3837, 99679, 101799, 99518, 45861, 20221, 104195, 16628, 100027, 1773, 104807,
            94237, 34187, 91777, 101181, 104636, 3837, 104766, 22382, 18493, 101133, 105511,
            99212, 45629, 100410, 99800, 99682, 3837, 99650, 45629, 9370, 52510, 104783,
            100655, 20412, 104035, 101171, 107645, 3837, 102173, 85336, 104278, 107510,
            114483, 1773, 100644, 99278, 30709, 100472, 85336, 106481, 3837, 103998, 36587,
            99652, 101484, 34187, 99369, 102374, 3837, 30534, 100359, 99450, 32757, 1773,
            104122, 100309, 105275, 100472, 38989, 3837, 99652, 102351, 99882, 18947,
            101677, 1773, 102172, 104387, 34187, 90286, 99630, 3837, 100712, 20221, 99562,
            13343, 9370, 110412, 3837, 100420, 104792, 99164, 104298, 85336, 104130, 9370,
            39953, 94444, 1773, 112018, 85336, 99800, 99345, 3837, 117700, 44991, 99922,
            109519, 102374, 3837, 105275, 108709, 1773, 104030, 50930, 112096, 77959,
            99273, 3837, 35568, 82166, 99622, 13343, 99631, 99733, 3837, 63431, 38989,
            99913, 102070, 104611, 1773, 115273, 89012, 99232, 103228, 34187, 52510, 3837,
            99679, 101799, 99518, 45861, 20221, 104195, 16628, 100027, 1773, 104807, 94237,
            34187, 91777, 101181, 104636, 3837, 104766, 22382, 18493, 101133, 105511, 99212,
            45629, 100410, 99800, 99682, 3837, 99650, 45629, 9370, 52510, 104783, 100655,
            20412, 104035, 101171, 107645, 3837, 102173, 85336, 104278, 107510, 114483, 1773,
            151643,
        )
    }
}
