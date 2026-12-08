/*
 * Copyright 2026 FlexiAtom
 *
 * SPDX-License-Identifier: Apache-2.0
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
*/

package com.meapet.mobile.tts.text

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

/**
 * 朗读剥括号纯函数反证（tts-skip-parentheses）。
 * 范围：仅中英文小括号；嵌套整体剥、未闭合保留、方括号等非目标括号不剥。
 */
class TtsParenthesesSkipperTest {

    @Test
    fun `中文全角括号`() {
        assertEquals("你好世界", TtsParenthesesSkipper.strip("你好（注释）世界"))
    }

    @Test
    fun `英文半角括号`() {
        assertEquals("Hello world", TtsParenthesesSkipper.strip("Hello (note) world"))
    }

    @Test
    fun `中英文混排配对`() {
        assertEquals("你好世界", TtsParenthesesSkipper.strip("你好(note)世界"))
        assertEquals("Helloworld", TtsParenthesesSkipper.strip("Hello（注）world"))
    }

    @Test
    fun `嵌套整体剥除`() {
        assertEquals("前后", TtsParenthesesSkipper.strip("前（外层（内层）尾）后"))
    }

    @Test
    fun `多组括号`() {
        assertEquals("ABC", TtsParenthesesSkipper.strip("A(1)B（2）C"))
    }

    @Test
    fun `未闭合括号保留原文`() {
        val raw = "你好（没关上"
        assertEquals(raw, TtsParenthesesSkipper.strip(raw))
        assertEquals("你好)世界", TtsParenthesesSkipper.strip("你好)世界")) // 孤立右括号保留
    }

    @Test
    fun `非目标括号不剥`() {
        assertEquals("你好[注释]世界", TtsParenthesesSkipper.strip("你好[注释]世界"))
        assertEquals("你好《书名》世界", TtsParenthesesSkipper.strip("你好《书名》世界"))
        assertEquals("你好{花括号}世界", TtsParenthesesSkipper.strip("你好{花括号}世界"))
    }

    @Test
    fun `空括号剥除`() {
        assertEquals("你好世界", TtsParenthesesSkipper.strip("你好（）世界"))
    }

    @Test
    fun `无括号返回原引用`() {
        val raw = "今天天气不错"
        assertSame(raw, TtsParenthesesSkipper.strip(raw))
    }

    @Test
    fun `跨段降级_每段独立配对`() {
        // splitIntoSpeakChunks 按句切段后，跨段括号各自未闭合→保留（人裁接受跨段被念）
        assertEquals("第一段（没关上", TtsParenthesesSkipper.strip("第一段（没关上"))
        assertEquals("关上）第二段", TtsParenthesesSkipper.strip("关上）第二段"))
    }
}
