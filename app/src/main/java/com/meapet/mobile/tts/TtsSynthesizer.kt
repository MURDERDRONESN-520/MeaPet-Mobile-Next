package com.meapet.mobile.tts

import android.util.Log
import com.meapet.mobile.tts.g2p.TtsLanguage

/**
 * TTS 每语言合成策略（i18n L5-F，#178）：按 [TtsLanguage] 选路线，不做跨语种冒充。
 *
 * - [TtsLanguage.ZH] -> [vits]（四模块 VITS，中文模型四件就绪）；
 * - [TtsLanguage.EN] -> [piper]（piper 整图，`en_us.onnx` + `en_us.json` 就绪）；
 * - [TtsLanguage.JA] -> 无引擎，[isAvailable] 恒 false、[synthesize] 返回空数组。
 *   调用方据此走「诚实不可用」分支（提示 / 静默），**不得**回落中文念日文。
 *
 * 就绪判定按路线各自的模型文件做，与用户语音开关无关。
 */
class TtsSynthesizer(
    private val vits: VitsSynthesizer,
    private val piper: PiperVoice
) {
    companion object {
        private const val TAG = "TtsSynthesizer"

        /** 播放器统一按此采样率建 AudioTrack（VITS 与 piper lessac 同为 22050）。 */
        const val SAMPLE_RATE = VitsSynthesizer.SAMPLE_RATE

        /** 合成度量的统一入口；中文四模块只用三个尺度（与 VitsSynthesizer 逐字段对齐）。 */
        data class SynthesisConfig(
            val noiseScale: Float = VitsSynthesizer.SynthesisConfig().noiseScale,
            val noiseScaleW: Float = VitsSynthesizer.SynthesisConfig().noiseScaleW,
            val lengthScale: Float = VitsSynthesizer.SynthesisConfig().lengthScale
        )
    }

    /** 该语种当前是否有可用引擎（模型文件齐 + 路线存在）。 */
    fun isAvailable(lang: TtsLanguage): Boolean = when (lang) {
        TtsLanguage.ZH -> true
        TtsLanguage.EN -> piper.isAvailable()
        TtsLanguage.JA -> false
    }

    /**
     * 合成一段回复。
     *
     * @return 波形；路线不可用、或文本无有效内容时返回空数组（调用方据此不播、不改播放态）
     */
    fun synthesize(
        text: String,
        lang: TtsLanguage,
        config: SynthesisConfig = SynthesisConfig()
    ): FloatArray = when (lang) {
        TtsLanguage.ZH -> vits.synthesize(
            text,
            TtsLanguage.ZH,
            VitsSynthesizer.SynthesisConfig(
                noiseScale = config.noiseScale,
                noiseScaleW = config.noiseScaleW,
                lengthScale = config.lengthScale
            )
        )
        TtsLanguage.EN -> piper.synthesize(text, config.lengthScale)
        TtsLanguage.JA -> {
            Log.i(TAG, "日文语种无 TTS 引擎，不合成（不回落中文）")
            FloatArray(0)
        }
    }

    /** 释放两条路线的 native session（删模型/导入新包时调用）。 */
    fun closeEngine() {
        vits.closeEngine()
        piper.closeEngine()
    }
}
