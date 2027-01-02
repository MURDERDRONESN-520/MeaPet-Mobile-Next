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

package com.meapet.mobile.chat

import com.meapet.mobile.i18n.AiLanguage

/**
 * 模型 ↔ 应用的「表情标记」协议。
 *
 * 触发方式不走工具调用：表情提示词（含当前形象的表情名列表）由 ChatService 追加进系统提示词
 * （对用户不可见、位于用户消息之前），模型在回复里写全角括号标记（/表情名）即可触发。
 * 该标记**不剥离、原样显示**在用户看到的回复里（用户口径：「会被括号框住」）。
 *
 * 容错：只在标记内名字与当前模型表情名精确一致时才触发；未知名字、无表情模型一律静默忽略。
 */
object PetExpressionProtocol {

    /** （/名称）——全角/半角括号都收，名称内不含括号/换行，最长 32 字符。 */
    private val MARKER = Regex("[（(]\\s*/\\s*([^（）()\\n\\r]{1,32}?)\\s*[）)]")

    /**
     * 生成注入系统提示词的表情说明（每个 AI 语种一份；措辞直接影响模型是否照做）。
     *
     * @param names 当前形象可用表情名（为空返回 null —— 不注入，保持请求字节不变）
     */
    fun describe(lang: AiLanguage, names: List<String>): String? {
        if (names.isEmpty()) return null
        val list = names.joinToString(if (lang == AiLanguage.EN) ", " else "、")
        return when (lang) {
            AiLanguage.ZH ->
                "【表情】你可以给用户展示形象表情，用户能看到你在做表情。想展示时，在回复正文里写（/表情名）即可触发对应表情，例如（/微笑）。\n" +
                    "当前可用表情（只能从下面选，名字必须原样抄写）：$list\n" +
                    "- 名字必须与列表完全一致，不要自创、翻译或改写；\n" +
                    "- 只在合适的时候用，一条回复最多用一次；不需要或不合适就不写；\n" +
                    "- （/表情名）会原样显示在回复里并被括号框住，放在句首或单独一行最自然；\n" +
                    "- 不要在正文里解释、翻译或重复这个标记。"
            AiLanguage.EN ->
                "[Expressions] You can make your avatar show an expression that the user will see. To do so, write （/name） in your reply text, e.g. （/smile）. " +
                    "Available expressions (pick at most one, copy the name exactly): $list\n" +
                    "- Use a name exactly as listed — never invent, translate or rewrite it;\n" +
                    "- Use it only when fitting, at most once per reply; omit it if unsure;\n" +
                    "- （/name） is shown to the user verbatim inside brackets, so put it at the start of a sentence or on its own line;\n" +
                    "- Do not explain, translate or repeat the marker in the text."
            AiLanguage.JA ->
                "【表情】あなたはアバターの表情をユーザーに見せることができます。見せたいときは返信本文に（/表情名）と書くと対応する表情が再生されます（例：（/微笑））。\n" +
                    "利用できる表情（次の中から1つだけ選び、名前はそのままコピーすること）：$list\n" +
                    "- 名前は一覧と完全に一致させること（創作・翻訳・言い換えは禁止）；\n" +
                    "- 必要なときだけ、1回の返信につき最大1回。不要なら書かない；\n" +
                    "- （/表情名）はそのまま括弧付きでユーザーに表示されるので、文の先頭か独立した行に置くと自然；\n" +
                    "- 本文でこの記号を説明・翻訳・繰り返さない。"
        }
    }

    /**
     * 从模型回复正文里提取命中的表情名（按出现顺序）。
     * 只认 [names] 里存在的精确名字（括号内空白已裁掉）；未知名字忽略。
     */
    fun extractNames(reply: String, names: Collection<String>): List<String> {
        if (reply.isEmpty() || names.isEmpty()) return emptyList()
        val valid = names.toSet()
        return MARKER.findAll(reply)
            .mapNotNull { it.groupValues[1].trim().takeIf(valid::contains) }
            .toList()
    }
}
