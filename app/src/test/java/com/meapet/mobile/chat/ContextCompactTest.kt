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

import com.meapet.mobile.R
import com.meapet.mobile.client.HttpResponse
import com.meapet.mobile.client.OpenAiCompatibleClient
import com.meapet.mobile.settings.SettingsManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever
import java.io.File
import java.nio.file.Files

/**
 * `/compact` 的压缩语义（用户 2026-11-05 裁：LLM 摘要替换历史 + 留一份可回退副本）。
 *
 * 钉四件事，每一件都是"另一种实现看起来也对"的地方：
 * 1. 摘要必须落在**会被发送的角色**上——存成 system 消息会被组装请求时过滤掉，
 *    等于压了个寂寞，界面还显示着摘要，看起来完全成功；
 * 2. 最近几轮原样保留——全压成一条摘要会让模型丢掉正在延续的语气与指代；
 * 3. 副本真的落盘，且走的是与正式历史同一条写路（常驻加密开着时不能漏明文）；
 * 4. 模型没返回摘要时**什么都不动**——压缩是省 token 的手段，不是拿用户记录去赌。
 */
class ContextCompactTest {

    private fun settings(): SettingsManager = mock<SettingsManager>().also {
        whenever(it.getModel()).thenReturn("gpt-4o-mini")
        whenever(it.getApiUrl()).thenReturn("https://api.example.com/v1")
    }

    /** 桩解析器（JVM 测试无 Context）：只回资源 id——失败文案的分支对错由 id 钉，正文字样归资源值看管。 */
    private fun stubErrorText(res: Int, args: Array<out Any?>): String = "«R$res»:${args.joinToString()}"

    private fun service(cm: ConversationManager, reply: String) = ChatService(
        clientProvider = {
            OpenAiCompatibleClient(
                apiKey = "sk-test",
                baseUrl = "https://api.example.com/v1",
                text = { res, _ -> "«R$res»" },
                engine = com.meapet.mobile.client.test.FakeHttpClientEngine {
                    HttpResponse(
                        statusCode = 200,
                        body = """{"choices":[{"message":{"role":"assistant","content":"$reply"}}]}"""
                            .encodeToByteArray(),
                        contentType = "application/json"
                    )
                }
            )
        },
        conversationManager = cm,
        settingsManager = settings(),
        postProcessScope = CoroutineScope(Dispatchers.Unconfined),
        errorText = ::stubErrorText
    )

    private fun history(n: Int, offset: Int = 0): List<ChatMessage> = buildList {
        repeat(n) { i ->
            add(
                ChatMessage(
                    role = if (i % 2 == 0) ChatRole.user else ChatRole.assistant,
                    content = "第 ${i + offset} 句"
                )
            )
        }
    }

    @Test
    fun `短对话不压缩，历史原样`() = runTest {
        val cm = ConversationManager(contextTokenBudget = { Int.MAX_VALUE })
        cm.addMessages(history(4))

        val result = service(cm, "摘要").compactContext()

        assertTrue("短对话应当拒绝压缩", result.isFailure)
        assertTrue(
            "拒绝的理由要走'还短'那条分支（资源 id 钉分支），不能报成模型错误: " + result.exceptionOrNull()?.message,
            result.exceptionOrNull()!!.message!!.contains(R.string.chat_error_compact_too_short.toString())
        )
        assertEquals(4, cm.size)
    }

    @Test
    fun `压缩后是一条可发送角色的摘要加最近几轮`() = runTest {
        val cm = ConversationManager(contextTokenBudget = { Int.MAX_VALUE })
        cm.addMessages(history(12))

        val outcome = service(cm, "用户在聊测试，约定了 X").compactContext().getOrThrow()

        // 新规格：摘要**插在**被收拢那段之后，原文一条不少。
        // 旧实现是 replaceAll(摘要 + 最近 6 条) ⇒ 列表剩 7 条，那 6 条原文就此消失。
        val after = cm.getMessages()
        assertEquals("历史只多了一条摘要，被压缩的原文必须还在", 13, after.size)
        val summary = after[6]
        assertTrue("摘要要落在被收拢那 6 条之后", summary.summary)
        assertEquals("摘要挂在 assistant 上——system 角色不会被发给模型", ChatRole.assistant, summary.role)
        assertTrue("摘要要有可辨认的抬头: " + summary.content, summary.content.startsWith("【前情摘要】"))
        assertTrue("模型给的正文要在里面", summary.content.contains("约定了 X"))
        assertEquals("最近一条原样留着", "第 11 句", after.last().content)
        assertEquals(12 - 6, outcome.foldedCount)
        assertEquals(6, outcome.keptCount)

        // 上下文视图仍是"摘要 + 最近 6 条"——分层的意思就是：发的少，但留的全
        val window = cm.contextWindow()
        assertEquals(7, window.size)
        assertEquals("边界（摘要）必须在窗口最前面", summary.id, window.first().id)
        assertEquals(cm.compactBoundaryId, summary.id)
    }

