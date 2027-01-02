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
import com.meapet.mobile.knowledge.KnowledgeRetriever
import com.meapet.mobile.knowledge.RetrievalPolicy

/**
 * 知识库检索结果的注入块（tail 组装处，ChatService.sendMessage 调用）。
 *
 * 只有命中才注入真实存在的条目，交回模型用角色口吻回答——人设是模型在演的，
 * 客户端抢答等于替角色说了句不像它的话：
 * - INJECT：把命中的事件文本交回去，并点名"你问的是上周三"（时间短语随块一起给）；
 * - INJECT_WITH_REFERENCE_TAG：同上，但明说把握一般，让模型措辞带"大概"；
 * - CLARIFY_THEN_BACKFILL / NO_ENTRY_IN_WINDOW / EMPTY_LIBRARY：什么都不注。
 *
 * 不存在的部分不声明、不禁止、不解释——「一条都没记 / 不要现编」会预设模型认为
 * 应该有日记并引申出禁令，制造虚假共识（人裁 2026-12-30）。空 = 块缺席。
 * 正文里闭合标签要转义的事由 [ConversationManager.systemReminder] 统一做，这里不管。
 */
object KnowledgeInjector {

    /**
     * 注入截断。v3 起注入单位是事件、长度基准（⑨）也落在事件上，
     * 这条不再承担排版职责，只是"包里/库里混进来超长内容"的保险丝。
     */
    private const val MAX_EVENT_CHARS = 400

    fun block(outcome: KnowledgeRetriever.Outcome, lang: AiLanguage): String? =
        if (outcome.hits.isNotEmpty()) injectBlock(outcome, lang) else null

    private fun injectBlock(outcome: KnowledgeRetriever.Outcome, lang: AiLanguage): String {
        val reference = outcome.route == RetrievalPolicy.Route.INJECT_WITH_REFERENCE_TAG
        return buildString {
            appendLine(header(lang))
            outcome.timePhrase?.let { appendLine(phraseLine(it, lang)) }
            outcome.hits.forEach { hit ->
                val body = outcome.units[hit.eventId]?.content?.let { truncate(it) } ?: ""
                appendLine("- ${body.ifBlank { hit.eventId }}")
            }
            if (reference) appendLine(referenceNote(lang))
        }.trimEnd()
    }

    private fun truncate(text: String): String =
        if (text.length <= MAX_EVENT_CHARS) text else text.take(MAX_EVENT_CHARS) + "…"

    private fun header(lang: AiLanguage): String = when (lang) {
        AiLanguage.ZH -> "【知识库检索】以下是与你这句问话相关的日记条目，回答时以它们为事实依据："
        AiLanguage.EN -> "[Knowledge base] The following diary entries match this question; treat them as the factual basis for your answer:"
        AiLanguage.JA -> "【ナレッジベース】以下はこの質問に関連する日記の項目です。これらを事実の根拠として答えてください："
    }

    private fun phraseLine(phrase: String, lang: AiLanguage): String = when (lang) {
        AiLanguage.ZH -> "（你问的是「$phrase」。）"
        AiLanguage.EN -> "(The question refers to \"$phrase\".)"
        AiLanguage.JA -> "（質問は「$phrase」についてです。）"
    }

    private fun referenceNote(lang: AiLanguage): String = when (lang) {
        AiLanguage.ZH -> "以上条目只是参考（把握一般）：可以用它们回答，但措辞带上「大概」「记得不太清」这样的分寸。"
        AiLanguage.EN -> "The entries above are for reference only (moderate confidence): you may use them, but hedge your wording (\"I think\", \"if I remember right\")."
        AiLanguage.JA -> "上記の項目は参考程度（確信度は中程度）です。回答に使ってもよいですが、「たしか」「うろ覚えだけど」など控えめな言い方を添えること。"
    }
}
