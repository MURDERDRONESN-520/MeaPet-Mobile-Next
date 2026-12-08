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

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class StreamingTextPreviewTest {
    @Test
    fun `围栏在多个增量中拼接时内部记忆协议也不进入预览`() {
        val published = mutableListOf<String?>()
        var nanos = 0L
        val preview = StreamingTextPreview({ published += it }, { nanos })
        listOf("用户可见的答复", "\n``", "` meM", "ory-", "ops\n", "[{\"content\":\"internal\"}]\n```", "结束").forEach {
            preview.append(it)
            nanos += 100_000_000L
        }
        assertEquals(listOf("用户可见的答复"), published)
        preview.clear()
        assertEquals(listOf("用户可见的答复", null), published)
    }

    @Test
    fun `只有记忆协议正文时不发布预览气泡`() {
        val published = mutableListOf<String?>()
        val preview = StreamingTextPreview({ published += it }, { 0L })
        preview.append("```memory-ops\n[]\n```")
        preview.clear()
        assertTrue(published.isEmpty())
    }
}
