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

import android.util.Log
import com.meapet.mobile.client.HttpClientEngine
import com.meapet.mobile.client.HttpMethod
import com.meapet.mobile.client.HttpRequest
import com.meapet.mobile.i18n.AiLanguage
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.net.URLEncoder

/**
 * 一次天气读数：温度（℃）+ 现象文字 + 天气码。
 *
 * [weatherCode] 是 WWO 码表的**稳定类型编码**（`current_condition[0].weatherCode`，
 * 实测 2026-12-07 北京返回 `"176"` 伴 `weatherDesc="Patchy rain nearby"`）——
 * 图标映射只认它，不认现象文字：文字随请求语种变（`lang_zh-cn`/`lang_en`/`lang_ja`），
 * 拿它匹配图标等于把 UI 绑在译文措辞上。码缺失时为 null，图标走兜底。
 */
data class WeatherReading(
    val tempC: String,
    val condition: String,
    val weatherCode: String? = null,
)

/**
 * wttr.in 客户端：免 key、国内可达（实测 2026-11-08 HTTP 200 / 0.7–1.2s）。
 *
 * 只负责"发一发 + 判成败 + 解析"，不含刷新节奏与缓存（那是 [WeatherRepository] 的职责）。
 * 用 [engine] 抽象，单元测试注入 Fake 引擎，无需真实网络。
 *
 * 解析口径（`?format=j1&lang=<wttrLang>`）：
 * - `current_condition[0].temp_C` 字符串温度；
 * - 现象取 `lang_<wttrLang>[0].value`——注意键名带连字符，只能按字符串下标取；
 * - 该语言档缺失时回落 `weatherDesc[0].value`（英文）。
 *
 * 任何非"可用读数"（非 2xx、缺数组、缺字段）都返回 null，不抛异常。
 *
 * i18n L4-E（#177）：现象语种随 AI 语种。[language] 是提供者而非值——每轮现取。
 */
class WeatherClient(
    private val engine: HttpClientEngine,
    private val language: () -> AiLanguage = { AiLanguage.ZH }
) {

    suspend fun fetch(query: String): WeatherReading? {
        return try {
            val lang = language()
            val url = "$BASE_URL/${URLEncoder.encode(query, "UTF-8").replace("+", "%20")}" +
                "?format=j1&lang=${lang.wttrLang}"
            val response = engine.execute(
                HttpRequest(method = HttpMethod.GET, url = url, headers = mapOf("Accept" to "application/json"))
            )
            if (response.statusCode !in 200..299) {
                Log.w(TAG, "wttr.in 非 2xx：${response.statusCode}")
                return null
            }
            val obj = json.parseToJsonElement(response.bodyAsText()).jsonObject
            val current = obj["current_condition"]?.jsonArray?.firstOrNull()?.jsonObject ?: return null
            val temp = current.str("temp_C")?.takeIf { it.isNotBlank() } ?: return null
            val condition = current.localizedCondition(lang) ?: current.enCondition() ?: return null
            // 码可选：缺它只是画不出图标（走兜底），不该把一条能用的读数判废。
            WeatherReading(tempC = temp, condition = condition, weatherCode = current.str("weatherCode"))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "wttr.in 取天气失败：${e.message}")
            null
        }
    }

    private fun kotlinx.serialization.json.JsonObject.localizedCondition(lang: AiLanguage): String? =
        (this["lang_${lang.wttrLang}"] as? kotlinx.serialization.json.JsonArray)
            ?.firstOrNull()?.jsonObject?.str("value")

    private fun kotlinx.serialization.json.JsonObject.enCondition(): String? =
        (this["weatherDesc"] as? kotlinx.serialization.json.JsonArray)
            ?.firstOrNull()?.jsonObject?.str("value")

    private fun kotlinx.serialization.json.JsonObject.str(key: String): String? =
        this[key]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }

    companion object {
        private const val TAG = "WeatherClient"
        private const val BASE_URL = "https://wttr.in"
        private val json = Json { ignoreUnknownKeys = true }
    }
}