    /**
     * 压缩只划界，不删原文，也不再写"可回退副本"。
     *
     * 副本机制的存在理由原本是"原文要被摘要替换掉，所以另存一份"。分层之后原文从来没被删，
     * 再存一份就是第三份真值——所以这条测试现在钉的是**副本文件不许再出现**。
     */
    @Test
    fun `压缩不删原文也不留副本文件`() = runTest {
        val dir = Files.createTempDirectory("compact").toFile()
        val store = JsonConversationStore(dir, CoroutineScope(Dispatchers.Unconfined))
        val cm = ConversationManager(contextTokenBudget = { Int.MAX_VALUE }, store = store)
        cm.addMessages(history(12))

        service(cm, "摘要正文").compactContext().getOrThrow()

        val sent = cm.buildApiMessages(systemPrompt = "p")
        assertTrue("被收拢的第 0 句不该再发给模型", sent.none { it.content == "第 0 句" })
        assertTrue("但它在历史里完好", cm.getMessages().any { it.content == "第 0 句" })
        assertTrue("摘要要发给模型", sent.any { it.summary })

        store.persist(ConversationEnvelope(contextStart = cm.contextStartPosition, compactSummaryId = cm.compactBoundaryId, messages = cm.getMessages()))
        val files = dir.list()!!
        assertTrue("不该再有 compact 副本文件: ${files.joinToString()}", files.none { it.contains("compact") })

        val restored = JsonConversationStore(dir, CoroutineScope(Dispatchers.Unconfined)).load()
        assertEquals("重启后历史仍是 13 条", 13, restored.size)
    }

    /** 第二次压缩：新摘要成为边界，旧摘要落到历史那一侧（人翻得到，模型不再带）。 */
    @Test
    fun `第二次压缩把上一段摘要让给历史`() = runTest {
        val cm = ConversationManager(contextTokenBudget = { Int.MAX_VALUE })
        cm.addMessages(history(12))
        val first = service(cm, "第一段摘要").compactContext().getOrThrow().summary
        cm.addMessages(history(8, offset = 100))

        val second = service(cm, "第二段摘要").compactContext().getOrThrow().summary

        assertEquals("边界要往前推到新摘要", second.id, cm.compactBoundaryId)
        val sent = cm.buildApiMessages(systemPrompt = "p")
        assertTrue("新摘要在上下文里", sent.any { it.id == second.id })
        assertFalse("旧摘要不该再发给模型（它已经是历史的一部分）", sent.any { it.id == first.id })
        assertTrue("旧摘要仍在历史里供人翻", cm.getMessages().any { it.id == first.id })
    }

    @Test
    fun `模型没返回摘要时历史一个字都不动`() = runTest {
        val cm = ConversationManager(contextTokenBudget = { Int.MAX_VALUE })
        cm.addMessages(history(12))
        val before = cm.getMessages().map { it.id }

        val result = service(cm, "").compactContext()

        assertTrue("空摘要应判失败", result.isFailure)
        assertEquals("历史必须原样", before, cm.getMessages().map { it.id })
    }

