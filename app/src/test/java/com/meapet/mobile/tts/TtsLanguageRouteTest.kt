package com.meapet.mobile.tts

import com.meapet.mobile.i18n.AiLanguage
import com.meapet.mobile.tts.g2p.TtsLanguage
import com.meapet.mobile.tts.model.TtsModelManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever

/**
 * TTS 每语言策略的纯 JVM 单测（i18n L5-F，#178）。
 *
 * 钉住三件事：
 * - 会话语种 → 发音语种一一映射，日文不得回退中文；
 * - 日文无引擎：路线不可用、不合成、不碰任何别的引擎（不假装能念）；
 * - 中文/英文各走各的路线（路由不串线）。
 *
 * 两个引擎都 mock，不碰 native ORT。
 */
class TtsLanguageRouteTest {

    private val vits: VitsSynthesizer = mock()
    private val piper: PiperVoice = mock()
    private val synthesizer = TtsSynthesizer(vits, piper)

    @Test
    fun `会话语种映射到发音语种`() {
        assertEquals(TtsLanguage.ZH, TtsLanguage.fromAi(AiLanguage.ZH))
        assertEquals(TtsLanguage.EN, TtsLanguage.fromAi(AiLanguage.EN))
        assertEquals(TtsLanguage.JA, TtsLanguage.fromAi(AiLanguage.JA))
    }

    @Test
    fun `日文无引擎 不可用且不合成 不退中文`() {
        whenever(piper.isAvailable()).thenReturn(true)
        assertFalse(synthesizer.isAvailable(TtsLanguage.JA))
        assertTrue(synthesizer.synthesize("こんにちは", TtsLanguage.JA).isEmpty())
        verify(vits, never()).synthesize(org.mockito.kotlin.any(), org.mockito.kotlin.any(), org.mockito.kotlin.any())
        verify(piper, never()).synthesize(org.mockito.kotlin.any(), org.mockito.kotlin.any())
    }

    @Test
    fun `英文走 piper 且语速档只改 lengthScale`() {
        whenever(piper.isAvailable()).thenReturn(true)
        whenever(piper.synthesize("hello", 0.9f)).thenReturn(floatArrayOf(0.1f))
        assertTrue(synthesizer.isAvailable(TtsLanguage.EN))
        val audio = synthesizer.synthesize(
            "hello", TtsLanguage.EN,
            TtsSynthesizer.Companion.SynthesisConfig(lengthScale = 0.9f)
        )
        assertEquals(1, audio.size)
        verify(piper).synthesize("hello", 0.9f)
    }

    @Test
    fun `中文走 vits 不碰 piper`() {
        whenever(vits.synthesize(org.mockito.kotlin.any(), org.mockito.kotlin.eq(TtsLanguage.ZH), org.mockito.kotlin.any()))
            .thenReturn(floatArrayOf(0.2f))
        val audio = synthesizer.synthesize(
            "你好", TtsLanguage.ZH,
            TtsSynthesizer.Companion.SynthesisConfig(lengthScale = 1.2f)
        )
        assertEquals(floatArrayOf(0.2f).toList(), audio.toList())
        verify(piper, never()).synthesize(org.mockito.kotlin.any(), org.mockito.kotlin.any())
    }

    @Test
    fun `英文包与中文包文件清单不相交`() {
        // 包就绪判定按各自文件清单，两份清单不相交
        val zh = TtsModelManager.REQUIRED_MODEL_FILES.toSet()
        val en = TtsModelManager.EN_REQUIRED_FILES.toSet()
        assertTrue(zh.intersect(en).isEmpty())
        assertEquals(setOf("en_us.onnx", "en_us.json"), en)
    }
}
