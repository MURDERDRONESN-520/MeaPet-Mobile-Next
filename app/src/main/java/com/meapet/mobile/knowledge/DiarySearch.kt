package com.meapet.mobile.knowledge

import kotlin.math.ln

/**
 * 日记搜索的纯逻辑（diary-search，2026-11-25 人裁三项）。
 *
 * ## 设计（参照 evidence/diary-search/01，Fuse.js Token Search 形状）
 * - **切开搜**：查询按空格/标点切成词项；CJK 无空格，用重叠 bigram 兜底（不引分词词典）；
 * - **逐词独立匹配**：每词在"正文 + 摘要 + 事件文本 + 日期"上做大小写不敏感子串匹配；
 * - **默认 OR**：命中任一词项即返回（3 词命中 2 个也返回，只是排后面）——比整句字面匹配召回高；
 * - **IDF 加权**：稀有词贡献更大；命中词数 + IDF 共同决定排序；
 * - **空日仅按日期命中**：空日无正文，只有日期可搜——搜 `2026-11-20` 可直达空日并补录。
 *
 * 纯函数、无 IO、无嵌入包依赖——端侧毫秒级，可在输入时边打边搜。
 */
object DiarySearch {

    /** 一条搜索结果。 */
    data class Result(
        val card: KnowledgeCard,
        val score: Double,
        /** 命中的词项（UI 高亮用）。 */
        val matchedTerms: List<String>,
        /** 是否空日（UI 显示不同图标/文案，点进去走补录）。 */
        val isIdle: Boolean,
    )

    /**
     * 切词：空白/标点分隔；每段若是纯 CJK 且长度≥2，切成重叠 bigram；长度1保留单字。
     * 例："海边 贝壳" → [海边, 贝壳]；"散步" → [散步]；"今天天气" → [今天, 天气]。
     */
    internal fun tokenize(query: String): List<String> {
        val segments = query.lowercase().split(Regex("[\\s,，。.!！?？/、;；:：]+")).filter { it.isNotBlank() }
        val out = mutableListOf<String>()
        for (seg in segments) {
            val chars = seg.toList()
            if (chars.size >= 2 && chars.all { isCjk(it) }) {
                for (i in 0 until chars.size - 1) out += "${chars[i]}${chars[i + 1]}"
            } else {
                out += seg
            }
        }
        return out.distinct()
    }

    private fun isCjk(c: Char): Boolean =
        c in '\u4e00'..'\u9fff' || c in '\u3400'..'\u4dbf' || c in '\u3040'..'\u30ff'

    /** 可搜文本：正文 + 摘要 + 事件文本 + 日期（ISO 原样 + 年月日点分）。 */
    private fun searchableText(card: KnowledgeCard): String = buildString {
        append(card.content).append(' ')
        append(card.summary).append(' ')
        card.events.forEach { append(it.text).append(' ') }
        append(card.date).append(' ')
        append(card.date.replace('-', '.'))
    }.lowercase()

    /**
     * 搜索。
     * @param cards 全部天记录（有内容的；空日由调用方以虚拟卡形式传入，仅 date/content 有值）
     * @param query 用户输入
     */
    /**
     * 从 query 提取完整日期（YYYY-MM-DD / YYYY.MM.DD）。
     * 空日只有日期一个字段，必须要求完整字段精确匹配——否则 `2026`、`11` 甚至
     * `../../../../tmp/s4.png` 这类乱输入里的数字都会"穿越"命中一堆空日。
     */
    internal fun fullDatesIn(query: String): Set<String> {
        val regex = Regex("\\b(\\d{4})[-.](\\d{2})[-.](\\d{2})\\b")
        return regex.findAll(query).map { m ->
            "${m.groupValues[1]}-${m.groupValues[2]}-${m.groupValues[3]}"
        }.toSet()
    }

    fun search(cards: List<KnowledgeCard>, query: String): List<Result> {
        val terms = tokenize(query)
        if (terms.isEmpty()) return emptyList()

        // 空日的闸门：只有 query 含完整日期，空日才可能命中（且必须精确等于该日）
        val exactDates = fullDatesIn(query)

        // IDF：docFreq = 含该词的卡数；稀有词权重高（Fuse.js/BM25 同款公式）
        val texts = cards.map { searchableText(it) }
        val n = cards.size.coerceAtLeast(1)
        val idf = terms.associateWith { term ->
            val df = texts.count { term in it }.coerceAtLeast(1)
            ln(1.0 + (n - df + 0.5) / (df + 0.5))
        }

        return cards.mapIndexedNotNull { index, card ->
            val isIdle = card.content.isBlank() || card.content == "今日无事。"
            val text = texts[index]
            val hits = terms.filter { it in text }
            if (hits.isEmpty()) return@mapIndexedNotNull null
            // 空日：必须完整日期精确命中；真实日记：保持宽松 OR
            if (isIdle && card.date !in exactDates) return@mapIndexedNotNull null
            val score = hits.sumOf { idf[it] ?: 0.0 } + hits.size * 0.1
            Result(
                card = card,
                score = score,
                matchedTerms = hits,
                isIdle = isIdle,
            )
        }.sortedByDescending { it.score }
    }
}
