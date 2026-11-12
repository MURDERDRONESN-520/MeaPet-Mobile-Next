package com.meapet.mobile.tts.g2p

import com.meapet.mobile.i18n.AiLanguage

/**
 * 一种语言的音素 → id 映射（i18n L5-F，#178）。
 *
 * 中文（[SymbolTable]）是项目自定的 68 符号表；英文走 piper 口径：id 就取自模型包自带
 * `.json` 的 `phoneme_id_map`（[EnglishPhonemes]）——与训练/导出口径逐 id 对齐，
 * 和 [SymbolTable]「顺序即 ID」同一铁律：换表即喂错 ID、合成崩坏。
 *
 * 本类只管「符号表常量 + id 换算」，不做字符 → 音素：那一步在 [com.meapet.mobile.tts.LanguagePack]
 * 的 `phonemize` 接缝后面（现按词典+拼读规则，后续 espeak-ng 嵌入，见 #179）。
 */
interface PhonemeMap {

    /** 该映射服务的语种。 */
    val language: AiLanguage

    /** 0 号 pad 符号（piper 模型为 `_`）。 */
    val blank: String

    /** 句末停顿符号（piper 为 `$`）。 */
    val sentenceEnd: String

    /** 词间停顿符号（piper 为空格）。 */
    val wordSpace: String

    /** 符号 → id；不在表内返回 null。 */
    fun idOf(symbol: String): Int?

    /**
     * 音素串 → 带 pad 的 id 序列：`pad p1 pad p2 pad …`。
     *
     * - blank 不在表内（模型文件坏了）→ 返回空数组，调用方走「无有效内容」档，不合成；
     * - 表外符号（重音边界、变体音符等）就地丢弃并收进 [dropped]，供调用方记日志。
     */
    fun toIds(phonemes: List<String>, dropped: MutableList<String> = mutableListOf()): IntArray {
        val blankId = idOf(blank) ?: return IntArray(0)
        val ids = ArrayList<Int>(phonemes.size * 2 + 1)
        ids.add(blankId)
        for (p in phonemes) {
            val id = idOf(p)
            if (id == null) {
                dropped.add(p)
                continue
            }
            ids.add(id)
            ids.add(blankId)
        }
        return ids.toIntArray()
    }
}
