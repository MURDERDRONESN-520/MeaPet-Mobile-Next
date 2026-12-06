package com.meapet.mobile.client

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SseEventParserTest {
    @Test
    fun `完整事件即派发并兼容随意的 UTF8 与 CRLF 分块`() {
        val events = mutableListOf<SseEvent>()
        val parser = SseEventParser { events += it }
        val first = "\uFEFF: ping\r\nevent: sample\r\ndata: 你🙂\r\ndata: 第二行\r\n".encodeToByteArray()
        first.forEach { parser.feed(byteArrayOf(it), 1) }
        assertTrue("空行到来前不能派发", events.isEmpty())

        parser.feed(byteArrayOf(13), 1)
        assertEquals(listOf(SseEvent("你🙂\n第二行", "sample")), events)
        val next = "\nid: ignored\ndata: 下一条\n\n".encodeToByteArray()
        parser.feed(next, next.size)
        assertEquals(listOf(SseEvent("你🙂\n第二行", "sample"), SseEvent("下一条")), events)
    }

    @Test
    fun `已有 data 行但没有空行时不派发尾帧`() {
        val events = mutableListOf<SseEvent>()
        val parser = SseEventParser { events += it }
        val bytes = "data: 第一条\r\rdata: [DONE]\n".encodeToByteArray()
        parser.feed(bytes, bytes.size)
        assertEquals(listOf(SseEvent("第一条")), events)
    }

    @Test
    fun `没有 data 的注释事件不派发且 event 名不会串到下一帧`() {
        val events = mutableListOf<SseEvent>()
        val parser = SseEventParser { events += it }
        val bytes = "event: error\n: keep alive\n\ndata:  value\n\n".encodeToByteArray()
        parser.feed(bytes, bytes.size)
        assertEquals(listOf(SseEvent(" value")), events)
    }
}
