package com.meapet.mobile.tts

import android.util.Log
import com.meapet.mobile.tts.g2p.EnglishG2p
import com.meapet.mobile.tts.g2p.EnglishPhonemes
import com.meapet.mobile.tts.model.TtsModelManager

/**
 * piper（英文）语音路线（i18n L5-F，#178）。
 *
 * 一次完整的英文合成 = 字符清洗归一 → [EnglishPhonemizer]（现字母映射占位，#179
 * 换 espeak-ng）→ 音素 id（[EnglishPhonemes]，源自模型包 `.json` 的 `phoneme_id_map`）
 * → [PiperOnnxEngine] 单图推理。推理尺度取模型包 `.json` 的 `inference` 块
 * （lessac：0.667 / 1.0 / 0.8），语速档只乘 [EnglishPhonemes.scales] 中的
 * length_scale（下标 1），噪声尺度保持模型自报值。
 *
 * 模型包（`en_us.onnx` + `en_us.json`）缺席时 [isAvailable] 为 false——上层诚实跳过，
 * 不假装能念。
 */
class PiperVoice(private val modelManager: TtsModelManager) {

    companion object {
        private const val TAG = "PiperVoice"
    }

    @Volatile
    private var cached: Pair<EnglishPhonemes, PiperOnnxEngine>? = null

    /** 英文模型包两件是否齐（onnx 非空 + json 可解析出音素表）。 */
    fun isAvailable(): Boolean = runCatching { voice() }.isSuccess

    /** 就绪时模型自报采样率；未就绪/解析失败回落 piper lessac 的 22050。 */
    val sampleRate: Int
        get() = runCatching { voice().second.sampleRate }.getOrDefault(PiperOnnxEngine.DEFAULT_SAMPLE_RATE)

    /** 文本 → 波形（fp32）；无有效内容返回空数组。 */
    fun synthesize(text: String, lengthScale: Float): FloatArray {
        val (phonemes, engine) = voice()
        val symbols = EnglishG2p(EnglishG2p.onFallback(), phonemes).phonemize(text)
        if (symbols.isEmpty()) {
            Log.w(TAG, "英文 G2P 无有效音素（文本空白或全表外），跳过合成")
            return FloatArray(0)
        }
        val dropped = mutableListOf<String>()
        val ids = phonemes.toIds(symbols, dropped)
        if (ids.isEmpty()) {
            Log.w(TAG, "英文音素表缺 pad 符号，跳过合成")
            return FloatArray(0)
        }
        if (dropped.isNotEmpty()) {
            Log.w(TAG, "英文 G2P 产生 ${dropped.size} 个表外符号被丢弃: ${dropped.distinct()}")
        }
        // 模型 json 的 length_scale 是基线；语速档（用户设置）按倍率乘上去
        val base = phonemes.scales
        val scales = floatArrayOf(base[0], base[1] * lengthScale, base[2])
        return engine.run(ids, scales)
    }

    /** 释放 native session（删模型/导入新包时调用；下次合成按新文件懒加载重建）。 */
    fun closeEngine() {
        cached?.second?.close()
        cached = null
    }

    /** 懒加载音素表 + 引擎；包缺席或 json 损坏抛异常（[isAvailable] 的失败来源）。 */
    private fun voice(): Pair<EnglishPhonemes, PiperOnnxEngine> {
        cached?.let { return it }
        return synchronized(this) {
            cached ?: run {
                modelManager.ensureNativeLoaded()
                val json = modelManager.modelFile(TtsModelManager.EN_JSON_FILE)
                if (!json.exists() || json.length() == 0L) {
                    error("English TTS pack json missing: ${json.name}")
                }
                val phonemes = EnglishPhonemes.fromModelJson(json.readText())
                val engine = PiperOnnxEngine(modelManager)
                (phonemes to engine).also { cached = it }
            }
        }
    }
}
