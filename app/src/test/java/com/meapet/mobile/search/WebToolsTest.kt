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
        deepSeekKey = "test-deepseek-key"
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
    fun `未配置 provider 返回 not_configured 信封`() = runTest {
        // selectedId=deepseek 但 deepSeekKey 空、且聊天端点非 DeepSeek ⇒ 不可复用 ⇒ provider 为空
        val noProvider = factory().create(
            selectedId = "deepseek",
            chatBaseUrl = "https://integrate.api.nvidia.com/v1",
            chatApiKey = "test-chat-key",
            anySearchKey = "",
            deepSeekKey = ""
        )
        val obj = Json.parseToJsonElement(noProvider.first().execute("""{"query":"hi"}""")).jsonObject
        assertFalse(obj["ok"]!!.toString().toBoolean())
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
