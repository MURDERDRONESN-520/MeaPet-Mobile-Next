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

package com.meapet.mobile.tts.translation

import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/**
 * Hy-MT3 tokenizer 与 PC 对拍（~/rust/hymt3-onnx 与 Python genai 0.20 已逐 id 一致）。
 * token id 不匹配 → 整个翻译错，这是 fa-screen-translate 的地基断言。
 *
 * tokenizer.json 不进仓，默认取 ~/models/tencent/Hy-MT3-1.8B-ONNX/tokenizer.json，
 * 可用系统属性 meapet.test.hyMtTokenizerPath 覆盖；文件不在时跳过不失败。
 */
class HyMtTokenizerTest {

    private val tokenizerPath: String =
        System.getProperty("meapet.test.hyMtTokenizerPath")
            ?: (System.getProperty("user.home") + "/models/tencent/Hy-MT3-1.8B-ONNX/tokenizer.json")

    private val tok: HyMtTokenizer by lazy {
        val p = File(tokenizerPath)
        assumeTrue("本地无 tokenizer.json（$tokenizerPath）——对拍装置缺失，跳过", p.isFile)
        HyMtTokenizer.fromJson(p.readBytes())
    }

    @Test
    fun promptIdsMatchPc() {
        val text = "把下面的中文翻译成英文，只输出译文：\n这个软件的语音识别功能需要在设置里开启。"
        val user = tok.encode(text)
        val prompt = tok.buildPrompt(user)
        val expected = listOf(
            120000, 120006, 53030, 11015, 9145, 14775, 270, 1537, 8287, 50445,
            1498, 1457, 76276, 23965, 9977, 2666, 19023, 4145, 1337, 15968, 292, 120007,
        )
        assertEquals(expected, prompt)
    }

    @Test
    fun specialTokenIds() {
        assertEquals(120000, tok.tokenToId("<｜hy_begin▁of▁sentence｜>"))
        assertEquals(120006, tok.tokenToId("<｜hy_User｜>"))
        assertEquals(120007, tok.tokenToId("<｜hy_Assistant｜>"))
    }
}
