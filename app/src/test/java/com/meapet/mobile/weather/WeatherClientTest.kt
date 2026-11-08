package com.meapet.mobile.weather

import com.meapet.mobile.client.HttpMethod
import com.meapet.mobile.client.HttpResponse
import com.meapet.mobile.client.test.FakeHttpClientEngine
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.test.assertEquals

class WeatherClientTest {

    private fun response(status: Int, body: String) =
        HttpResponse(status, body.toByteArray(), "application/json")

    /** 实测 2026-11-08 wttr.in 三里屯 j1 响应的裁剪形状（键即是真值）。 */
    private val body = """
        {"current_condition":[
          {"temp_C":"3","lang_zh-cn":[{"value":"毛毛雨"}],"weatherDesc":[{"value":"Light drizzle"}]}
        ]}
    """.trimIndent()

    @Test
    fun `请求是带查询串与中文语言的 GET`() = runTest {
        val engine = FakeHttpClientEngine { response(200, body) }
        WeatherClient(engine).fetch("北京市 东华门街道")
        val request = engine.requests.single()
        assertEquals(HttpMethod.GET, request.method)
        assertTrue(request.url.startsWith("https://wttr.in/"))
        assertTrue(request.url.contains("%E4%B8%9C%E5%8D%8E%E9%97%A8%E8%A1%97%E9%81%93"))
        assertTrue(request.url, request.url.endsWith("?format=j1&lang=zh-cn"))
    }

    @Test
    fun `2xx 解出温度与中文现象`() = runTest {
        val reading = WeatherClient(FakeHttpClientEngine { response(200, body) }).fetch("北京市")
        assertEquals("3", reading?.tempC)
        assertEquals("毛毛雨", reading?.condition)
    }

    @Test
    fun `中文档缺失回落英文 weatherDesc`() = runTest {
        val english = """
            {"current_condition":[{"temp_C":"-1","weatherDesc":[{"value":"Clear"}]}]}
        """.trimIndent()
        val reading = WeatherClient(FakeHttpClientEngine { response(200, english) }).fetch("北京市")
        assertEquals("-1", reading?.tempC)
        assertEquals("Clear", reading?.condition)
    }

    @Test
    fun `缺温度或缺现象即失败`() = runTest {
        val noTemp = """{"current_condition":[{"lang_zh-cn":[{"value":"晴"}]}]}"""
        val noCond = """{"current_condition":[{"temp_C":"5"}]}"""
        assertNull(WeatherClient(FakeHttpClientEngine { response(200, noTemp) }).fetch("北京市"))
        assertNull(WeatherClient(FakeHttpClientEngine { response(200, noCond) }).fetch("北京市"))
    }

    @Test
    fun `非 2xx 或损坏体即失败`() = runTest {
        assertNull(WeatherClient(FakeHttpClientEngine { response(500, "") }).fetch("北京市"))
        assertNull(WeatherClient(FakeHttpClientEngine { response(200, "not-json") }).fetch("北京市"))
        assertNull(WeatherClient(FakeHttpClientEngine { response(200, """{"nope":1}""") }).fetch("北京市"))
    }
}