    @Test
    fun `没配模型名时直接拒绝，不发请求`() = runTest {
        val blank = mock<SettingsManager>().also { whenever(it.getModel()).thenReturn("")
        whenever(it.getApiUrl()).thenReturn("https://api.example.com/v1") }
        val cm = ConversationManager(contextTokenBudget = { Int.MAX_VALUE })
        cm.addMessages(history(12))
        val svc = ChatService(
            clientProvider = {
                throw AssertionError("没配模型名不该走到发请求")
            },
            conversationManager = cm,
                settingsManager = blank,
            postProcessScope = CoroutineScope(Dispatchers.Unconfined),
            errorText = ::stubErrorText
        )

        val result = svc.compactContext()

        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull()!!.message!!.contains(R.string.chat_error_compact_no_model.toString()))
    }


    // ── 提示词随 AI 语种（i18n L4-D，#176）────────────────────────

    /** 带语种出口的服务桩；fake 引擎抛出供断言请求体。 */
    private fun engineIn(reply: String) = com.meapet.mobile.client.test.FakeHttpClientEngine {
        HttpResponse(
            statusCode = 200,
            body = """{"choices":[{"message":{"role":"assistant","content":"$reply"}}]}""".encodeToByteArray(),
            contentType = "application/json"
        )
    }

    private fun serviceIn(
        cm: ConversationManager,
        engine: com.meapet.mobile.client.test.FakeHttpClientEngine,
        lang: com.meapet.mobile.i18n.AiLanguage
    ) = ChatService(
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
        errorText = ::stubErrorText,
        language = { lang }
    )

    private fun requestBody(engine: com.meapet.mobile.client.test.FakeHttpClientEngine): String =
        (engine.requests.last().body as com.meapet.mobile.client.RequestBody.Json).content

    @Test
    fun `英文压缩请求用英文指令和英文说话人标签`() = runTest {
        val engine = engineIn("user prefers tests")
        val cm = ConversationManager(contextTokenBudget = { Int.MAX_VALUE })
        cm.addMessages(history(12))

        serviceIn(cm, engine, com.meapet.mobile.i18n.AiLanguage.EN).compactContext().getOrThrow()

        val body = requestBody(engine)
        assertTrue("指令应英文: $body", body.contains("previous recap"))
        assertFalse("不该混入中文指令: $body", body.contains("请把下面这段对话压缩"))
        assertTrue("说话人标签应英文: $body", body.contains("User: 第 0 句"))
        assertTrue("材料围栏三语同形: $body", body.contains("---\\n"))
    }

    @Test
    fun `日文压缩请求用日文指令和日文说话人标签`() = runTest {
        val engine = engineIn("要約済み")
        val cm = ConversationManager(contextTokenBudget = { Int.MAX_VALUE })
        cm.addMessages(history(12))

        serviceIn(cm, engine, com.meapet.mobile.i18n.AiLanguage.JA).compactContext().getOrThrow()

        val body = requestBody(engine)
        assertTrue("指令应日文: $body", body.contains("前情あらすじ"))
        assertFalse("不该混入中文指令: $body", body.contains("请把下面这段对话压缩"))
        assertTrue("说话人标签应日文: $body", body.contains("ユーザー: 第 0 句"))
    }

    @Test
    fun `摘要抬头随语种写入且跨语言可剥离`() = runTest {
        // EN 会话写 EN 抬头；stripSummaryPrefix 对任一语言抬头都能剥——
        // 历史里持久化的是写入当时的抬头，跨语言切换后旧摘要仍要能正确展示
        val engine = engineIn("recap text")
        val cm = ConversationManager(contextTokenBudget = { Int.MAX_VALUE })
        cm.addMessages(history(12))
        serviceIn(cm, engine, com.meapet.mobile.i18n.AiLanguage.EN).compactContext().getOrThrow()

        // 分层之后摘要是**插在**被收拢那段之后，不再是列表第一条（旧实现 replaceAll 把它顶到了最前）
        val summary = cm.getMessages().single { it.summary }
        assertTrue("EN 摘要抬头: " + summary.content, summary.content.startsWith("[Previous recap]\n"))
        assertFalse("摘要不是用户消息", summary.isUser)
        assertEquals("recap text", ChatService.stripSummaryPrefix(summary.content))

        // 旧语言抬头同样可剥，非摘要文本原样返回
        assertEquals("正文", ChatService.stripSummaryPrefix("【前情摘要】\n正文"))
        assertEquals("本文", ChatService.stripSummaryPrefix("【前情あらすじ】\n本文"))
        assertEquals("普通文本原样", ChatService.stripSummaryPrefix("普通文本原样"))
    }

    @Test
    fun `清空再撤销时压缩游标随快照一并还原`() = runTest {
        // compactSummaryId 不在 getHistory() 里；清空后撤销若只还原消息，游标会丢。
        val engine = engineIn("recap text")
        val cm = ConversationManager(contextTokenBudget = { Int.MAX_VALUE })
        cm.addMessages(history(12))
        serviceIn(cm, engine, com.meapet.mobile.i18n.AiLanguage.ZH).compactContext().getOrThrow()
        val summary = cm.getMessages().single { it.summary }
        val full = cm.getMessages()
        val boundary = cm.compactBoundaryId
        assertEquals(summary.id, boundary)

        // 清空快照（消息 + 游标），clear() 会摘掉游标
        cm.clear()
        assertEquals(null, cm.compactBoundaryId)

        // 撤销：带游标还原；游标指向的消息必须在快照里
        cm.replaceAll(full, restoreCompactSummaryId = boundary)
        assertEquals(boundary, cm.compactBoundaryId)

        // 导入语义不变：不带游标时仍清空边界
        cm.replaceAll(full)
        assertEquals(null, cm.compactBoundaryId)
    }
}
