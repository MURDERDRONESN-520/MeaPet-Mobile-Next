/*
 * Copyright (c) 2026 FlexiAtom
 * Copyright (c) 2026 furina315
 *
 * SPDX-License-Identifier: MIT
 *
 * Permission is hereby granted, free of charge, to any person obtaining a copy
 * of this software and associated documentation files (the "Software"), to deal
 * in the Software without restriction, including without limitation the rights
 * to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
 * copies of the Software, and to permit persons to whom the Software is
 * furnished to do so, subject to the following conditions:
 *
 * The above copyright notice and this permission notice shall be included in all
 * copies or substantial portions of the Software.
 *
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
 * IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
 * FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
 * AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
 * LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
 * OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
 * SOFTWARE.
*/

package com.meapet.mobile.chat

import com.meapet.mobile.client.HttpResponse
import com.meapet.mobile.client.OpenAiCompatibleClient
import com.meapet.mobile.client.RequestBody
import com.meapet.mobile.client.test.FakeHttpClientEngine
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

/**
 * 发送失败后的会话历史回滚。
 *
 * [ChatService.sendMessage] 在请求**之前**就把用户消息写进 [ConversationManager]，
 * 而失败路径（异常 / 响应无有效内容）都直接 `Result.failure` 返回，不做回滚。
 * 于是每一次失败都在历史里留下一条从未成功发出的"幽灵消息"，并被持久化。
 *
 * 后果有两个：污染后续所有请求的上下文；以及与 ViewModel 的乐观消息形成同内容
 * 不同 id 的两份副本，在 `reloadHistory()` 合并时并列成两条。
 */
class ChatServiceFailureRollbackTest {

    private fun settings(): SettingsManager = mock<SettingsManager>().also {
        whenever(it.getSystemPrompt(com.meapet.mobile.i18n.AiLanguage.ZH)).thenReturn("你是梅尔")
        whenever(it.getModel()).thenReturn("gpt-4o-mini")
        whenever(it.getApiUrl()).thenReturn("https://api.example.com/v1")
        whenever(it.getProtocol()).thenReturn(com.meapet.mobile.client.model.ProtocolKind.OPENAI_COMPLETIONS)
        whenever(it.getReasoningEffort()).thenReturn("")
        whenever(it.getTemperature()).thenReturn(0.8)
        whenever(it.getMaxTokens()).thenReturn(1024)
    }

    private fun service(cm: ConversationManager, engine: FakeHttpClientEngine) = ChatService(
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
        // 桩解析器（JVM 测试无 Context）：只回资源 id，见 ContextCompactTest.stubErrorText
        errorText = { res, _ -> "«R$res»" }
    )

    private fun errorResponse() = HttpResponse(
        statusCode = 429,
        body = """{"error":{"message":"rate limit reached"}}""".encodeToByteArray(),
        contentType = "application/json"
    )

    private fun okResponse() = HttpResponse(
        statusCode = 200,
        body = """{"choices":[{"message":{"role":"assistant","content":"收到"}}]}""".encodeToByteArray(),
        contentType = "application/json"
    )

    @Test
    fun `请求失败后用户消息应留在历史里并标失败`() = runTest {
        val engine = FakeHttpClientEngine { errorResponse() }
        val cm = ConversationManager()

        val result = service(cm, engine).sendMessage("这条发送会失败")

        assertTrue("请求应当失败", result.isFailure)
        val kept = cm.getMessages().singleOrNull { it.content == "这条发送会失败" }
        assertNotNull(
            "失败不该让用户说过的话凭空消失（旧口径是回滚出历史，重启后那句话就再也找不回来）",
            kept
        )
        assertTrue("留下的这条必须带失败标记", kept!!.failed)
    }

    @Test
    fun `失败残留的消息不应污染后续请求的上下文`() = runTest {
        var fail = true
        val engine = FakeHttpClientEngine { if (fail) errorResponse() else okResponse() }
        val cm = ConversationManager()
        val svc = service(cm, engine)

        svc.sendMessage("这条发送会失败")
        fail = false
        svc.sendMessage("这条是新问题")

        val lastBody = (engine.requests.last().body as RequestBody.Json).content
        assertFalse(
            "失败的消息不该出现在后续请求体里: $lastBody",
            lastBody.contains("这条发送会失败")
        )
    }

    /**
     * 失败那条现在留在历史里（标 failed），所以"重试到底重发哪一句"必须有明确读数：
     * 重发的是失败的那句，不是它之前早已成功的一句——后者会把成功的话再发一遍并在
     * UI 里造出同 id 的两份副本（LazyColumn 重复 key 直接崩）。
     */
    @Test
    fun `重试应重发失败那句而不是历史里更早成功的 user 消息`() = runTest {
        var fail = false
        val engine = FakeHttpClientEngine { if (fail) errorResponse() else okResponse() }
        val cm = ConversationManager()
        val svc = service(cm, engine)

        // 先成功发一条，历史里留下 [老消息, 回复]
        svc.sendMessage("老消息")
        // 再发一条并失败 → 留在历史里、标 failed
        fail = true
        val failed = ChatMessage(role = ChatRole.user, content = "新消息")
        svc.sendMessage(failed)
        assertTrue("失败的消息应留在历史里", cm.getMessages().any { it.id == failed.id && it.failed })

        // 重试失败那一句
        fail = false
        val result = svc.retryMessage(failed)

        assertTrue("重试应成功", result.isSuccess)
        assertEquals("重试返回的应是原消息", failed.id, result.getOrNull()?.first?.id)
        val retryBody = (engine.requests.last().body as RequestBody.Json).content
        assertTrue("请求体应包含被重试的消息: $retryBody", retryBody.contains("新消息"))
        assertEquals(
            "「老消息」在历史里只能有一条，重试不得把它重发或复制: " +
                cm.getMessages().map { it.content },
            1,
            cm.getMessages().count { it.content == "老消息" }
        )
    }

    @Test
    fun `重试目标仍在历史里时不会留下两份`() = runTest {
        val engine = FakeHttpClientEngine { okResponse() }
        val cm = ConversationManager()
        val svc = service(cm, engine)

        val msg = ChatMessage(role = ChatRole.user, content = "同一条消息")
        svc.sendMessage(msg)
        svc.retryMessage(msg)

        assertEquals(
            "重试后该消息只能有一条: " + cm.getMessages().map { it.content },
            1,
            cm.getMessages().count { it.id == msg.id }
        )
    }
}
