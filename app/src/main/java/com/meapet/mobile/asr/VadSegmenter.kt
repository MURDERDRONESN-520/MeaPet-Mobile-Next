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
import com.k2fsa.sherpa.onnx.SileroVadModelConfig
import com.k2fsa.sherpa.onnx.SpeechSegment
import com.k2fsa.sherpa.onnx.Vad
import com.k2fsa.sherpa.onnx.VadModelConfig
import java.io.File

/**
 * fa-asr 步骤4：Silero VAD 判停（照 FloatingAssistant E2 实测口径）。
 *
 * 参数（实测钉死）：窗口 512 样本=32ms@16k、阈值 0.5、minSpeech 0.25s、
 * minSilence 1.0s（逐字等于段尾延迟）、maxSpeech 由调用方给定（单次上限 60s）。
 *
 * **flush() 必做**：裁末尾静音到 0.2s 后 6/6 条真麦 wav 只有 flush 才出最后一句
 * （FloatingAssistant vad-offline-2026-10-26）。收尾形状=停→flush→抽干。
 *
 * 输入 [ShortArray] PCM16（来自 [AudioCapture]），内部转 float 喂 VAD；
 * 输出 [SpeechSegment]（start/end 样本偏移）由调用方切片交 ASR 引擎。
 */
class VadSegmenter(
    modelPath: String,
    private val threads: Int = 2,
) : AutoCloseable {

    companion object {
        private const val TAG = "VadSegmenter"
        const val WINDOW = 512           // 样本数 / 32ms@16k
        const val THRESHOLD = 0.5f
        const val MIN_SPEECH = 0.25f     // 秒
        const val MIN_SILENCE = 1.0f     // 秒（= 段尾延迟）
    }

    private val vad: Vad

    init {
        val model = File(modelPath)
        require(model.isFile) { "VAD 模型不存在: $modelPath" }
        val silero = SileroVadModelConfig(
            model = modelPath,
            threshold = THRESHOLD,
            minSilenceDuration = MIN_SILENCE,
            minSpeechDuration = MIN_SPEECH,
            windowSize = WINDOW,
        )
        val config = VadModelConfig(
            sileroVadModelConfig = silero,
            sampleRate = AudioCapture.SAMPLE_RATE,
            numThreads = threads,
            provider = "cpu",
        )
        vad = Vad(null, config)
        Log.i(TAG, "VAD 装载 ok: $modelPath (${model.length()}B) window=$WINDOW thr=$THRESHOLD")
    }

    /** 喂一帧 PCM16（N 个样本），内部转 float。块大小任意，Vad 内部按 window 累积。 */
    fun acceptWaveform(pcm: ShortArray) {
        val floats = FloatArray(pcm.size) { pcm[it] / 32768f }
        vad.acceptWaveform(floats)
    }

    /** 当前是否在语音中（供 UI 显示"正在听"）。 */
    fun isSpeechDetected(): Boolean = vad.isSpeechDetected()

    /** 取出一个已判停的语音段；无段返回 null。 */
    fun pop(): SpeechSegment? = if (vad.empty()) null else vad.front().also { vad.pop() }

    /**
     * 收尾 flush（必做）：把末尾不足 minSilence 的语音挤出来。
     * 调 flush() 后再 [pop] 抽干——停→flush→抽干。
     */
    fun flush() {
        vad.flush()
    }

    /** 重置内部状态（新一轮录音开始前）。 */
    fun reset() {
        vad.reset()
    }

    override fun close() {
        vad.release()
    }
}
