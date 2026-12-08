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
import com.meapet.mobile.client.test.FakeHttpClientEngine
import com.meapet.mobile.settings.SettingsManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever

/**
 * 网络 UNKNOWN 错误的双参文案（2026-12-03 修）。
 *
 * `api_error_exception_fmt` 是 `%1$s\n(Cause: %2$s)`——基础文案 + 真实异常原因。
 * 修复前 ChatService 把 classifier 的 args 降采样成 args[0]，第二个参数被吞，
 * AppContainer 的 getString 抛 `MissingFormatArgumentException: Format specifier '%2$s'`，
 * 用户看到的是格式化异常原文而非真实错误原因。
 */
class ChatServiceNetworkErrorTextTest {

    private fun settings(): SettingsManager = mock<SettingsManager>().also {
        whenever(it.getSystemPrompt(com.meapet.mobile.i18n.AiLanguage.ZH)).thenReturn("你是梅尔")
        whenever(it.getModel()).thenReturn("gpt-4o-mini")
        whenever(it.getApiUrl()).thenReturn("https://api.example.com/v1")
        whenever(it.getProtocol()).thenReturn(com.meapet.mobile.client.model.ProtocolKind.OPENAI_COMPLETIONS)
        whenever(it.getReasoningEffort()).thenReturn("")
        whenever(it.getTemperature()).thenReturn(0.8)
        whenever(it.getMaxTokens()).thenReturn(1024)
    }

    @Test
    fun `网络UNKNOWN错误双参完整透传且真实原因进入文案`() = runTest {
        val seen = mutableListOf<Pair<Int, List<Any?>>>()
        // 模拟 DNS/SSL/路由被拒——既不是 SocketTimeoutException 也不是 ConnectException → UNKNOWN
        val engine = FakeHttpClientEngine { throw IllegalStateException("dns 解析失败") }
        val svc = ChatService(
            clientProvider = {
                OpenAiCompatibleClient(
                    apiKey = "sk-test",
                    baseUrl = "https://api.example.com/v1",
                    text = { res, _ -> "«R$res»" },
                    engine = engine,
                )
            },
            conversationManager = ConversationManager(),
            settingsManager = settings(),
            postProcessScope = CoroutineScope(Dispatchers.Unconfined),
            // 忠实模拟 AppContainer 的 getString：只有双参文案缺参才会抛 MissingFormatArgumentException
            errorText = { res, args ->
                seen += res to args.toList()
                if (res == com.meapet.mobile.R.string.api_error_exception_fmt) {
                    if (args.size >= 2) "${args[0]}（原因：${args[1]}）"
                    else throw IllegalArgumentException("Format specifier '%2\$s'")
                } else {
                    "«R$res(${args.joinToString()})»"
                }
            },
        )

        val result = svc.sendMessage("这条会撞网络 UNKNOWN")

        assertTrue("请求应当失败", result.isFailure)
        val message = result.exceptionOrNull()?.message.orEmpty()
        assertTrue("真实原因必须进入用户可见文案，不能是格式化异常原文：$message", message.contains("dns 解析失败"))
        val doubleArgCall = seen.lastOrNull { it.first == com.meapet.mobile.R.string.api_error_exception_fmt }
        assertNotNull("api_error_exception_fmt 必须被调用", doubleArgCall)
        assertEquals("classifier 给的两参必须整组到达 errorText", 2, doubleArgCall!!.second.size)
    }
}
