package com.meapet.mobile.search

import com.meapet.mobile.chat.tools.ToolEnvelope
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

    private fun factory() = WebToolFactory(JsonHttpClient(fakeEngine))

    private fun tools() = factory().create(
        selectedId = "deepseek",
        chatBaseUrl = "https://integrate.api.nvidia.com/v1",
        chatApiKey = "test-chat-key",
        anySearchKey = "",
        reuseDeepSeekKey = true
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
        // 复用开关开、但主 key 空 ⇒ DeepSeek provider 无 key、不可用。
        // 注意宿主端点故意用 NVIDIA——验证不再用 host 白名单把复用判假（人裁 2026-11-25）。
        val noProvider = factory().create(
            selectedId = "deepseek",
            chatBaseUrl = "https://integrate.api.nvidia.com/v1",
            chatApiKey = "",
            anySearchKey = "",
            reuseDeepSeekKey = true
        )
        val obj = Json.parseToJsonElement(noProvider.first().execute("""{"query":"hi"}""")).jsonObject
        assertFalse(obj["ok"]!!.toString().toBoolean())
        assertEquals("not_configured", obj["error"]?.toString()?.trim('"'))
    }

    @Test
    fun `复用开关关时主 key 再全也不给 DeepSeek_只剩 AnySearch`() = runTest {
        // 新语义：开关是「主 key 是不是 DeepSeek 的」声明。关掉后即便主 key 有值，
        // DeepSeek provider 也拿不到 key ⇒ selectedId=deepseek 时无 provider ⇒ not_configured。
        val off = factory().create(
            selectedId = "deepseek",
            chatBaseUrl = "https://api.deepseek.com/v1",
            chatApiKey = "test-chat-key",
            anySearchKey = "",
            reuseDeepSeekKey = false
        )
        val obj = Json.parseToJsonElement(off.first().execute("""{"query":"hi"}""")).jsonObject
        assertFalse(obj["ok"]!!.toString().toBoolean())
        assertEquals("not_configured", obj["error"]?.toString()?.trim('"'))
    }

    @Test
    fun `复用开关开时非 DeepSeek 端点也复用主 LLM key`() = runTest {
        // 主 LLM 端点不是 DeepSeek，但复用开关开着：provider 应可用（不会 not_configured）。
        // 这里只到"provider 非空"——真联网不可取证，借 llz 上游代码作间接证明。
        val withReusedKey = factory().create(
            selectedId = "deepseek",
            chatBaseUrl = "https://integrate.api.nvidia.com/v1",
            chatApiKey = "test-chat-key",
            anySearchKey = "",
            reuseDeepSeekKey = true
        )
        // 非 not_configured 即为可用（失败会落 unavailable：假引擎返回 {} 无法 decode）
        val result = withReusedKey.first().execute("""{"query":"hi"}""")
        val obj = Json.parseToJsonElement(result).jsonObject
        assertNotEquals("not_configured", obj["error"]?.toString()?.trim('"'))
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
