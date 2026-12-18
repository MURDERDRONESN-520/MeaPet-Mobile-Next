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

package com.meapet.mobile.search

import com.meapet.mobile.chat.tools.ToolEnvelope
import com.meapet.mobile.config.WebSearchProviderId
import com.meapet.mobile.chat.tools.ToolRegistry
import com.meapet.mobile.client.HttpClientEngine
import com.meapet.mobile.client.HttpResponse
import com.meapet.mobile.client.JsonHttpClient
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 联网工具的离线契约测试（llz 形状）：不触网，用假引擎验证 schema 字节级稳定、
 * 参数校验与错误信封。provider/key 由 WebToolFactory 按设置注入。
 */
class WebToolsTest {

    private val fakeEngine = object : HttpClientEngine {
        override suspend fun execute(request: com.meapet.mobile.client.HttpRequest): HttpResponse =
            HttpResponse(200, "{}".encodeToByteArray(), "application/json")
        override fun close() = Unit
    }

    /** 记录请求 URL/头/体的假引擎：验证自定义端点、协议路径与鉴权头。 */
    private class RecordingEngine(private val body: String) : HttpClientEngine {
        val requests = mutableListOf<com.meapet.mobile.client.HttpRequest>()
        val urls get() = requests.map { it.url }

        override suspend fun execute(request: com.meapet.mobile.client.HttpRequest): HttpResponse {
            requests += request
            return HttpResponse(200, body.encodeToByteArray(), "application/json")
        }

        override fun close() = Unit
    }

    private fun factory() = WebToolFactory(JsonHttpClient(fakeEngine))

    private fun tools() = factory().create(
        mode = WebSearchProviderId.DEEPSEEK,
        chatBaseUrl = "https://integrate.api.nvidia.com/v1",
        chatApiKey = "test-chat-key",
        anySearchKey = "",
    )

    @Test
    fun `工厂产出两个工具且顺序稳定`() {
        assertEquals(listOf("web_search", "web_fetch"), tools().map { it.name })
    }

    @Test
    fun `schema 是字节级稳定的 OpenAI function 定义`() {
        val schema = tools().first().schema.jsonObject
        // OpenAI 兼容规范：type=function，name/description/parameters 必须包在 function 里。
        // 平铺会让服务端 400（missing field function），真机 NVIDIA 端点已实证。
        assertEquals("function", schema["type"]?.toString()?.trim('"'))
        val fn = schema["function"]?.jsonObject ?: error("缺 function 包裹层")
        assertEquals("web_search", fn["name"]?.toString()?.trim('"'))
        assertEquals(
            "query",
            fn["parameters"]?.jsonObject?.get("required")?.jsonArray?.first()?.toString()?.trim('"')
        )
    }

    @Test
    fun `非法参数返回 error 信封不抛异常`() = runTest {
        val obj = Json.parseToJsonElement(tools().first().execute("{}")).jsonObject
        assertFalse(obj["ok"]!!.toString().toBoolean())
        assertEquals("invalid_request", obj["error"]?.toString()?.trim('"'))
    }

    @Test
    fun `主 LLM key 空时返回 not_configured 信封`() = runTest {
        // DEEPSEEK 档但主 key 空 ⇒ DeepSeek provider 无 key、不可用。
        // 注意宿主端点故意用 NVIDIA——验证不再按 host 判可用性（人裁 2026-11-25）。
        val noProvider = factory().create(
            mode = WebSearchProviderId.DEEPSEEK,
            chatBaseUrl = "https://integrate.api.nvidia.com/v1",
            chatApiKey = "",
            anySearchKey = "",
            )
        val obj = Json.parseToJsonElement(noProvider.first().execute("""{"query":"hi"}""")).jsonObject
        assertFalse(obj["ok"]!!.toString().toBoolean())
        assertEquals("not_configured", obj["error"]?.toString()?.trim('"'))
    }

