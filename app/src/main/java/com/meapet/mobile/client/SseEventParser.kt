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

import java.io.ByteArrayOutputStream
import java.io.IOException

internal fun String?.isEventStream(): Boolean =
    this?.substringBefore(';')?.trim()?.equals("text/event-stream", ignoreCase = true) == true

/** 一个由空行终止的 SSE 事件；保留 event 名，某些协议在此报告错误。 */
data class SseEvent(val data: String, val name: String? = null)

/** 按响应字节增量分帧：兼容 LF/CRLF/CR、多行 data、注释和首行 UTF-8 BOM。 */
internal class SseEventParser(private val onEvent: (SseEvent) -> Unit) {
    private val line = ByteArrayOutputStream()
    private val data = StringBuilder()
    private var eventName: String? = null
    private var firstLine = true
    private var skipLf = false
    private var eventBytes = 0

    fun feed(bytes: ByteArray, count: Int) {
        for (i in 0 until count) {
            val byte = bytes[i].toInt() and 0xff
            if (skipLf) {
                skipLf = false
                if (byte == 10) continue
            }
            when (byte) {
                13, 10 -> {
                    skipLf = byte == 13
                    readLine()
                }
                else -> {
                    // 单事件过大时停止，不因坏端点无限积累未结束的行或事件。
                    if (++eventBytes > MAX_EVENT_BYTES) throw IOException("SSE event too large")
                    line.write(byte)
                }
            }
        }
        // EOF 不是空行；未明确终止的最后一帧不会被派发。
    }

    private fun readLine() {
        var text = line.toByteArray().decodeToString()
        line.reset()
        if (firstLine) {
            firstLine = false
            text = text.removePrefix("\uFEFF")
        }
        if (text.isEmpty()) {
            val event = if (data.isNotEmpty()) SseEvent(data.dropLast(1).toString(), eventName) else null
            data.clear()
            eventName = null
            eventBytes = 0
            event?.let(onEvent)
            return
        }
        if (text[0] == ':') return
        val separator = text.indexOf(':')
        val field = if (separator < 0) text else text.substring(0, separator)
        val value = if (separator < 0) "" else text.substring(separator + 1).removePrefix(" ")
        when (field) {
            "data" -> {
                if (data.length >= MAX_EVENT_BYTES) throw IOException("SSE event too large")
                data.append(value).append('\n')
            }
            "event" -> eventName = value.takeIf { it.isNotEmpty() }
        }
    }

    private companion object {
        const val MAX_EVENT_BYTES = 8 * 1024 * 1024
    }
}
