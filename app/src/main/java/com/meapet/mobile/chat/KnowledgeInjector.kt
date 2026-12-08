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
 * 五条出路全部**交回模型用角色口吻回答**，而不是客户端直出文案——人设是模型在演的，
 * 客户端抢答等于替角色说了句不像它的话。每条出路给模型的是"事实 + 怎么办"：
 * - INJECT：把命中的事件文本交回去，并点名"你问的是上周三"（时间短语随块一起给）；
 * - INJECT_WITH_REFERENCE_TAG：同上，但明说把握一般，让模型措辞带"大概"；
 * - CLARIFY_THEN_BACKFILL：分数不够。**不许让模型现编**（继承清单 #8「无依据就说不知道」），
 *   但也不该把整个回复变成一句"你具体指哪天"——它仍然是宠物在聊天；
 * - NO_ENTRY_IN_WINDOW：那几天确实没记。澄清只会让人换个说法再问一遍，答案是没有那天；
 * - EMPTY_LIBRARY：库空。什么都不注——"我再想想"是撒谎，连澄清都是装模作样。
 *
 * 正文里闭合标签要转义的事由 [ConversationManager.systemReminder] 统一做，这里不管。
 */
object KnowledgeInjector {

    /**
     * 注入截断。v3 起注入单位是事件、长度基准（⑨）也落在事件上，
     * 这条不再承担排版职责，只是"包里/库里混进来超长内容"的保险丝。
     */
    private const val MAX_EVENT_CHARS = 400

    fun block(outcome: KnowledgeRetriever.Outcome, lang: AiLanguage): String? {
        if (outcome.hits.isNotEmpty()) {
            return injectBlock(outcome, lang)
        }
        return when (outcome.route) {
            RetrievalPolicy.Route.CLARIFY_THEN_BACKFILL -> clarifyBlock(lang)
            RetrievalPolicy.Route.NO_ENTRY_IN_WINDOW -> emptyWindowBlock(outcome.timePhrase, lang)
            else -> null
        }
    }

    private fun injectBlock(outcome: KnowledgeRetriever.Outcome, lang: AiLanguage): String {
        val reference = outcome.route == RetrievalPolicy.Route.INJECT_WITH_REFERENCE_TAG
        return buildString {
            appendLine(header(lang))
            outcome.timePhrase?.let { appendLine(phraseLine(it, lang)) }
            outcome.hits.forEach { hit ->
                val body = outcome.units[hit.eventId]?.content?.let { truncate(it) } ?: ""
                appendLine("- ${body.ifBlank { hit.eventId }}")
            }
            when {
                reference -> appendLine(referenceNote(lang))
                else -> appendLine(groundingNote(lang))
            }
        }.trimEnd()
    }

    private fun truncate(text: String): String =
        if (text.length <= MAX_EVENT_CHARS) text else text.take(MAX_EVENT_CHARS) + "…"

    private fun clarifyBlock(lang: AiLanguage): String = when (lang) {
        AiLanguage.ZH ->
            "【知识库检索】日记里没有与这句问话把握对得上的条目。不要编造，按角色如实说" +
                "想不起来的那句话（可以顺口问一句更具体的，比如哪一天或哪件事），不要中断对话。"
        AiLanguage.EN ->
            "[Knowledge base] No entry in the diary matches this question with enough confidence. " +
                "Do not invent one; answer in character that you can't recall (it's fine to ask which day or event they mean). Do not break the conversation."
        AiLanguage.JA ->
            "【ナレッジベース】日記にこの質問と確信度が合う項目がありません。捏造せず、思い出せないことをキャラクターとして率直に言ってください（どの日か具体的に聞き返してもよい）。会話を止めないこと。"
    }

    private fun emptyWindowBlock(phrase: String?, lang: AiLanguage): String = when (lang) {
        AiLanguage.ZH ->
            "【知识库检索】那几天（${phrase ?: "该时间"}）的日记一条都没记——答案就是没有记录，" +
                "如实说想不起来，不要现编那几天发生的事。"
        AiLanguage.EN ->
            "[Knowledge base] Nothing was recorded in the diary for that period (${phrase ?: "that time"}) — the answer is that there is no record; say so honestly, do not invent what happened."
        AiLanguage.JA ->
            "【ナレッジベース】その期間（${phrase ?: "その時"}）の日記は一件も記録されていません——答えは「記録がない」です。正直にそう言い、あったことを捏造しないこと。"
    }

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

    private fun groundingNote(lang: AiLanguage): String = when (lang) {
        AiLanguage.ZH -> "只依据上面这些条目回答；条目里没有的细节就说不知道，不要编。"
        AiLanguage.EN -> "Answer only from the entries above; say you don't know what they don't cover — do not invent."
        AiLanguage.JA -> "上記の項目だけを根拠に答えること。項目にない細部は知らないと言い、捏造しないこと。"
    }

    private fun referenceNote(lang: AiLanguage): String = when (lang) {
        AiLanguage.ZH -> "以上条目只是参考（把握一般）：可以用它们回答，但措辞带上「大概」「记得不太清」这样的分寸。"
        AiLanguage.EN -> "The entries above are for reference only (moderate confidence): you may use them, but hedge your wording (\"I think\", \"if I remember right\")."
        AiLanguage.JA -> "上記の項目は参考程度（確信度は中程度）です。回答に使ってもよいですが、「たしか」「うろ覚えだけど」など控えめな言い方を添えること。"
    }
}
