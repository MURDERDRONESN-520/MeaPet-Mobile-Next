package com.meapet.mobile.search

import com.meapet.mobile.chat.tools.Tool
import com.meapet.mobile.chat.tools.ToolEnvelope
import com.meapet.mobile.client.HttpClientEngine
import com.meapet.mobile.client.HttpMethod
import com.meapet.mobile.client.HttpRequest
import com.meapet.mobile.client.RequestBody
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/**
 * 联网工具：web_search / web_fetch（从 llz 上游 83aa64f 引进，按我方架构适配）。
 *
 * 与 llz 的差异：不引入它的 WebProvider 多档抽象与设置页 provider 选择面——
 * 我方已有 Tavily 检索口径（keyless）与统一的 [HttpClientEngine]，直接用它俩，
 * 保持"端侧不发额外 key 配置面"的既有裁定。工具资格独立于记忆模式/总开关（7f96bd2）。
 */
private const val WEB_TIMEOUT_MS = 15_000L
private const val MAX_QUERY_CHARS = 128
private const val MAX_URL_CHARS = 2048
private const val MAX_FETCH_CHARS = 8_000
private const val MAX_RESULT_CHARS = 6_000
private const val TAVILY_URL = "https://api.tavily.com/search"

private val json = Json { ignoreUnknownKeys = true }

/** 联网工具集：两个工具共用一个 HTTP 引擎。 */
class WebTools(private val engine: HttpClientEngine) {

    /** 模型可调用的 web_search：走 Tavily keyless，返回归一化资料行。 */
    val searchTool = object : Tool {
        override val name = "web_search"
        override val schema = webFunction(
            name,
            "搜索互联网获取即时信息。返回若干条标题与摘要，用于回答时效性问题或用户明确要求联网的问题。",
            "query"
        ) {
            put("query", stringSchema("搜索关键词"))
        }

        override suspend fun execute(argumentsJson: String): String {
            val query = parseArguments(argumentsJson).string("query")
                ?.takeIf { it.isNotBlank() && it.length <= MAX_QUERY_CHARS }
                ?: return ToolEnvelope.error("invalid_request", "query 缺失或过长")
            return try {
                val body = buildJsonObject {
                    put("query", query)
                    put("max_results", 5)
                    put("search_depth", "basic")
                }.toString()
                val response = engine.execute(
                    HttpRequest(
                        method = HttpMethod.POST,
                        url = TAVILY_URL,
                        headers = mapOf(
                            "Accept" to "application/json",
                            "Content-Type" to "application/json",
                            "X-Tavily-Access-Mode" to "keyless"
                        ),
                        body = RequestBody.Json(body)
                    )
                )
                if (response.statusCode !in 200..299) {
                    return ToolEnvelope.error("unavailable", "检索服务返回 HTTP ${response.statusCode}")
                }
                val lines = json.parseToJsonElement(response.bodyAsText()).jsonObject["results"]
                    ?.jsonArray?.mapNotNull { hit ->
                        val title = hit.jsonObject["title"]?.jsonPrimitive?.contentOrNull.orEmpty()
                        val content = hit.jsonObject["content"]?.jsonPrimitive?.contentOrNull.orEmpty()
                        val url = hit.jsonObject["url"]?.jsonPrimitive?.contentOrNull.orEmpty()
                        listOf(title, content, url).filter { it.isNotBlank() }.joinToString(" | ").takeIf { it.isNotBlank() }
                    } ?: emptyList()
                if (lines.isEmpty()) ToolEnvelope.error("not_found", "没有检索到相关结果")
                else ToolEnvelope.ok(lines.joinToString("\n").takeWholeChars(MAX_RESULT_CHARS))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                ToolEnvelope.error("unavailable", "检索失败：${e.safeToolMessage()}")
            }
        }
    }

    /** 模型可调用的 web_fetch：抓取指定 URL 的正文（仅 http/https）。 */
    val fetchTool = object : Tool {
        override val name = "web_fetch"
        override val schema = webFunction(
            name,
            "读取指定网页的正文内容。仅支持 http/https 的公开网页。",
            "url"
        ) {
            put("url", stringSchema("要读取的网页地址"))
        }

        override suspend fun execute(argumentsJson: String): String {
            val url = parseArguments(argumentsJson).string("url")
                ?.takeIf { it.isNotBlank() && it.length <= MAX_URL_CHARS && isWebUrl(it) }
                ?: return ToolEnvelope.error("invalid_request", "url 缺失、过长或不是 http/https 地址")
            return try {
                val response = engine.execute(
                    HttpRequest(method = HttpMethod.GET, url = url, headers = mapOf("Accept" to "text/html"))
                )
                if (response.statusCode !in 200..299) {
                    return ToolEnvelope.error("access_denied", "网页返回 HTTP ${response.statusCode}")
                }
                val page = stripHtml(response.bodyAsText()).takeWholeChars(MAX_FETCH_CHARS)
                if (page.isBlank()) ToolEnvelope.error("not_found", "网页正文为空")
                else ToolEnvelope.ok(page)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                ToolEnvelope.error("unavailable", "读取失败：${e.safeToolMessage()}")
            }
        }
    }

    /** 注册顺序稳定，tools 数组字节级稳定。 */
    val registry = com.meapet.mobile.chat.tools.ToolRegistry(listOf(searchTool, fetchTool))

    private fun parseArguments(raw: String): JsonObject = try {
        json.parseToJsonElement(raw).jsonObject
    } catch (_: Exception) {
        JsonObject(emptyMap())
    }

    private fun JsonObject.string(key: String): String? = (get(key) as? JsonPrimitive)?.contentOrNull

    private fun isWebUrl(url: String): Boolean =
        url.startsWith("http://", ignoreCase = true) || url.startsWith("https://", ignoreCase = true)

    private fun stripHtml(html: String): String = html
        .replace(Regex("(?is)<script[^>]*>.*?</script>"), " ")
        .replace(Regex("(?is)<style[^>]*>.*?</style>"), " ")
        .replace(Regex("(?s)<[^>]+>"), " ")
        .replace(Regex("&nbsp;"), " ")
        .replace(Regex("&amp;"), "&")
        .replace(Regex("\\s+"), " ")
        .trim()

    /** 异常消息可能含响应体，限长且不外泄堆栈。 */
    private fun Throwable.safeToolMessage(): String =
        message?.take(120) ?: this::class.java.simpleName

    private fun String.takeWholeChars(max: Int): String =
        if (length <= max) this else take(max) + "…"
}

private fun stringSchema(description: String): JsonObject = buildJsonObject {
    put("type", "string")
    put("description", description)
}

private fun webFunction(
    name: String,
    description: String,
    required: String,
    properties: JsonObjectBuilder.() -> Unit
): JsonObject = buildJsonObject {
    put("type", "function")
    put("name", name)
    put("description", description)
    put(
        "parameters",
        buildJsonObject {
            put("type", "object")
            put("properties", buildJsonObject(properties))
            put("required", buildJsonArray { add(JsonPrimitive(required)) })
        }
    )
}