    @Test
    fun `AnySearch档匿名可用_DeepSeek档无key则not_configured`() = runTest {
        // 三档：ANYSEARCH 档匿名可用（isAvailable 恒 true）；DEEPSEEK 档主 key 空则无 provider。
        val any = factory().create(
            mode = WebSearchProviderId.ANYSEARCH,
            chatBaseUrl = "https://api.deepseek.com/v1",
            chatApiKey = "",
            anySearchKey = "",
        )
        assertNotEquals(
            "not_configured",
            Json.parseToJsonElement(any.first().execute("""{"query":"hi"}""")).jsonObject["error"]?.toString()?.trim('"')
        )
        val ds = factory().create(
            mode = WebSearchProviderId.DEEPSEEK,
            chatBaseUrl = "https://api.deepseek.com/v1",
            chatApiKey = "",
            anySearchKey = "",
        )
        assertEquals(
            "not_configured",
            Json.parseToJsonElement(ds.first().execute("""{"query":"hi"}""")).jsonObject["error"]?.toString()?.trim('"')
        )
    }

    @Test
    fun `DeepSeek档非DeepSeek端点也复用主 LLM key`() = runTest {
        // 主 LLM 端点不是 DeepSeek，但 DEEPSEEK 档照旧复用主 key：provider 应可用。
        // 这里只到"provider 非空"——真联网不可取证，借 llz 上游代码作间接证明。
        val withReusedKey = factory().create(
            mode = WebSearchProviderId.DEEPSEEK,
            chatBaseUrl = "https://integrate.api.nvidia.com/v1",
            chatApiKey = "test-chat-key",
            anySearchKey = "",
            )
        // 非 not_configured 即为可用（失败会落 unavailable：假引擎返回 {} 无法 decode）
        val result = withReusedKey.first().execute("""{"query":"hi"}""")
        val obj = Json.parseToJsonElement(result).jsonObject
        assertNotEquals("not_configured", obj["error"]?.toString()?.trim('"'))
    }

    @Test
    fun `自定义档走纯搜索接口_OpenAI 兼容用 Bearer`() = runTest {
        val engine = RecordingEngine(
            """{"results":[{"title":"A","url":"https://example.com/a","snippet":"片段"}]}"""
        )
        val tools = WebToolFactory(JsonHttpClient(engine)).create(
            mode = WebSearchProviderId.CUSTOM,
            chatBaseUrl = "",
            chatApiKey = "",
            anySearchKey = "",
            customEndpoint = "https://search.example.com/v1/",
            customKey = "sk-custom",
        )

        assertEquals(listOf("web_search", "web_fetch"), tools.map { it.name })

        val obj = Json.parseToJsonElement(
            tools.first().execute("""{"query":"hi"}""")
        ).jsonObject
        assertTrue(obj["ok"]!!.toString().toBoolean())
        assertEquals(1, obj["results"]!!.jsonArray.size)

        val request = engine.requests.single()
        assertEquals("https://search.example.com/v1/search", request.url)
        assertEquals("Bearer sk-custom", request.headers["Authorization"])
        val body = Json.parseToJsonElement(
            (request.body as com.meapet.mobile.client.RequestBody.Json).content
        ).jsonObject
        assertEquals("hi", body["query"]?.toString()?.trim('"'))
        assertTrue("max_results" in body)
    }

    @Test
    fun `自定义档 Anthropic 协议用 x-api-key 并解 code-data 信封`() = runTest {
        val engine = RecordingEngine(
            """{"code":0,"data":{"results":[
               {"title":"C","url":"https://example.com/c","snippet":"简介"}
            ]}}"""
        )
        val tools = WebToolFactory(JsonHttpClient(engine)).create(
            mode = WebSearchProviderId.CUSTOM,
            chatBaseUrl = "",
            chatApiKey = "",
            anySearchKey = "",
            customProtocol = com.meapet.mobile.config.WebSearchProtocol.ANTHROPIC,
            customEndpoint = "https://search.example.com/v1",
            customKey = "sk-ant",
        )

        val obj = Json.parseToJsonElement(
            tools.first().execute("""{"query":"hi"}""")
        ).jsonObject
        assertEquals(1, obj["results"]!!.jsonArray.size)

        val request = engine.requests.single()
        assertEquals("https://search.example.com/v1/search", request.url)
        assertEquals("sk-ant", request.headers["x-api-key"])
        assertEquals("2023-06-01", request.headers["anthropic-version"])
        assertFalse("Authorization" in request.headers)
    }

