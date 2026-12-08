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

import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * 嵌入引擎真机读数（rag-embedding-dlc-path 第二刀）。
 *
 * 与探针（Qwen3EmbeddingSidecarProbeTest，已收编为 finished 证据）的差别：
 * 那个只测推理运行时（token ids 桌面预计算），这个走**生产路径**——ids 出自
 * [BpeTokenizer]（端侧现算）、向量出自 [EmbeddingEngine]，等于把
 * 「tokenizer 端侧对拍」与「引擎读数与探针同质」一次钉死。
 *
 * 前置（探针同款，装机轮纪律）：模型经 adb push 到 /data/local/tmp 后 run-as 拷进
 * `filesDir/embedding_model/`（model_int8.onnx + tokenizer.json），缺件跳过不失败。
 * 桌面 JVM 无 ORT（仓库只带 onnxruntime-android），引擎验证只能在真机。
 */
@RunWith(AndroidJUnit4::class)
class EmbeddingEngineTest {

    private fun engine(): EmbeddingEngine {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val manager = EmbeddingModelManager(context)
        assumeTrue(
            "model not pushed to filesDir/embedding_model/ (model_int8.onnx + tokenizer.json)",
            manager.isModelReady(),
        )
        return EmbeddingEngine(manager)
    }

    /** ART 上的 tokenizer 对拍：HF 参考三条（中文正文 / emoji 代理对 / 逐位数字）。 */
    @Test
    fun tokenizerOnDeviceMatchesHfReference() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val manager = EmbeddingModelManager(context)
        assumeTrue("tokenizer.json not pushed", manager.isModelReady())
        val tokenizer = BpeTokenizer.fromJson(manager.modelFile(EmbeddingModelManager.TOKENIZER).readBytes())

        val reference = mapOf(
            "今天陪主人整理了书桌，午后去了公园的海边步道散步。" to
                listOf(100644, 100522, 102543, 104387, 34187, 90286, 100299, 3837, 115686, 102149, 102077, 9370, 113146, 64682, 44793, 111261, 1773, 151643),
            "主人带我去看了海，风很大，浪花打湿了爪子。🐱" to
                listOf(102543, 99278, 107996, 102336, 55135, 3837, 99208, 101235, 3837, 99964, 99232, 75437, 100102, 34187, 108302, 44729, 1773, 146110, 151643),
            "2026年11月19日，星期四，天气晴。" to
                listOf(17, 15, 17, 21, 7948, 16, 16, 9754, 16, 24, 8903, 3837, 102600, 63703, 3837, 104307, 105212, 1773, 151643),
        )
        reference.forEach { (text, expected) ->
            assertEquals("文本：$text", expected, tokenizer.encode(text))
        }
    }

    @Test
    fun engineProducesNormalizedSemanticVectors() {
        val e = engine()
        val result = JSONObject()
        try {
            // 查询侧（带 instruct 前缀）与被存侧（不带）——措辞分工归调用方，本测试即调用方样例
            val query = e.embed(
                "Instruct: 给定一个用户的问题，从该用户的日记条目中找出能回答该问题的相关日记\nQuery:上周三我去了海边吗"
            ) ?: error("query embed failed")
            val sea = e.embed(DOC_SEA) ?: error("sea embed failed")
            val printer = e.embed(DOC_PRINTER) ?: error("printer embed failed")
            val eventX = e.embed(EVENT_150) ?: error("event embed failed")

            for ((name, v) in mapOf("query" to query, "sea" to sea, "printer" to printer, "event_x" to eventX)) {
                assertEquals("$name dim", 1024, v.size)
                var norm = 0.0
                for (x in v) norm += (x * x).toDouble()
                norm = kotlin.math.sqrt(norm)
                assertEquals("$name L2 norm", 1.0, norm, 1e-3)
            }

            val cosSea = cosine(query, sea)
            val cosPrinter = cosine(query, printer)
            result.put("dim", query.size)
            result.put("cosine_query_vs_doc_sea", cosSea.toDouble())
            result.put("cosine_query_vs_doc_printer", cosPrinter.toDouble())
            // 语义哨兵（探针同判据）：同话题必须显著高于无关文档——向量在编码语义不是形状合法的噪声
            assertTrue(
                "cosine(query,sea)=$cosSea must beat cosine(query,printer)=$cosPrinter by 0.1",
                cosSea > cosPrinter + 0.1f,
            )
        } finally {
            e.close()
        }
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        File(context.filesDir, "engine_results.json").writeText(result.toString(2))
        Log.i(TAG, "ENGINE $result")
        println("ENGINE_RESULT $result")
    }

    @Test
    fun latencyReadings() {
        val e = engine()
        val cases = JSONObject()
        try {
            // 冷 + 暖（暖跑即探针的稳态口径）
            for ((name, text) in mapOf("query_34t" to QUERY_INSTRUCT, "event_x150" to EVENT_150, "doc_12t" to DOC_SEA)) {
                val timings = mutableListOf<Double>()
                var dim = 0
                repeat(WARMUP_PLUS_RUNS) {
                    val t0 = System.nanoTime()
                    val v = e.embed(text) ?: error("embed failed: $name")
                    dim = v.size
                    timings.add((System.nanoTime() - t0) / 1e6)
                }
                val case = JSONObject()
                case.put("first_ms", timings.first())
                case.put("rest_ms", JSONArray(timings.drop(1)))
                case.put("dim", dim)
                cases.put(name, case)
            }
        } finally {
            e.close()
        }
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        File(context.filesDir, "engine_latency.json").writeText(cases.toString(2))
        Log.i(TAG, "LATENCY $cases")
        println("LATENCY_RESULT $cases")
    }

    private fun cosine(a: FloatArray, b: FloatArray): Float {
        var dot = 0f
        for (i in a.indices) dot += a[i] * b[i]
        return dot // 双方都已 L2 归一化
    }

    private companion object {
        private const val TAG = "EmbeddingEngineTest"
        private const val WARMUP_PLUS_RUNS = 3

        /** 查询模板与探针同串，读数才可比。 */
        private const val QUERY_INSTRUCT =
            "Instruct: 给定一个用户的问题，从该用户的日记条目中找出能回答该问题的相关日记\nQuery:上周三我去了海边吗"

        private const val DOC_SEA = "周三去了海边，捡了很多贝壳，天气很好。"
        private const val DOC_PRINTER = "办公室的打印机坏了，修了一下午。"

        /** x=150 字量级的事件样本（延迟伸缩读数用）。 */
        private const val EVENT_150 =
            "今天陪主人整理了书桌，午后去了公园的海边步道散步，风很大，浪花打湿了爪子。" +
                "傍晚喂食后玩了一会儿逗猫棒，跳上了窗台看楼下的鸟，邻居家的狗也在楼下叫了几声。" +
                "晚饭后趴在主人腿上打盹，梦见海边和贝壳，醒来时天已经黑了，主人开了灯。"
    }
}
