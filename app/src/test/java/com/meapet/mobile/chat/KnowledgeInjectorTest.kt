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
import com.meapet.mobile.knowledge.EventUnit
import com.meapet.mobile.knowledge.KnowledgeRetriever
import com.meapet.mobile.knowledge.RetrievalPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 五条出路 → 注入块的纯映射：给定 [KnowledgeRetriever.Outcome]，块里该有什么、不该有什么。
 *
 * 出路语义来自 local-knowledge-base.md：命中=交事实；参考=加分寸；分数不够=澄清但不许现编；
 * 空窗=答案就是"没记"；空库=什么都不注（"我再想想"是撒谎，连澄清都是装模作样）。
 * 全部是给模型的指示，不是客户端直出文案——人设是模型在演的。
 */
class KnowledgeInjectorTest {

    /** 注入块读的是**事件单元**（v3）：正文从单元上拿，date 是事件所属的天。 */
    private fun unit(id: String, content: String) = EventUnit(
        id = id, date = "2026-11-11", content = content,
    )

    private fun outcome(
        route: RetrievalPolicy.Route,
        hits: List<RetrievalPolicy.Hit> = emptyList(),
        timePhrase: String? = null,
        units: Map<String, EventUnit> = emptyMap(),
    ) = KnowledgeRetriever.Outcome(hits, route, timePhrase, units)

    @Test
    fun `命中注入正文与时间短语`() {
        val out = outcome(
            hits = listOf(RetrievalPolicy.Hit("w1", 1f, RetrievalPolicy.Via.TIME)),
            route = RetrievalPolicy.Route.INJECT,
            timePhrase = "上周三",
            units = mapOf("w1" to unit("w1", "主人带我去看了海")),
        )
        val block = KnowledgeInjector.block(out, AiLanguage.ZH)!!
        assertTrue("应带表头: $block", block.contains("【知识库检索】"))
        assertTrue("应点名问的是哪天: $block", block.contains("上周三"))
        assertTrue("应带正文: $block", block.contains("主人带我去看了海"))
        assertTrue("命中应有事实约束: $block", block.contains("不要编"))
    }

    @Test
    fun `参考档应加措辞分寸`() {
        val out = outcome(
            hits = listOf(RetrievalPolicy.Hit("w1", 0.65f, RetrievalPolicy.Via.SEMANTIC)),
            route = RetrievalPolicy.Route.INJECT_WITH_REFERENCE_TAG,
            units = mapOf("w1" to unit("w1", "看过海")),
        )
        val block = KnowledgeInjector.block(out, AiLanguage.ZH)!!
        assertTrue("参考档应带分寸指示: $block", block.contains("大概"))
    }

    @Test
    fun `分数不够是澄清且不许现编`() {
        val block = KnowledgeInjector.block(outcome(RetrievalPolicy.Route.CLARIFY_THEN_BACKFILL), AiLanguage.ZH)!!
        assertTrue(block.contains("不要编造"))
        assertFalse("澄清块不该冒充有正文", block.contains("【知识库检索】以下是"))
    }

    @Test
    fun `空窗的答案是没记录而不是我再想想`() {
        val block = KnowledgeInjector.block(outcome(RetrievalPolicy.Route.NO_ENTRY_IN_WINDOW, timePhrase = "上周三"), AiLanguage.ZH)!!
        assertTrue(block.contains("上周三"))
        assertTrue(block.contains("没有"))
    }

    @Test
    fun `空库什么都不注`() {
        assertNull(KnowledgeInjector.block(outcome(RetrievalPolicy.Route.EMPTY_LIBRARY), AiLanguage.ZH))
    }

    /** §6.3 第 3 条「截尾不截头」：开头是主语，超长只截尾并留省略号。 */
    @Test
    fun `超长正文截尾不截头`() {
        val long = "主人带我去看了海" + "，在沙滩走了很久".repeat(80)
        val out = outcome(
            hits = listOf(RetrievalPolicy.Hit("w1", 1f, RetrievalPolicy.Via.TIME)),
            route = RetrievalPolicy.Route.INJECT,
            units = mapOf("w1" to unit("w1", long)),
        )
        val block = KnowledgeInjector.block(out, AiLanguage.ZH)!!
        assertTrue("开头必须保留: $block", block.contains("主人带我去看了海"))
        assertTrue("截断应留省略号: $block", block.contains("…"))
        assertFalse("不应整篇注入: ${block.length}", block.length > 500)
    }

    /** 三语键位逐条落字，防止哪条出路漏了某种语言的文案。 */
    @Test
    fun `三种语言的出路文案都非空`() {
        for (lang in AiLanguage.entries) {
            val withHits = outcome(
                hits = listOf(RetrievalPolicy.Hit("w1", 1f, RetrievalPolicy.Via.TIME)),
                route = RetrievalPolicy.Route.INJECT,
                units = mapOf("w1" to unit("w1", "海")),
            )
            assertTrue(KnowledgeInjector.block(withHits, lang)!!.isNotBlank())
            assertTrue(KnowledgeInjector.block(outcome(RetrievalPolicy.Route.CLARIFY_THEN_BACKFILL), lang)!!.isNotBlank())
            assertTrue(KnowledgeInjector.block(outcome(RetrievalPolicy.Route.NO_ENTRY_IN_WINDOW, timePhrase = "上周三"), lang)!!.isNotBlank())
        }
    }
}
