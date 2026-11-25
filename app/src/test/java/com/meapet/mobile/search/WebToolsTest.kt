package com.meapet.mobile.search

import com.meapet.mobile.client.HttpClientEngine
import com.meapet.mobile.client.HttpResponse
import com.meapet.mobile.chat.tools.ToolEnvelope
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 联网工具的离线契约测试：不触网，用假引擎验证 schema 稳定、参数校验与错误信封。
 */
class WebToolsTest {

    private val fakeEngine = object : HttpClientEngine {
        override suspend fun execute(request: com.meapet.mobile.client.HttpRequest): HttpResponse =
            HttpResponse(200, "{}".encodeToByteArray(), "application/json")
        override fun close() = Unit
    }

    @Test
    fun `工具注册表顺序稳定且含两个工具`() {
        val tools = WebTools(fakeEngine)
        val names = tools.registry.schemas.map {
            it.jsonObject["name"]?.toString()?.trim('"')
        }
        assertEquals(listOf("web_search", "web_fetch"), names)
    }

    @Test
    fun `schema 是字节级稳定的 function 定义`() {
        val tools = WebTools(fakeEngine)
        val schema = tools.registry.schemas.first().jsonObject
        assertEquals("function", schema["type"]?.toString()?.trim('"'))
        assertEquals("query", schema["parameters"]?.jsonObject?.get("required")?.jsonArray?.first()?.toString()?.trim('"'))
    }

    @Test
    fun `非法参数返回 error 信封不抛异常`() = runTest {
        val tools = WebTools(fakeEngine)
        val invalid = tools.searchTool.execute("{}")
        val obj = kotlinx.serialization.json.Json.parseToJsonElement(invalid).jsonObject
        assertFalse(obj["ok"]!!.toString().toBoolean())
        assertEquals("invalid_request", obj["error"]?.toString()?.trim('"'))
    }

    @Test
    fun `未知工具名注册表回退 error 信封`() = runTest {
        val result = WebTools(fakeEngine).registry.execute("no_such_tool", "{}")
        assertTrue(result == ToolEnvelope.error("unknown_tool", "未知工具：no_such_tool"))
    }
}
