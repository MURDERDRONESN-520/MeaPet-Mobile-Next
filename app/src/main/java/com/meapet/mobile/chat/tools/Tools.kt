package com.meapet.mobile.chat.tools

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * 可被模型调用的工具契约（从 llz 上游 83aa64f 引进的最小形状）。
 *
 * - [schema] 必须字节级稳定：它属于请求前缀，改动会让服务端 prefix cache 失效一次；
 * - [execute] 返回信封 JSON 字符串，**不抛异常**（协程取消除外）；
 * - [ToolRegistry] 按注册顺序生成一次 tools 数组，之后只读。
 */
interface Tool {
    val name: String
    val schema: JsonObject
    suspend fun execute(argumentsJson: String): String
}

/** 模型返回的一次工具调用。 */
data class ToolCall(val id: String, val name: String, val argumentsJson: String)

/** 工具注册表：顺序即下发的 schemas 顺序，必须稳定。 */
class ToolRegistry(tools: List<Tool>) {
    private val byName: Map<String, Tool> = LinkedHashMap<String, Tool>().also { map ->
        tools.forEach { tool ->
            require(map.put(tool.name, tool) == null) { "重复的工具名：${tool.name}" }
        }
    }

    val schemas: JsonArray = buildJsonArray { tools.forEach { add(it.schema) } }

    suspend fun execute(name: String, argumentsJson: String): String =
        byName[name]?.execute(argumentsJson) ?: ToolEnvelope.error("unknown_tool", "未知工具：$name")
}

/** 工具结果信封：ok / error / message，工具与循环共用。 */
object ToolEnvelope {
    fun ok(message: String): String = buildJsonObject {
        put("ok", true)
        put("message", message)
    }.toString()

    fun error(code: String, message: String): String = buildJsonObject {
        put("ok", false)
        put("error", code)
        put("message", message)
    }.toString()
}
