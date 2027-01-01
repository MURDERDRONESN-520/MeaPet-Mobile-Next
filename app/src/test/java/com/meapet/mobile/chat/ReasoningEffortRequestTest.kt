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

import androidx.datastore.preferences.core.edit
import com.meapet.mobile.client.HttpResponse
import com.meapet.mobile.client.OpenAiCompatibleClient
import com.meapet.mobile.client.RequestBody
import com.meapet.mobile.client.test.FakeHttpClientEngine
import com.meapet.mobile.settings.ProviderCompat
import com.meapet.mobile.settings.ProviderConfig
import com.meapet.mobile.settings.ProviderModel
import com.meapet.mobile.settings.ProviderStore
import com.meapet.mobile.settings.SettingsManager
import com.meapet.mobile.settings.appDataStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever

/**
 * DSH 对齐的**行为证据**（reasoning-effort-dsh-align）：请求体是否带 reasoning 字段。
 *
 * GLM-5.3（支持 max）场景：设置页切模型残留非法 wire（如 old-provider 的 "high"）时，
 * 我方请求前校验应把 wire 归 off → 请求体无 reasoning 字段（不再撞 400）；
 * 合法 wire（"max"）时正常写出（能力不丢）。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ReasoningEffortRequestTest {

    private fun seedStore(supportsReasoningEffort: Boolean? = null): ProviderStore {
        val ctx = RuntimeEnvironment.getApplication()
        runBlocking { ctx.appDataStore.edit { it.clear() } }
        val store = ProviderStore(ctx)
        runBlocking {
            store.saveProviders(
                listOf(
                    ProviderConfig(
                        id = "nvidia",
                        apiUrl = "https://api.example.com/v1",
                        models = listOf(
                            ProviderModel(
                                id = "z-ai/glm-5.3",
                                reasoning = true,
                                reasoningEfforts = mapOf("off" to "", "max" to "max"),
                                compat = ProviderCompat(
                                    thinkingFormat = "openrouter",
                                    supportsReasoningEffort = supportsReasoningEffort,
                                ),
                            )
                        ),
                    )
                )
            )
            // providersCache 由 init 的 flow collect 异步刷新；等到「本次 seed 的 compat」真正就位，
            // 而不是仅仅非空（非空可能还是旧值/超时未就绪 → compat=null → 测试偶发失败）。
            withContext(Dispatchers.IO) {
                fun ready() = store.compatFor(MODEL_ID)?.supportsReasoningEffort == supportsReasoningEffort &&
                    store.compatFor(MODEL_ID) != null
                val deadline = System.currentTimeMillis() + 10_000
                while (!ready() && System.currentTimeMillis() < deadline) {
                    delay(20)
                }
                check(ready()) {
                    "ProviderStore 快照未在期限内就绪：supportsReasoningEffort=$supportsReasoningEffort"
                }
            }
        }
        return store
    }

    private companion object {
        const val MODEL_ID = "z-ai/glm-5.3"
    }

    private fun settings(effort: String): SettingsManager = mock<SettingsManager>().also {
        whenever(it.getSystemPrompt(com.meapet.mobile.i18n.AiLanguage.ZH)).thenReturn("你是梅尔")
        whenever(it.getModel()).thenReturn("z-ai/glm-5.3")
        whenever(it.getApiUrl()).thenReturn("https://api.example.com/v1")
        whenever(it.getProtocol()).thenReturn(com.meapet.mobile.client.model.ProtocolKind.OPENAI_COMPLETIONS)
        whenever(it.getReasoningEffort()).thenReturn(effort)
        whenever(it.getTemperature()).thenReturn(0.8)
        whenever(it.getMaxTokens()).thenReturn(1024)
    }

    private fun service(store: ProviderStore, effort: String, engine: FakeHttpClientEngine) = ChatService(
        clientProvider = {
            OpenAiCompatibleClient(
                apiKey = "sk-test", baseUrl = "https://api.example.com/v1",
                text = { res, _ -> "«R$res»" }, engine = engine,
            )
        },
        conversationManager = ConversationManager(),
        settingsManager = settings(effort),
        postProcessScope = CoroutineScope(Dispatchers.Unconfined),
        errorText = { res, _ -> "«R$res»" },
        providerStore = store,
    )

    private fun okResponse() = HttpResponse(
        statusCode = 200,
        body = """{"choices":[{"message":{"role":"assistant","content":"收到"}}]}""".encodeToByteArray(),
        contentType = "application/json",
    )

    private fun requestBody(engine: FakeHttpClientEngine): String {
        val body = engine.requests.last().body as RequestBody.Json
        return body.content
    }

    @Test
    fun `残留非法wire不发reasoning字段`() = runTest {
        val store = seedStore()
        val engine = FakeHttpClientEngine { okResponse() }

        val result = service(store, "high", engine).sendMessage("测试档位校验")

        assertTrue("请求应成功", result.isSuccess)
        val body = requestBody(engine)
        assertFalse("非法 wire 不得写出 reasoning（DSH: 本地即拒）：$body", body.contains("\"reasoning\""))
    }

    @Test
    fun `合法wire正常发reasoning字段`() = runTest {
        val store = seedStore()
        val engine = FakeHttpClientEngine { okResponse() }

        val result = service(store, "max", engine).sendMessage("测试档位校验")

        assertTrue("请求应成功", result.isSuccess)
        val body = requestBody(engine)
        assertTrue("合法 wire 应写出 reasoning_effort（能力不丢）：$body", body.contains("\"reasoning_effort\""))
        assertFalse("不得写 reasoning 对象（nvidia 实测 400）：$body", body.contains("\"reasoning\":{"))
    }

    @Test
    fun `端点不支持reasoning_effort时回落reasoning对象`() = runTest {
        // openrouter 直连：明确 supportsReasoningEffort=false → 仍走 reasoning 对象（不破坏既有行为）
        val store = seedStore(supportsReasoningEffort = false)
        val engine = FakeHttpClientEngine { okResponse() }

        val result = service(store, "max", engine).sendMessage("测试档位校验")

        assertTrue("请求应成功", result.isSuccess)
        val body = requestBody(engine)
        assertTrue("端点明确不支持时仍写 reasoning 对象：$body", body.contains("\"reasoning\":{"))
        assertFalse("不应写 reasoning_effort：$body", body.contains("\"reasoning_effort\""))
    }
}