    @Test
    fun `自定义档 web_fetch 拼 fetch 路径并读正文`() = runTest {
        val engine = RecordingEngine("""{"title":"标题","content":"正文"}""")
        val tools = WebToolFactory(JsonHttpClient(engine)).create(
            mode = WebSearchProviderId.CUSTOM,
            chatBaseUrl = "",
            chatApiKey = "",
            anySearchKey = "",
            customEndpoint = "https://search.example.com/v1",
        )

        val obj = Json.parseToJsonElement(
            tools[1].execute("""{"url":"https://example.com/page"}""")
        ).jsonObject
        assertTrue(obj["ok"]!!.toString().toBoolean())
        assertEquals("正文", obj["content"]?.toString()?.trim('"'))

        val request = engine.requests.single()
        assertEquals("https://search.example.com/v1/fetch", request.url)
        val body = Json.parseToJsonElement(
            (request.body as com.meapet.mobile.client.RequestBody.Json).content
        ).jsonObject
        assertEquals("https://example.com/page", body["url"]?.toString()?.trim('"'))
    }

    @Test
    fun `自定义档兼容 Tavily 的 content 与 extract 形状`() = runTest {
        val engine = object : HttpClientEngine {
            val urls = mutableListOf<String>()

            override suspend fun execute(request: com.meapet.mobile.client.HttpRequest): HttpResponse {
                urls += request.url
                val body = when {
                    request.url.endsWith("/search") ->
                        """{"results":[{"title":"T","url":"https://example.com/a","content":"摘要正文"}]}"""
                    request.url.endsWith("/fetch") -> "{}"
                    request.url.endsWith("/extract") ->
                        """{"results":[{"url":"https://example.com/a","title":"T","raw_content":"网页正文"}]}"""
                    else -> "{}"
                }
                val status = if (request.url.endsWith("/fetch")) 404 else 200
                return HttpResponse(status, body.encodeToByteArray(), "application/json")
            }

            override fun close() = Unit
        }
        val tools = WebToolFactory(JsonHttpClient(engine)).create(
            mode = WebSearchProviderId.CUSTOM,
            chatBaseUrl = "",
            chatApiKey = "",
            anySearchKey = "",
            customEndpoint = "https://api.tavily.com",
            customKey = "tvly-test",
        )

        val search = Json.parseToJsonElement(
            tools.first().execute("""{"query":"hi"}""")
        ).jsonObject
        assertEquals(
            "摘要正文",
            search["results"]!!.jsonArray.first().jsonObject["snippet"]?.toString()?.trim('"')
        )

        val fetch = Json.parseToJsonElement(
            tools[1].execute("""{"url":"https://example.com/a"}""")
        ).jsonObject
        assertTrue(fetch["ok"]!!.toString().toBoolean())
        assertEquals("网页正文", fetch["content"]?.toString()?.trim('"'))

        assertEquals(
            listOf(
                "https://api.tavily.com/search",
                "https://api.tavily.com/fetch",
                "https://api.tavily.com/extract",
            ),
            engine.urls
        )
    }

    @Test
    fun `自定义档端点为空时 not_configured`() = runTest {
        val noEndpoint = factory().create(
            mode = WebSearchProviderId.CUSTOM,
            chatBaseUrl = "",
            chatApiKey = "",
            anySearchKey = "",
            customEndpoint = "",
        )
        val obj = Json.parseToJsonElement(
            noEndpoint.first().execute("""{"query":"hi"}""")
        ).jsonObject
        assertEquals("not_configured", obj["error"]?.toString()?.trim('"'))
    }

    @Test
    fun `未知工具名注册表回退 error 信封`() = runTest {
        val registry = ToolRegistry(tools())
        assertEquals(
            ToolEnvelope.error("unknown_tool", "未知工具：no_such_tool"),
            registry.execute("no_such_tool", "{}")
        )
    }
}
