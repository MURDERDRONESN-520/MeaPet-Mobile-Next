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

package com.meapet.mobile.chat.pipeline

/** 只积累有限的可见草稿；完成回复仍由独立的结果聚合器处理。 */
internal class StreamingTextPreview(
    private val publish: (String?) -> Unit,
    private val nowNanos: () -> Long = System::nanoTime,
) {
    private val buffer = StringBuilder()
    private var previous: String? = null
    private var lastPublishedAt: Long? = null
    private var fenced = false

    fun append(delta: String) {
        if (fenced || buffer.length >= MAX_PREVIEW_CHARS || delta.isEmpty()) return
        buffer.append(delta, 0, minOf(delta.length, MAX_PREVIEW_CHARS - buffer.length))
        val now = nowNanos()
        if (lastPublishedAt?.let { now - it < UPDATE_INTERVAL_NANOS } == true) return

        val text = buffer.toString()
        val fenceStart = memoryFence.find(text)?.range?.first
        if (fenceStart != null) fenced = true
        // 暂扣可能被下一个增量补全的围栏，防止中间状态短暂显示内部记忆块。
        val end = fenceStart ?: partialMemoryFenceStart(text)
        val visible = text.substring(0, end).trimEnd().takeIf(String::isNotBlank)
        if (visible != previous) {
            previous = visible
            lastPublishedAt = now
            publish(visible)
        }
    }

    fun clear() {
        if (previous != null) publish(null)
    }

    private fun partialMemoryFenceStart(text: String): Int {
        val fenceStart = text.lastIndexOf("```")
        if (fenceStart >= 0) {
            val tail = text.substring(fenceStart + 3).trimStart(' ', '\t')
            if ("memory-ops".startsWith(tail, ignoreCase = true)) return fenceStart
        }
        return when {
            text.endsWith("``") -> text.length - 2
            text.endsWith('`') -> text.length - 1
            else -> text.length
        }
    }

    private companion object {
        val memoryFence = Regex("```[ \\t]*memory-ops", RegexOption.IGNORE_CASE)
        const val MAX_PREVIEW_CHARS = 24_000
        const val UPDATE_INTERVAL_NANOS = 48_000_000L
    }
}
