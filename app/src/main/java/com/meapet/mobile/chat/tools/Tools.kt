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

package com.meapet.mobile.chat.tools

import kotlinx.serialization.Serializable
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

    /** 可选：拼进首条 system 的固定使用说明（必须字节稳定，不含动态内容）。 */
    val hint: String? get() = null

    suspend fun execute(argumentsJson: String): String
}

/**
 * 带 turn 生命周期的工具（有暂存状态的工具实现它；无状态工具如 web 搜索无需实现）。
 * - onTurnStart：新 turn 开始前清掉上一轮残留；
 * - onTurnSuccess：整个 turn 成功后提交暂存；
 * - onTurnAbort：失败/取消时丢弃暂存。
 */
interface TurnScoped {
    fun onTurnStart()
    suspend fun onTurnSuccess()
    fun onTurnAbort()
}

/** 模型返回的一次工具调用。@Serializable 供历史落库——assistant 的 tool_calls 必须随消息一起持久化，
 * 否则重建请求时 tool 消息找不到配对的 assistant，OpenAI 兼容端点报 400。 */
@Serializable
data class ToolCall(val id: String, val name: String, val argumentsJson: String)

/**
 * 工具注册表：顺序即下发的 schemas 顺序，必须稳定；同时扇出 turn 生命周期。
 *
 * ## 静态工具 + 动态工具
 * [tools] 是进程内固定的一组（web / 记事本）；[dynamicTools] 是每轮现取的快照
 * （MCP 服务器刷新后工具面会变）。两者合成后的名字必须唯一——MCP 侧在
 * `McpManager` 里已加 `mcp_` 前缀并做过跨服务器去重，静态工具名不会撞上。
 *
 * 为什么不做成"刷新时重建 ChatService"：ChatService 是进程级单例，重建会丢在途 turn；
 * 注册表每轮读一次快照最便宜，且 MCP 正在重连时旧工具仍可用。
 *
 * @param tools 固定工具（顺序稳定）
 * @param turnHooks 与工具无关的 turn 生命周期钩子
 * @param dynamicTools 每轮现取的额外工具；默认空（单测/无 MCP 时行为不变）
 */
class ToolRegistry(
    private val tools: List<Tool>,
    turnHooks: List<TurnScoped> = emptyList(),
    private val dynamicTools: () -> List<Tool> = { emptyList() },
) {
    init {
        // 构造期先校验一遍固定工具，动态冲突留到运行时按名字去重（见 allTools）
        val seen = mutableSetOf<String>()
        tools.forEach { tool ->
            require(seen.add(tool.name)) { "重复的工具名：${tool.name}" }
        }
    }

    private val staticHooks: List<TurnScoped> =
        (tools.filterIsInstance<TurnScoped>() + turnHooks).distinct()

    /** 当前一轮的工具面：固定 + 动态；动态里与固定/彼此重名的条目会被跳过（不让请求 400）。 */
    private fun allTools(): List<Tool> {
        val dynamic = dynamicTools()
        if (dynamic.isEmpty()) return tools
        val seen = tools.mapTo(mutableSetOf()) { it.name }
        return tools + dynamic.filter { seen.add(it.name) }
    }

    val schemas: JsonArray
        get() = buildJsonArray { allTools().forEach { add(it.schema) } }

    /** 各工具非空 hint 按注册顺序换行连接；全无则为 null。 */
    val hint: String?
        get() = allTools().mapNotNull { it.hint?.takeIf { h -> h.isNotBlank() } }
            .takeIf { it.isNotEmpty() }
            ?.joinToString("\n")

    suspend fun execute(name: String, argumentsJson: String): String =
        allTools().firstOrNull { it.name == name }?.execute(argumentsJson)
            ?: ToolEnvelope.error("unknown_tool", "未知工具：$name")

    fun turnStart() = allScoped().forEach { it.onTurnStart() }
    suspend fun turnSuccess() = allScoped().forEach { it.onTurnSuccess() }
    fun turnAbort() = allScoped().forEach { it.onTurnAbort() }

    private fun allScoped(): List<TurnScoped> =
        (staticHooks + allTools().filterIsInstance<TurnScoped>()).distinct()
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
