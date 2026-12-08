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
            errorText = { res, _ -> "«R$res»" },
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
}
