package com.meapet.mobile.tts

import android.util.Log
import com.meapet.mobile.tts.g2p.TtsLanguage

/**
 * TTS 每语言合成策略（i18n L5-F #178；L5-G #179 英文换 Supertonic）：
 * 按 [TtsLanguage] 选路线，不做跨语种冒充。
 *
 * - [TtsLanguage.ZH] -> [vits]（四模块 VITS，中文模型四件就绪）；
 * - [TtsLanguage.EN] -> [supertonic]（Supertonic 四图端侧推理，纯码点前端、零 GPL 依赖；
 *   `supertonic/` 七件就绪）；
 * - [TtsLanguage.JA] -> 无引擎，[isAvailable] 恒 false、[synthesize] 返回空数组。
 *   调用方据此走「诚实不可用」分支（提示 / 静默），**不得**回落中文念日文。
 *
 * 就绪判定按路线各自的模型文件做，与用户语音开关无关。
 */
class TtsSynthesizer(
    private val vits: VitsSynthesizer,
    private val supertonic: SupertonicEngine
) {
    companion object {
        private const val TAG = "TtsSynthesizer"

        /** 播放器默认采样率（中文 VITS 22050）；英文 Supertonic 为 44100，见 [sampleRateFor]。 */
        const val SAMPLE_RATE = VitsSynthesizer.SAMPLE_RATE

        /** 合成度量的统一入口；中文四模块只用三个尺度（与 VitsSynthesizer 逐字段对齐）。 */
        data class SynthesisConfig(
            val noiseScale: Float = VitsSynthesizer.SynthesisConfig().noiseScale,
            val noiseScaleW: Float = VitsSynthesizer.SynthesisConfig().noiseScaleW,
            val lengthScale: Float = VitsSynthesizer.SynthesisConfig().lengthScale
        )
    }

    /** 该语种的波形采样率（播放器建 AudioTrack 用，中英不同率）。 */
    fun sampleRateFor(lang: TtsLanguage): Int = when (lang) {
        TtsLanguage.EN -> SupertonicEngine.SAMPLE_RATE
        else -> SAMPLE_RATE
    }

    /** 该语种当前是否有可用引擎（模型文件齐 + 路线存在）。 */
    fun isAvailable(lang: TtsLanguage): Boolean = when (lang) {
        TtsLanguage.ZH -> true
        TtsLanguage.EN -> supertonic.isAvailable()
        TtsLanguage.JA -> false
    }

    /**
     * 合成一段回复。
     *
     * @return 波形（采样率见 [sampleRateFor]）；路线不可用、或文本无有效内容时返回空数组
     *   （调用方据此不播、不改播放态）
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
        // UI 语速档沿用 lengthScale 语义（越大越慢，见 VoiceSettings 的 speed=1/lengthScale）；
        // Supertonic 口径是 duration/speed，换算 speed = 官方默认 1.05 / lengthScale。
        TtsLanguage.EN -> supertonic.synthesize(
            text,
            speed = SupertonicEngine.DEFAULT_SPEED / config.lengthScale.coerceIn(0.5f, 2.0f)
        )
        TtsLanguage.JA -> {
            Log.i(TAG, "日文语种无 TTS 引擎，不合成（不回落中文）")
            FloatArray(0)
        }
    }

    /** 释放两条路线的 native session（删模型/导入新包时调用）。 */
    fun closeEngine() {
        vits.closeEngine()
        supertonic.close()
    }
}
