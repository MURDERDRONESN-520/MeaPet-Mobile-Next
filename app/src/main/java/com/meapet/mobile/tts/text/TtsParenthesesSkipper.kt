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

/**
 * 朗读文本剥括号：把中英文小括号及其内容从合成输入里去掉（tts-skip-parentheses）。
 *
 * 范围（人裁 2026-11-27）：只处理中文全角 `（）` 与英文半角 `()`，不含方括号/书名号/花括号。
 * 规则：
 * - 嵌套整体剥除（含内层）；
 * - 未闭合的左括号保留原文（宁可念出也不误吞正文）；
 * - 中英文左右括号统一栈配对（`(中文)` 与 `（English）` 都算闭合——混排文本里更宽容）；
 * - 按段独立处理：`splitIntoSpeakChunks` 已按句切段，跨段括号各自看到未闭合 → 保留原文
 *   （人裁明确接受"跨段被念"）。
 *
 * 纯函数、无状态，便于单测；只在开关打开时由 [com.meapet.mobile.tts.TtsManager] 调用。
 */
object TtsParenthesesSkipper {

    /**
     * 去掉所有**闭合**的小括号区间；未闭合的左括号与其后文本原样保留。
     * 输入不含目标括号时返回原串（同一个引用），避免无谓分配。
     */
    fun strip(text: String): String {
        if (text.isEmpty()) return text
        val opens = setOf('(', '（')
        val closes = setOf(')', '）')
        if (text.none { it in opens || it in closes }) return text

        val stack = ArrayDeque<Int>() // 左括号下标
        val ranges = mutableListOf<Pair<Int, Int>>() // 待剥区间 [start, endExclusive)
        for (i in text.indices) {
            val c = text[i]
            when {
                c in opens -> stack.addLast(i)
                c in closes && stack.isNotEmpty() -> {
                    val start = stack.removeLast()
                    ranges += start to i + 1
                }
            }
        }
        if (ranges.isEmpty()) return text

        // 按起点升序：外层在前，内层区间被外层覆盖后跳过（配对顺序是内层先，不能直接遍历）
        val sorted = ranges.sortedBy { it.first }
        val sb = StringBuilder(text.length)
        var cursor = 0
        for ((start, end) in sorted) {
            if (start < cursor) continue // 嵌套区间已被外层覆盖
            sb.append(text, cursor, start)
            cursor = end
        }
        sb.append(text, cursor, text.length)
        // 剥掉括号后可能留下相邻空格（"Hello (note) world" → "Hello  world"），合并为单个
        return collapseSpaces(sb.toString())
    }

    private fun collapseSpaces(s: String): String {
        val sb = StringBuilder(s.length)
        var lastWasSpace = false
        for (c in s) {
            if (c == ' ' || c == '\u3000') {
                if (!lastWasSpace) sb.append(c)
                lastWasSpace = true
            } else {
                sb.append(c)
                lastWasSpace = false
            }
        }
        return sb.toString()
    }
}
