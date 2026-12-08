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

package com.meapet.mobile.asr

import android.util.Log
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineParaformerModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import java.io.File

/**
 * fa-asr 步骤5：sherpa-onnx `OfflineRecognizer`（Paraformer-zh-small 单档）。
 *
 * 配置（照 FloatingAssistant E2 实测）：threads=2、cpu、16kHz、greedy_search；
 * Paraformer 无内建 ITN，可选挂 `itn_zh_number.fst`（ruleFsts，但过度规整 `一条→1条`，
 * 默认不挂）、无标点，可选挂 punct 档（步骤5 先不挂，保持原文）。
 *
 * **并行安全**：引擎的建与释必须与消费它的会话线程一致——FloatingAssistant 实测
 * 在主线程 release 会与会话线程撞 native use-after-free 且 Java 侧不报错。
 * 本类不自行切线程，由调用方（步骤6）保证 create/close 在同一线程。
 */
class AsrEngine(
    modelDir: String,
    threads: Int = 2,
    itnFstPath: String? = null,
) : AutoCloseable {

    companion object {
        private const val TAG = "AsrEngine"
    }

    private val recognizer: OfflineRecognizer
    private val loadMs: Long

    init {
        val model = File(modelDir, "model.int8.onnx")
        val tokens = File(modelDir, "tokens.txt")
        require(model.isFile) { "ASR 模型不存在: ${model.path}" }
        require(tokens.isFile) { "ASR tokens 不存在: ${tokens.path}" }

        val t0 = System.currentTimeMillis()
        val paraformer = OfflineParaformerModelConfig(model = model.path)
        val modelCfg = OfflineModelConfig().apply {
            this.paraformer = paraformer
            this.tokens = tokens.path
            numThreads = threads
            provider = "cpu"
            debug = false
        }
        val cfg = OfflineRecognizerConfig(
            featConfig = FeatureConfig(sampleRate = 16000, featureDim = 80),
            modelConfig = modelCfg,
            decodingMethod = "greedy_search",
            ruleFsts = itnFstPath ?: "",
        )
        recognizer = OfflineRecognizer(null, cfg)
        loadMs = System.currentTimeMillis() - t0
        Log.i(TAG, "ASR 装载 ok: ${model.length()}B threads=$threads loadMs=$loadMs itn=${itnFstPath ?: "off"}")
    }

    /** 预热一次空解码（FloatingAssistant 实测：冷首句约 4x 代价，服务起来先空跑一次）。 */
    fun warmUp() {
        val stream = recognizer.createStream()
        stream.acceptWaveform(FloatArray(1600), 16000) // 100ms 静音
        recognizer.decode(stream)
        recognizer.getResult(stream)
        stream.release()
        Log.d(TAG, "预热完成")
    }

    /**
     * 识别一段语音（VAD [com.k2fsa.sherpa.onnx.SpeechSegment.getSamples] 输出的 float 样本）。
     * @return 文本；空串 = 无识别结果
     */
    fun recognize(samples: FloatArray): String {
        if (samples.isEmpty()) return ""
        val stream = recognizer.createStream()
        try {
            stream.acceptWaveform(samples, 16000)
            recognizer.decode(stream)
            return recognizer.getResult(stream).text.trim()
        } finally {
            stream.release()
        }
    }

    override fun close() {
        recognizer.release()
    }
}
