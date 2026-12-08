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

import com.meapet.mobile.client.HttpResponse
import com.meapet.mobile.client.OpenAiCompatibleClient
import com.meapet.mobile.client.test.FakeHttpClientEngine
import com.meapet.mobile.settings.SettingsManager
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever

/**
 * G6：同一个 ChatService 同一时刻只允许一个在途 turn（llz 3adf7df 我方适配版）。
 *
 * 主界面与悬浮窗共用实例；一轮 turn 是「读历史 → 请求 → 写历史」的读-改-写。
 * 这里刻意直接调服务层（不经 ViewModel），验证守卫确实落在唯一写入口。
 */
class ChatServiceConcurrentTurnTest {

    private fun settings() = mock<SettingsManager>().also {
        whenever(it.getSystemPrompt(com.meapet.mobile.i18n.AiLanguage.ZH)).thenReturn("你是梅尔")
        whenever(it.getModel()).thenReturn("gpt-4o-mini")
        whenever(it.getApiUrl()).thenReturn("https://api.example.com/v1")
        whenever(it.getProtocol()).thenReturn(com.meapet.mobile.client.model.ProtocolKind.OPENAI_COMPLETIONS)
        whenever(it.getReasoningEffort()).thenReturn("")
        whenever(it.getTemperature()).thenReturn(0.8)
        whenever(it.getMaxTokens()).thenReturn(1024)
        whenever(it.isKnowledgeEnabled()).thenReturn(false)
    }

    private fun service(engine: FakeHttpClientEngine, sm: SettingsManager) = ChatService(
        clientProvider = {
            OpenAiCompatibleClient(
                apiKey = "sk-test", baseUrl = "https://api.example.com/v1",
                text = { res, _ -> "«R$res»" }, engine = engine
            )
        },
        conversationManager = ConversationManager(),
        settingsManager = sm,
        postProcessScope = CoroutineScope(Dispatchers.Unconfined),
        errorText = { res, _ -> "«R$res»" }
    )

    private fun reply(content: String) = HttpResponse(
        200,
        """{"choices":[{"message":{"role":"assistant","content":"$content"}}]}""".encodeToByteArray(),
        "application/json"
    )

    @Test
    fun `并发发送时第二轮等第一轮收尾后才开始`() = runTest {
        val firstStarted = CompletableDeferred<Unit>()
        val releaseFirst = CompletableDeferred<Unit>()
        var calls = 0
        val engine = FakeHttpClientEngine {
            calls++
            if (calls == 1) {
                firstStarted.complete(Unit)
                runCatching { releaseFirst.await() } // 被抢占取消时抛 CancellationException，吞掉照常回复
            }
            reply("回复$calls")
        }
        val svc = service(engine, settings())

        val first = launch { svc.sendMessage(ChatMessage(role = ChatRole.user, content = "第一句")) }
        firstStarted.await()
        assertTrue("第一轮期间 turn 处于在途", svc.isTurnActive)

        val second = launch { svc.sendMessage(ChatMessage(role = ChatRole.user, content = "第二句")) }
        // 给第二轮抢占与等待留出调度机会（虚拟时间由 runTest 推进）
        kotlinx.coroutines.delay(100)
        releaseFirst.complete(Unit)

        first.join()
        second.join()

        assertFalse("两轮都结束后无在途 turn", svc.isTurnActive)
        assertEquals("两个请求都发出（第二轮未被丢弃）", 2, calls)
    }
}
