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

import com.meapet.mobile.client.OpenAiCompatibleClient
import com.meapet.mobile.client.RequestBody
import com.meapet.mobile.client.test.FakeHttpClientEngine
import com.meapet.mobile.knowledge.KnowledgeCard
import com.meapet.mobile.knowledge.KnowledgeEvent
import com.meapet.mobile.knowledge.KnowledgeRepository
import com.meapet.mobile.knowledge.KnowledgeRetriever
import com.meapet.mobile.settings.SettingsManager
import java.time.LocalDate
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever

/**
 * 注入的端到端钉子：sendMessage 的 tail 里该出现知识块（命中时）、不该出现（空库时）。
 *
 * 库是临时的真仓库（非 mock），语义腿用不可用的桩——JVM 测试没有嵌入也没有 Key，
 * 这正对着默认档最要紧的那条断言：字面/时间路在没有语义腿时仍然给得出召回与注入。
 * `today` 钉死，让"上周三"的解析在测试里是确定的。
 */
class ChatServiceKnowledgeInjectionTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val today = LocalDate.of(2026, 11, 18)

    private fun settings(): SettingsManager = mock<SettingsManager>().also {
        whenever(it.getSystemPrompt(com.meapet.mobile.i18n.AiLanguage.ZH)).thenReturn("你是梅尔")
        whenever(it.getModel()).thenReturn("gpt-4o-mini")
        whenever(it.getApiUrl()).thenReturn("https://api.example.com/v1")
        whenever(it.getProtocol()).thenReturn(com.meapet.mobile.client.model.ProtocolKind.OPENAI_COMPLETIONS)
        whenever(it.getReasoningEffort()).thenReturn("")
        whenever(it.getTemperature()).thenReturn(0.8)
        whenever(it.getMaxTokens()).thenReturn(1024)
        whenever(it.isKnowledgeEnabled()).thenReturn(true)
    }

    private fun retriever(dir: java.io.File) = KnowledgeRetriever(
        repository = KnowledgeRepository(dir),
        // 未装载的端侧嵌入主路（available=false 档位）：JVM 测试没有嵌入也没有 Key
        semanticPaths = listOf(
            com.meapet.mobile.knowledge.LocalEmbeddingPath(
                com.meapet.mobile.knowledge.embedding.FakeTextEmbedder(ready = false),
                com.meapet.mobile.knowledge.embedding.FakeEventVectorIndex(),
            )
        ),
        today = { today },
    )

    private fun service(cm: ConversationManager, engine: FakeHttpClientEngine, r: KnowledgeRetriever?) =
        ChatService(
            clientProvider = {
                OpenAiCompatibleClient(
                    apiKey = "sk-test",
                    baseUrl = "https://api.example.com/v1",
                    text = { res, _ -> "«R$res»" },
                    engine = engine
                )
            },
            conversationManager = cm,
                settingsManager = settings(),
            postProcessScope = CoroutineScope(Dispatchers.Unconfined),
            // 带格式参的桩：判语 + 原因这类组句要看到 args 才拼得出（既有测试不断言这里的形状）
            errorText = { res, args ->
                if (args.isEmpty()) "«R$res»" else "«R$res»:" + args.joinToString(";")
            },
            knowledgeRetriever = r
        )

    private fun okResponse() = com.meapet.mobile.client.HttpResponse(
        statusCode = 200,
        body = """{"choices":[{"message":{"role":"assistant","content":"收到"}}]}""".encodeToByteArray(),
        contentType = "application/json"
    )

    /** 窗口内唯一一条命中（2026-11-11 是被钉死的 today=11-18 的"上周三"）。 */
    @Test
    fun `命中时请求体里应注入知识块`() = runTest {
        val engine = FakeHttpClientEngine { okResponse() }
        val r = retriever(tmp.newFolder())
        r.repository.save(
            KnowledgeCard(
                id = "rec-1", date = "2026-11-11",
                content = "散文：那天去了海边，风很大。",
                summary = "看海",
                events = listOf(KnowledgeEvent(id = "e-sea", text = "主人带我去看了海")),
            )
        )

        service(ConversationManager(), engine, r).sendMessage("上周三我们做了什么")

        val body = (engine.requests.single().body as RequestBody.Json).content
        assertTrue("请求体应含知识块表头: $body", body.contains("【知识库检索】"))
        assertTrue("应点名时间短语: $body", body.contains("上周三"))
        assertTrue("应注入正文: $body", body.contains("主人带我去看了海"))
        assertFalse("散文不该被注入，注入的是事件: $body", body.contains("散文："))
    }

    /** 空库在 EMPTY_LIBRARY 短路：什么都不注，请求照常发出去。 */
    @Test
    fun `空库时不注入也不拦发送`() = runTest {
        val engine = FakeHttpClientEngine { okResponse() }
        val r = retriever(tmp.newFolder())

        val result = service(ConversationManager(), engine, r).sendMessage("随便聊聊")

        assertTrue(result.isSuccess)
        val body = (engine.requests.single().body as RequestBody.Json).content
        assertFalse("空库不该注入知识块: $body", body.contains("【知识库检索】"))
    }

    /** 检索器缺席（接线前/关闭）时行为必须与"查无命中"一致，而不是发不出消息。 */
    @Test
    fun `检索器缺席时照常发送`() = runTest {
        val engine = FakeHttpClientEngine { okResponse() }
        val result = service(ConversationManager(), engine, null).sendMessage("随便聊聊")
        assertTrue(result.isSuccess)
    }

    /** 命中埋点：回复成功后 hitCount 应 +1（postProcessScope=Unconfined，落盘同步可见）。 */
    @Test
    fun `回复成功后应记命中埋点`() = runTest {
        val engine = FakeHttpClientEngine { okResponse() }
        val r = retriever(tmp.newFolder())
        r.repository.save(
            KnowledgeCard(
                id = "rec-1", date = "2026-11-11",
                content = "散文：那天去了海边，风很大。",
                summary = "看海",
                events = listOf(KnowledgeEvent(id = "e-sea", text = "主人带我去看了海")),
            )
        )

        service(ConversationManager(), engine, r).sendMessage("上周三我们做了什么")

        // v3：埋点落事件上，注入的也是事件文本（散文不出现在请求体里）
        val saved = r.repository.retrievable().single { it.id == "rec-1" }
            .events.single { it.id == "e-sea" }
        assertTrue("命中应 +1: hitCount=${saved.hitCount}", saved.hitCount >= 1)
    }

    /**
     * A8（人裁 2026-12-18）：语义路运行时断了 —— 本轮照发（不拦发送口径不变），
     * 但故障带因上报到 onKnowledgeSearchFault，判语走三语资源 + 原因（«R<res>» 是测试桩的资源前缀）。
     */
    @Test
    fun `语义路断了照常发送且带因上报`() = runTest {
        val engine = FakeHttpClientEngine { okResponse() }
        val r = KnowledgeRetriever(
            repository = KnowledgeRepository(tmp.newFolder()).also {
                it.save(
                    KnowledgeCard(
                        id = "rec-1", date = "2026-11-02",
                        content = "散文", events = listOf(KnowledgeEvent(id = "e-sea", text = "去了海边")),
                    )
                )
            },
            semanticPaths = listOf(
                object : com.meapet.mobile.knowledge.SemanticPath {
                    override val available = true
                    override suspend fun score(
                        question: String,
                        candidates: List<com.meapet.mobile.knowledge.EventUnit>,
                    ) = throw com.meapet.mobile.knowledge.SemanticSearchFailure(
                        com.meapet.mobile.knowledge.SemanticSearchFault(
                            com.meapet.mobile.knowledge.SemanticSearchFault.Kind.NETWORK,
                            detail = "connection reset",
                        )
                    )
                }
            ),
            today = { today },
        )
        val svc = service(ConversationManager(), engine, r)
        val reported = mutableListOf<String>()
        svc.onKnowledgeSearchFault = { reported += it }

        val result = svc.sendMessage("我们在哪看过雪")

        assertTrue("不拦发送：本轮该照常发出去", result.isSuccess)
        assertTrue("故障必须上报一次: $reported", reported.size == 1)
        assertTrue(
            "上报的应是断线判语 + 原因: ${reported.single()}",
            reported.single().contains("«R${com.meapet.mobile.R.string.knowledge_search_failed_network}»") &&
                reported.single().contains("connection reset"),
        )
    }

    /** 档位缺席（没装嵌入）与真无命中都不是故障：一个字都不该上报。 */
    @Test
    fun `档位缺席与真无命中都不上报故障`() = runTest {
        val engine = FakeHttpClientEngine { okResponse() }
        val r = retriever(tmp.newFolder()) // 未装载的端侧嵌入主路：available=false 档位
        r.repository.save(
            KnowledgeCard(
                id = "rec-1", date = "2026-11-02",
                content = "散文", events = listOf(KnowledgeEvent(id = "e-x", text = "普通的一天")),
            )
        )
        val svc = service(ConversationManager(), engine, r)
        val reported = mutableListOf<String>()
        svc.onKnowledgeSearchFault = { reported += it }

        assertTrue(svc.sendMessage("我们在哪看过雪").isSuccess)
        assertTrue("档位不是故障，不该有任何上报: $reported", reported.isEmpty())
    }

    /**
     * 契约坏且**网关没给原文**时，判语里必须带出解析类别（复用 2xx 正文坏掉的三档判语）——
     * 否则「只出思考」这个真信息只活在 fault 字段里没人看，outcome 就成了装饰。
     */
    @Test
    fun `契约坏无网关原文时判语带出解析类别`() = runTest {
        val engine = FakeHttpClientEngine { okResponse() }
        val r = KnowledgeRetriever(
            repository = KnowledgeRepository(tmp.newFolder()).also {
                it.save(
                    KnowledgeCard(
                        id = "rec-1", date = "2026-11-02",
                        content = "散文", events = listOf(KnowledgeEvent(id = "e-x", text = "普通的一天")),
                    )
                )
            },
            semanticPaths = listOf(
                object : com.meapet.mobile.knowledge.SemanticPath {
                    override val available = true
                    override suspend fun score(
                        question: String,
                        candidates: List<com.meapet.mobile.knowledge.EventUnit>,
                    ) = throw com.meapet.mobile.knowledge.SemanticSearchFailure(
                        com.meapet.mobile.knowledge.SemanticSearchFault(
                            com.meapet.mobile.knowledge.SemanticSearchFault.Kind.CONTRACT,
                            outcome = com.meapet.mobile.client.model.CompletionOutcome.ReasoningOnly,
                            detail = null,
                        )
                    )
                }
            ),
            today = { today },
        )
        val svc = service(ConversationManager(), engine, r)
        val reported = mutableListOf<String>()
        svc.onKnowledgeSearchFault = { reported += it }

        assertTrue(svc.sendMessage("我们在哪看过雪").isSuccess)
        val message = reported.single()
        assertTrue(
            "应是契约判语 + 只出思考那一档: $message",
            message.contains("«R${com.meapet.mobile.R.string.knowledge_search_failed_contract}»") &&
                message.contains("«R${com.meapet.mobile.R.string.api_error_reasoning_only}»"),
        )
    }

    /** 契约坏的 outcome 是 HasContent（正文在但不是要求的 JSON）时不硬套判语——不得触发 error()。 */
    @Test
    fun `契约坏的 HasContent 不硬套正文判语`() = runTest {
        val engine = FakeHttpClientEngine { okResponse() }
        val r = KnowledgeRetriever(
            repository = KnowledgeRepository(tmp.newFolder()).also {
                it.save(
                    KnowledgeCard(
                        id = "rec-1", date = "2026-11-02",
                        content = "散文", events = listOf(KnowledgeEvent(id = "e-x", text = "普通的一天")),
                    )
                )
            },
            semanticPaths = listOf(
                object : com.meapet.mobile.knowledge.SemanticPath {
                    override val available = true
                    override suspend fun score(
                        question: String,
                        candidates: List<com.meapet.mobile.knowledge.EventUnit>,
                    ) = throw com.meapet.mobile.knowledge.SemanticSearchFailure(
                        com.meapet.mobile.knowledge.SemanticSearchFault(
                            com.meapet.mobile.knowledge.SemanticSearchFault.Kind.CONTRACT,
                            outcome = com.meapet.mobile.client.model.CompletionOutcome.HasContent,
                        )
                    )
                }
            ),
            today = { today },
        )
        val svc = service(ConversationManager(), engine, r)
        val reported = mutableListOf<String>()
        svc.onKnowledgeSearchFault = { reported += it }

        assertTrue(svc.sendMessage("我们在哪看过雪").isSuccess)
        val message = reported.single()
        assertTrue(
            "只留契约判语，不该拼出任何正文坏掉的判语: $message",
            message == "«R${com.meapet.mobile.R.string.knowledge_search_failed_contract}»",
        )
    }

    /**
     * 实现自己抛**非契约**异常（bug，不是本裁定的被吞点）：照旧「这一轮当没查到」——
     * 不编判语、不上报故障。剪掉按 EMBED 硬套的那版设计后，这条钉住它。
     */
    @Test
    fun `非契约异常当没查到且不上报故障`() = runTest {
        val engine = FakeHttpClientEngine { okResponse() }
        val r = KnowledgeRetriever(
            repository = KnowledgeRepository(tmp.newFolder()).also {
                it.save(
                    KnowledgeCard(
                        id = "rec-1", date = "2026-11-02",
                        content = "散文", events = listOf(KnowledgeEvent(id = "e-x", text = "普通的一天")),
                    )
                )
            },
            semanticPaths = listOf(
                object : com.meapet.mobile.knowledge.SemanticPath {
                    override val available = true
                    override suspend fun score(
                        question: String,
                        candidates: List<com.meapet.mobile.knowledge.EventUnit>,
                    ): List<com.meapet.mobile.knowledge.RetrievalPolicy.Hit> =
                        throw IllegalStateException("实现里的 bug")
                }
            ),
            today = { today },
        )
        val svc = service(ConversationManager(), engine, r)
        val reported = mutableListOf<String>()
        svc.onKnowledgeSearchFault = { reported += it }

        assertTrue("不拦发送", svc.sendMessage("我们在哪看过雪").isSuccess)
        assertTrue("非契约意外不该被编成判语上报: $reported", reported.isEmpty())
    }
}
