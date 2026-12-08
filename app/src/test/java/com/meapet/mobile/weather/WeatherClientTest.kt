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

    /** 实测 2026-11-08 wttr.in 三里屯 j1 响应的裁剪形状（键即是真值）。
     *  weatherCode 266 与本夹具的现象文字（毛毛雨 / Light drizzle）同族，不是随手填的。 */
    private val body = """
        {"current_condition":[
          {"temp_C":"3","weatherCode":"266","lang_zh-cn":[{"value":"毛毛雨"}],"weatherDesc":[{"value":"Light drizzle"}]}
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

    // ── 图标锚：weatherCode（widget-variant-expansion）────────────────

    @Test
    fun `解出 weatherCode`() = runTest {
        val reading = WeatherClient(FakeHttpClientEngine { response(200, body) }).fetch("北京市")
        assertEquals("266", reading?.weatherCode)
    }

    /** 码缺失只是画不出图标（走兜底问号），不该把一条能用的读数判废。 */
    @Test
    fun `缺 weatherCode 仍有读数`() = runTest {
        val noCode = """{"current_condition":[{"temp_C":"5","lang_zh-cn":[{"value":"晴"}]}]}"""
        val reading = WeatherClient(FakeHttpClientEngine { response(200, noCode) }).fetch("北京市")
        assertEquals("5", reading?.tempC)
        assertEquals("晴", reading?.condition)
        assertNull(reading?.weatherCode)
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

    // ── 现象语种随 AI 语种（i18n L4-E，#177）────────────────────────

    @Test
    fun `英文会话请求 lang_en 并解 lang_en 现象`() = runTest {
        val engine = FakeHttpClientEngine {
            response(200, """{"current_condition":[{"temp_C":"3","lang_en":[{"value":"Light drizzle"}],"weatherDesc":[{"value":"Light drizzle"}]}]}""")
        }
        val reading = WeatherClient(engine, language = { com.meapet.mobile.i18n.AiLanguage.EN }).fetch("Beijing")
        assertEquals("Light drizzle", reading?.condition)
        assertTrue(engine.requests.single().url.endsWith("?format=j1&lang=en"))
    }

    @Test
    fun `日文会话请求 lang_ja 并解 lang_ja 现象`() = runTest {
        val engine = FakeHttpClientEngine {
            response(200, """{"current_condition":[{"temp_C":"3","lang_ja":[{"value":"霧雨"}],"weatherDesc":[{"value":"Light drizzle"}]}]}""")
        }
        val reading = WeatherClient(engine, language = { com.meapet.mobile.i18n.AiLanguage.JA }).fetch("東京")
        assertEquals("霧雨", reading?.condition)
        assertTrue(engine.requests.single().url.endsWith("?format=j1&lang=ja"))
    }

    @Test
    fun `en 档缺失仍回落英文 weatherDesc`() = runTest {
        val english = """{"current_condition":[{"temp_C":"-1","weatherDesc":[{"value":"Clear"}]}]}"""
        val reading = WeatherClient(
            FakeHttpClientEngine { response(200, english) },
            language = { com.meapet.mobile.i18n.AiLanguage.EN }
        ).fetch("Beijing")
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
