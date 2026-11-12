package com.meapet.mobile.tts

import com.meapet.mobile.tts.g2p.EnglishG2p
import com.meapet.mobile.tts.g2p.EnglishPhonemes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 英文 piper 管线的纯 JVM 单测（i18n L5-F，#178）：音素表解析 + G2P 编排。
 *
 * 用 `en_US-lessac-medium` 实测 json 的裁剪片段钉住 id（`_`=0、`$`=2、空格=3、
 * `a`=14、`k`=13），防止「符号表顺序漂了」在合成侧才炸。不碰 native ORT。
 */
class EnglishG2pTest {

    /** 实测 2026-11-12 `en_us.json` 的裁剪形状（键即 piper 口径）。 */
    private val modelJson = """
        {
          "espeak": { "voice": "en-us" },
          "num_symbols": 256,
          "phoneme_id_map": {
            "_": [0],
            "^": [1],
            "$": [2],
            " ": [3],
            "a": [14],
            "k": [13],
            "b": [17],
            "d": [22],
            "e": [4],
            "t": [31]
          },
          "inference": { "noise_scale": 0.667, "length_scale": 1.0, "noise_w": 0.8 }
        }
    """.trimIndent()

    @Test
    fun `音素表按 phoneme_id_map 反查 id`() {
        val map = EnglishPhonemes.fromModelJson(modelJson)
        assertEquals("_", map.blank)
        assertEquals("$", map.sentenceEnd)
        assertEquals(" ", map.wordSpace)
        assertEquals(13, map.idOf("k"))
        assertEquals(14, map.idOf("a"))
        assertNull(map.idOf("zz"))
        assertEquals("en-us", map.espeakVoice)
    }

    @Test
    fun `scales 按 noise,length,noise_w 顺序且取 json 值`() {
        val scales = EnglishPhonemes.fromModelJson(modelJson).scales
        assertEquals(3, scales.size)
        assertEquals(0.667f, scales[0], 1e-4f)
        assertEquals(1.0f, scales[1], 1e-4f)
        assertEquals(0.8f, scales[2], 1e-4f)
    }

    @Test
    fun `toIds 产出 pad 夹音的序列`() {
        val map = EnglishPhonemes.fromModelJson(modelJson)
        val dropped = mutableListOf<String>()
        val ids = map.toIds(listOf("k", "a"), dropped)
        assertEquals(listOf(0, 13, 0, 14, 0), ids.toList())
        assertTrue(dropped.isEmpty())
    }

    @Test
    fun `归一化 小写 标点作词界 折叠空白`() {
        val g2p = EnglishG2p(EnglishG2p.onFallback(), EnglishPhonemes.fromModelJson(modelJson))
        assertEquals("hi there", g2p.normalize("Hi,   THERE!"))
        assertEquals("don t stop", g2p.normalize("Don't stop"))
    }

    @Test
    fun `空白或纯标点不产出音素`() {
        val g2p = EnglishG2p(EnglishG2p.onFallback(), EnglishPhonemes.fromModelJson(modelJson))
        assertTrue(g2p.phonemize("   ").isEmpty())
        assertTrue(g2p.phonemize("!!!").isEmpty())
    }

    @Test
    fun `句末补 sentenceEnd 且词间有空格符号`() {
        val g2p = EnglishG2p(EnglishG2p.onFallback(), EnglishPhonemes.fromModelJson(modelJson))
        val symbols = g2p.phonemize("hi")
        assertEquals("$", symbols.last())
        assertTrue(symbols.indexOf(" ") < symbols.indexOf("$"))
    }

    @Test
    fun `json 缺 phoneme_id_map 抛 IllegalArgumentException`() {
        runCatching { EnglishPhonemes.fromModelJson("""{"num_symbols":256}""") }
            .onSuccess { throw AssertionError("should fail") }
            .onFailure { assertTrue(it is IllegalArgumentException) }
    }
}
