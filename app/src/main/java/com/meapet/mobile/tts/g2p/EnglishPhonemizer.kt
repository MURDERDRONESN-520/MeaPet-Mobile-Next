package com.meapet.mobile.tts.g2p

/**
 * 英文「文本 → 音素串」的接缝（i18n L5-F，#178）。
 *
 * piper 模型的输入是语音音素序列而不是字面。字符 → 音素这一步原本是 espeak-ng 的活，
 * 本项目把它拆成独立一层：
 *
 * - 现阶段 [EnglishG2p.onFallback] 用字母映射近似（JVM 可测、无原生依赖）；
 * - #179 嵌入 espeak-ng 后换一个实现接进来，[com.meapet.mobile.tts.PiperOnnxEngine]
 *   与 [EnglishG2p] 的 id 换算都不动。
 *
 * 实现不得抛异常：认不出的字符降级为停顿或跳过由实现自己决定。
 * 「念不念得出来」的边界在 [com.meapet.mobile.tts.TtsManager] 的语种策略层，不在这里。
 */
fun interface EnglishPhonemizer {

    /**
     * @param normalized 已小写、非字母数字已归一为空格并折叠空白的正文
     * @return 音素串（每个元素应能在 [EnglishPhonemes.idOf] 查到；查不到的由 map 丢弃）
     */
    fun phonemize(normalized: String): List<String>
}

/**
 * 英文 G2P 编排（i18n L5-F，#178）：清洗 → [EnglishPhonemizer] → 音素串。
 *
 * 与 [G2pProcessor]（中文）同形：只产音素串，id 换算归 [PhonemeMap]。
 * 词间插空格（piper 的 id 3）作停顿，句末追加 `$`（id 2）；空格与 `$` 来自模型
 * 的 `phoneme_id_map`，不在代码里另写一份。
 */
class EnglishG2p(
    private val phonemizer: EnglishPhonemizer,
    private val map: EnglishPhonemes
) {

    /**
     * 文本 → 音素串；空文本、或全部词都拼不出符号时返回空列表（调用方不合成）。
     * 词间/句末符号同样只在模型确实有此符号时才插（防模型变体把 3/2 号挪走）。
     */
    fun phonemize(text: String): List<String> {
        val inWords = phonemizer.phonemize(normalize(text)).filter { it != map.wordSpace }
        if (inWords.isEmpty()) return emptyList()
        val withSpace = insertWordSpaces(inWords)
        return if (map.idOf(map.sentenceEnd) != null) withSpace + map.sentenceEnd else withSpace
    }

    /** 小写；字母数字与空白保留，其余一律当词界，空白折叠（合并连续停顿）。 */
    internal fun normalize(text: String): String {
        val sb = StringBuilder(text.length)
        var pendingSpace = false
        for (c in text.lowercase()) {
            if (c.isLetterOrDigit()) {
                if (pendingSpace) sb.append(' ')
                pendingSpace = false
                sb.append(c)
            } else {
                pendingSpace = true
            }
        }
        return sb.toString()
    }

    private fun insertWordSpaces(symbols: List<String>): List<String> =
        if (map.idOf(map.wordSpace) == null) symbols
        else symbols.flatMapIndexed { i, s -> if (i == 0) listOf(s) else listOf(map.wordSpace, s) }

    /** 兜底：按字母逐字映射（#179 前的占位机，精度问题归 #179）。 */
    companion object {
        private val LETTER = mapOf(
            'a' to "a", 'b' to "b", 'c' to "k", 'd' to "d", 'e' to "e", 'f' to "f",
            'g' to "g", 'h' to "h", 'i' to "i", 'j' to "dʒ", 'k' to "k", 'l' to "l",
            'm' to "m", 'n' to "n", 'o' to "o", 'p' to "p", 'q' to "k", 'r' to "r",
            's' to "s", 't' to "t", 'u' to "u", 'v' to "v", 'w' to "w", 'x' to "ks",
            'y' to "j", 'z' to "z"
        )

        fun onFallback(): EnglishPhonemizer = EnglishPhonemizer { normalized ->
            normalized.map { c ->
                when {
                    c == ' ' -> listOf(" ")
                    else -> listOfNotNull(LETTER[c])
                }
            }.flatten()
        }
    }
}
