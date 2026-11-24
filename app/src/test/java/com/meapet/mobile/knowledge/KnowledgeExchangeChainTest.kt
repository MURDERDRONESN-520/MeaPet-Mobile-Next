package com.meapet.mobile.knowledge

import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/**
 * 知识库交换格式的单向版本链（data-forward-conversion-module）。
 *
 * 反证行「历史包导入」的 knowledge 部分：开发周期内出端的裸数组要读得回来；
 * 写侧出去的必须是带 `dataVersion` 的信封；比应用新的整包拒收。
 * 事件列编解码（encodeEvents/decodeEvents）是 Room 行内形状，不随信封走，一并钉住。
 */
class KnowledgeExchangeChainTest {

    private val legacyV1 = """
        [{"date":"2026-11-01","content":"旧形状的一天","summary":"旧形状",
          "events":[{"text":"无事","activity":"OTHER"}],
          "contentHash":"deadbeef","tone":"NEUTRAL"}]
    """.trimIndent()

    @Test
    fun legacyBareArrayUpgradesThroughTheChain() {
        val cards = KnowledgeSerialization.decode(legacyV1)
        assertEquals(1, cards.size)
        assertEquals("旧形状的一天", cards.first().content, "旧形状要读得出内容，不是升完就空")
        assertEquals("无事", cards.first().events.single().text)
    }

    @Test
    fun encodeWritesEnvelopeWithDataVersion() {
        val text = KnowledgeSerialization.encode(emptyList())
        assertTrue(text.contains("\"dataVersion\":2"), "写侧只写信封：$text")
        assertTrue(text.contains("\"cards\""))
    }

    @Test
    fun envelopeRoundTripsEveryField() {
        val cards = listOf(
            KnowledgeCard(
                date = "2026-11-22",
                content = "正文，带\"引号\"与\n换行",
                summary = "摘要",
                events = listOf(KnowledgeEvent(text = "事件一"), KnowledgeEvent(text = "事件二", hitCount = 3)),
                contentHash = KnowledgeSerialization.encodeEvents(emptyList()).length.toString(),
            ),
        )
        assertEquals(cards, KnowledgeSerialization.decode(KnowledgeSerialization.encode(cards)))
    }

    @Test
    fun tooNewEnvelopeIsRejectedWhole() {
        assertFailsWith<com.meapet.mobile.dataconv.FormatTooNewException> {
            KnowledgeSerialization.decode("""{"dataVersion":9,"cards":[]}""")
        }
    }

    @Test
    fun eventsColumnCodecStaysBareList() {
        val text = KnowledgeSerialization.encodeEvents(listOf(KnowledgeEvent(text = "列内事件")))
        assertTrue(text.trimStart().startsWith("["), "events 列是行内裸列表，不是信封：$text")
        assertEquals("列内事件", KnowledgeSerialization.decodeEvents(text).single().text)
    }
}
