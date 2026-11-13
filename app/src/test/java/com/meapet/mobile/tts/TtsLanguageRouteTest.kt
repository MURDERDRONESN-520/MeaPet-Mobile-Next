package com.meapet.mobile.tts

import com.meapet.mobile.i18n.AiLanguage
import com.meapet.mobile.tts.g2p.TtsLanguage
import com.meapet.mobile.tts.model.TtsModelManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever

/**
 * TTS 每语言策略的纯 JVM 单测（i18n L5-F #178；L5-G #179 英文换 Supertonic）。
 *
 * 钉住四件事：
 * - 会话语种 → 发音语种一一映射，日文不得回退中文；
 * - 日文无引擎：路线不可用、不合成、不碰任何别的引擎（不假装能念）；
 * - 中文/英文各走各的路线（路由不串线），UI 语速档 lengthScale（越大越慢）
 *   换算成 Supertonic 的 speed（越大越快）：speed = 1.05 / clamp(lengthScale, 0.5, 2)；
 * - 中英两包文件清单不相交、采样率各随语种。
 *
 * 两个引擎都 mock，不碰 native ORT。
 */
class TtsLanguageRouteTest {

    private val vits: VitsSynthesizer = mock()
    private val supertonic: SupertonicEngine = mock()
    private val synthesizer = TtsSynthesizer(vits, supertonic)

    @Test
    fun `会话语种映射到发音语种`() {
        assertEquals(TtsLanguage.ZH, TtsLanguage.fromAi(AiLanguage.ZH))
        assertEquals(TtsLanguage.EN, TtsLanguage.fromAi(AiLanguage.EN))
        assertEquals(TtsLanguage.JA, TtsLanguage.fromAi(AiLanguage.JA))
    }

    @Test
    fun `日文无引擎 不可用且不合成 不退中文`() {
        whenever(supertonic.isAvailable()).thenReturn(true)
        assertFalse(synthesizer.isAvailable(TtsLanguage.JA))
        assertTrue(synthesizer.synthesize("こんにちは", TtsLanguage.JA).isEmpty())
        verify(vits, never()).synthesize(any(), any(), any())
        verify(supertonic, never()).synthesize(any(), any())
    }

    @Test
    fun `英文走 Supertonic 且默认语速档映射为官方 speed`() {
        val speed = SupertonicEngine.DEFAULT_SPEED / 1.0f
        whenever(supertonic.isAvailable()).thenReturn(true)
        whenever(supertonic.synthesize("hello", speed)).thenReturn(floatArrayOf(0.1f))
        assertTrue(synthesizer.isAvailable(TtsLanguage.EN))
        val audio = synthesizer.synthesize(
            "hello", TtsLanguage.EN,
            TtsSynthesizer.Companion.SynthesisConfig(lengthScale = 1.0f)
        )
        assertEquals(1, audio.size)
        verify(supertonic).synthesize("hello", speed)
    }

    @Test
    fun `语速档换算 慢档变小 speed 超界先钳位`() {
        // lengthScale 0.875（更快）→ speed 变大；3.0 超上界 → 先钳到 2.0 再换算
        val fast = SupertonicEngine.DEFAULT_SPEED / 0.875f
        val clamped = SupertonicEngine.DEFAULT_SPEED / 2.0f
        whenever(supertonic.synthesize(any(), any())).thenReturn(FloatArray(0))
        synthesizer.synthesize("x", TtsLanguage.EN, TtsSynthesizer.Companion.SynthesisConfig(lengthScale = 0.875f))
        verify(supertonic).synthesize("x", fast)
        synthesizer.synthesize("y", TtsLanguage.EN, TtsSynthesizer.Companion.SynthesisConfig(lengthScale = 3.0f))
        verify(supertonic).synthesize("y", clamped)
    }

    @Test
    fun `中文走 vits 不碰 supertonic`() {
        whenever(
            vits.synthesize(any(), any(), any())
        ).thenReturn(floatArrayOf(0.2f))
        val audio = synthesizer.synthesize(
            "你好", TtsLanguage.ZH,
            TtsSynthesizer.Companion.SynthesisConfig(lengthScale = 1.2f)
        )
        assertEquals(floatArrayOf(0.2f).toList(), audio.toList())
        verify(supertonic, never()).synthesize(any(), any())
    }

    @Test
    fun `采样率随语种 中文22050 英文44100`() {
        assertEquals(VitsSynthesizer.SAMPLE_RATE, synthesizer.sampleRateFor(TtsLanguage.ZH))
        assertEquals(SupertonicEngine.SAMPLE_RATE, synthesizer.sampleRateFor(TtsLanguage.EN))
        assertEquals(VitsSynthesizer.SAMPLE_RATE, synthesizer.sampleRateFor(TtsLanguage.JA))
    }

    @Test
    fun `英文包与中文包文件清单不相交`() {
        // 包就绪判定按各自文件清单，两份清单不相交
        val zh = TtsModelManager.REQUIRED_MODEL_FILES.toSet()
        val en = TtsModelManager.ST_REQUIRED_FILES.toSet()
        assertTrue(zh.intersect(en).isEmpty())
        assertEquals(7, en.size)
        assertTrue("supertonic/voice_styles/M1.json" in en)
        assertTrue("supertonic/unicode_indexer.json" in en)
    }
}
