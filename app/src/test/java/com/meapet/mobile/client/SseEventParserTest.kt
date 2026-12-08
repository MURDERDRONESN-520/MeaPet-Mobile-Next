/*
 * Copyright (c) 2026 FlexiAtom
 * Copyright (c) 2026 MuXue
 *
 * SPDX-License-Identifier: MIT
 *
 * Permission is hereby granted, free of charge, to any person obtaining a copy
 * of this software and associated documentation files (the "Software"), to deal
 * in the Software without restriction, including without limitation the rights
 * to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
 * copies of the Software, and to permit persons to whom the Software is
 * furnished to do so, subject to the following conditions:
 *
 * The above copyright notice and this permission notice shall be included in all
 * copies or substantial portions of the Software.
 *
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
 * IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
 * FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
 * AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
 * LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
 * OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
 * SOFTWARE.
*/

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
