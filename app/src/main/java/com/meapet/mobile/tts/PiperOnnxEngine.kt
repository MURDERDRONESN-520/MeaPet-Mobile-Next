package com.meapet.mobile.tts

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.util.Log
import com.meapet.mobile.tts.model.TtsModelManager
import java.nio.FloatBuffer
import java.nio.LongBuffer

/**
 * Piper（VITS 整图导出）单会话 ONNX 引擎：英文 TTS 用（i18n L5-F，#178）。
 *
 * 与 [VitsOnnxEngine]（拆成 enc_p/dp/flow/dec 四个图、由 `mea_vits_inference.py` 胶水
 * 串起来）不同，piper 的模型是**一张完整图**，输入输出由模型自带：
 *
 * - 输入：`input`（int64 音素 id，[1, n]）、`input_lengths`（int64，[1]）、`scales`（float32 [3]
 *   = noise_scale / length_scale / noise_w，顺序以 `model.json` 的文本输入为准，不硬编码下标）。
 * - 输出：`output`（float32 [1, 1, T]，采样率见模型 metadata `sample_rate`，lessac 为 22050）。
 *
 * ## 为什么只包「图」不包「字符→音素」
 * 字符 → espeak IPA 音素串一步在 [com.meapet.mobile.tts.g2p.EnglishPhonemizer] 接缝后面的
 * [com.meapet.mobile.tts.g2p.EnglishG2p] 里（现为字母映射占位，espeak-ng 嵌入见 #179，换实现不动本类）。
 * 本类只管 id 张量进、波形出，JVM 单测整个跳过（依赖 native ORT）。
 *
 * session 懒加载（首次合成读 ~63MB），用后需 [close] 释放 native 内存。
 */
class PiperOnnxEngine(
    private val modelManager: TtsModelManager,
    private val fileName: String = DEFAULT_FILE_NAME
) {

    companion object {
        private const val TAG = "PiperOnnxEngine"
        const val DEFAULT_FILE_NAME = "en_us.onnx"
        private const val INPUT_IDS = "input"
        private const val INPUT_LENGTHS = "input_lengths"
        private const val INPUT_SCALES = "scales"
        private const val OUTPUT = "output"
        const val DEFAULT_SAMPLE_RATE = 22050
    }

    @Volatile
    private var session: OrtSession? = null

    private val env: OrtEnvironment by lazy { OrtEnvironment.getEnvironment() }

    /** 模型自报采样率；未加载或 metadata 缺席时回落 [DEFAULT_SAMPLE_RATE]。 */
    val sampleRate: Int
        get() {
            val s = session ?: return DEFAULT_SAMPLE_RATE
            return runCatching { s.metadata.customMetadata["sample_rate"]?.toInt() }
                .getOrNull() ?: DEFAULT_SAMPLE_RATE
        }

    private fun session(): OrtSession = synchronized(this) {
        session ?: run {
            modelManager.ensureNativeLoaded()
            val file = modelManager.modelFile(fileName)
            Log.i(TAG, "加载 piper ONNX 模型 $fileName (${file.length() / 1024 / 1024}MB)")
            env.createSession(file.absolutePath, OrtSession.SessionOptions()).also { session = it }
        }
    }

    /**
     * 音素 id → 波形（fp32）。
     *
     * @param scales 三个推理尺度，按模型文本输入的顺序喂（lessac：noise_scale / length_scale / noise_w）
     */
    fun run(ids: IntArray, scales: FloatArray): FloatArray {
        val sess = session()
        val n = ids.size.toLong()
        val inputTensor = OnnxTensor.createTensor(
            env, LongBuffer.wrap(LongArray(ids.size) { ids[it].toLong() }), longArrayOf(1, n)
        )
        val lengthsTensor = OnnxTensor.createTensor(
            env, LongBuffer.wrap(longArrayOf(n)), longArrayOf(1)
        )
        val scalesTensor = OnnxTensor.createTensor(
            env, FloatBuffer.wrap(scales), longArrayOf(scales.size.toLong())
        )
        inputTensor.use { i ->
            lengthsTensor.use { l ->
                scalesTensor.use { s ->
                    sess.run(mapOf(INPUT_IDS to i, INPUT_LENGTHS to l, INPUT_SCALES to s)).use { out ->
                        val t = out.get(OUTPUT).orElseThrow {
                            IllegalStateException("piper model has no output $OUTPUT")
                        } as OnnxTensor
                        val f = t.floatBuffer
                        val audio = FloatArray(f.remaining())
                        f.get(audio)
                        return audio
                    }
                }
            }
        }
    }

    fun close() = synchronized(this) {
        session?.close()
        session = null
    }
}
