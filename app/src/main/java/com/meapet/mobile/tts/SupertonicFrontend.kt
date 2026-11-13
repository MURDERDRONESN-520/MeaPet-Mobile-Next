package com.meapet.mobile.tts

import java.text.Normalizer

/**
 * Supertonic 英文文本前端（i18n L5-G #179）。
 *
 * 逐字移植 supertonic-py `UnicodeProcessor._preprocess_text`（lang=en 路径）：
 * NFKD → emoji 剥离 → 符号替换 → 表达式展开 → 标点贴边 → 引号去重 → 空白压缩 → 终止句点 → `<en>` 标签包裹。
 * 纯码点管线、无 G2P 词典——espeak-ng（GPL-3.0）依赖因此不存在，这正是采纳 Supertonic 的许可证理由。
 *
 * 与 Python 参考的两处已知差异（均在实测无碍路径上）：
 * - `\s` Java 只认 ASCII 空白；NFKD 已把常见 Unicode 空白（NBSP 等）规范化为普通空格；
 * - Python 按码点取 `ord` 后以 uint16 截断平面外字符、查表落 -1；本实现按 UTF-16 单元查表，
 *   平面外字符拆成两个代理单元（真实表该区段恒 -1，仅 id 个数不同）；
 *   emoji 已在上一步剥离，剩余平面外字符极少。
 */
object SupertonicFrontend {

    private const val LANG = "en"

    /** emoji 剥离（与参考实现同范围）。 */
    private val emojiPattern = Regex(
        "[\\x{1F600}-\\x{1F64F}\\x{1F300}-\\x{1F5FF}\\x{1F680}-\\x{1F6FF}" +
            "\\x{1F700}-\\x{1F77F}\\x{1F780}-\\x{1F7FF}\\x{1F800}-\\x{1F8FF}" +
            "\\x{1F900}-\\x{1F9FF}\\x{1FA00}-\\x{1FA6F}\\x{1FA70}-\\x{1FAFF}" +
            "\\x{2600}-\\x{26FF}\\x{2700}-\\x{27BF}]+"
    )

    /** 破折号/引号/竖线等替换（参考实现 replacements 表，字面替换、顺序无关）。 */
    private val replacements = arrayOf(
        "\u2013" to "-",   // –
        "\u2011" to "-",   // ‑
        "\u2014" to "-",   // —
        "_" to " ",
        "\u201C" to "\"",  // “
        "\u201D" to "\"",  // ”
        "\u2018" to "'",   // ‘
        "\u2019" to "'",   // ’
        "\u00B4" to "'",   // ´
        "`" to "'",
        "[" to " ",
        "]" to " ",
        "|" to " ",
        "/" to " ",
        "#" to " ",
        "\u2192" to " ",   // →
        "\u2190" to " "    // ←
    )

    /** ♥ ☆ ♡ © 及反斜杠剥离。 */
    private val specialPattern = Regex("[\\u2665\\u2606\\u2661\\u00A9\\\\]")

    /** 已知表达式展开（须在 "/" 替换之后、与参考实现同序）。 */
    private val exprReplacements = arrayOf(
        "@" to " at ",
        "e.g.," to "for example, ",
        "i.e.," to "that is, "
    )

    /** 标点贴边（参考实现逐条 re.sub，模式全是字面量）。 */
    private val spacingFixes = arrayOf(
        " ," to ",",
        " ." to ".",
        " !" to "!",
        " ?" to "?",
        " ;" to ";",
        " :" to ":",
        " '" to "'"
    )

    private val whitespacePattern = Regex("\\s+")

    /** 句末判定：以这些字符结尾则不再补句点。 */
    private val terminalPattern =
        Regex("[.!?;:,'\"')\\]}\\u2026\\u3002\\u300D\\u300F\\u3011\\u3009\\u300B\\u203A\\u00BB]$")

    /**
     * 预处理并包裹语言标签，得到待查表的最终串。
     * 空串/全 emoji 等退化输入照样得到 `<en></en>`（与参考实现一致），由调用方决定是否合成。
     */
    fun preprocess(text: String): String {
        var s = try {
            Normalizer.normalize(text, Normalizer.Form.NFKD)
        } catch (e: IllegalArgumentException) {
            text // 孤立代理对等坏输入：跳过规范化，其余步骤照常
        }
        s = emojiPattern.replace(s, "")
        for ((k, v) in replacements) s = s.replace(k, v)
        s = specialPattern.replace(s, "")
        for ((k, v) in exprReplacements) s = s.replace(k, v)
        for ((k, v) in spacingFixes) s = s.replace(k, v)
        while (s.contains("\"\"")) s = s.replace("\"\"", "\"")
        while (s.contains("''")) s = s.replace("''", "'")
        while (s.contains("``")) s = s.replace("``", "`")
        s = whitespacePattern.replace(s, " ").trim()
        if (!terminalPattern.containsMatchIn(s)) s += "."
        return "<$LANG>$s</$LANG>"
    }

    /**
     * 最终串 → 文本 id（int64 序列）。indexer 为 unicode_indexer.json 的 65536 项码点→id 表
     * （长度由加载方校验，UTF-16 单元恒在表内）；表外字符在真实表里值即 -1
     * （ONNX Gather 负索引回绕到 embedding 末行，官方实现同款行为，实测可用）。
     * 平面外字符按代理对两个单元分别查表（真实表该区段恒 -1；参考实现按码点截半也会落 -1，
     * 仅 id 个数不同——emoji 已在前一步剥离，剩余平面外字符极少）。
     */
    fun toCodepointIds(wrapped: String, indexer: ShortArray): LongArray {
        val out = LongArray(wrapped.length)
        for (i in wrapped.indices) out[i] = indexer[wrapped[i].code].toLong()
        return out
    }
}
