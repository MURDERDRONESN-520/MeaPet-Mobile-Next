/*
 * Copyright (c) 2026 FlexiAtom
 * Copyright (c) 2026 MuXue
 *
 * SPDX-License-Identifier: MIT
 *
 * Permission is hereby granted, free of charge, to any person obtaining a copy
 * of this software and associated documentation files (the "Software"), to deal
 * in the Software without restriction, including without limitation the rights
 * to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
 * copies of the Software, and to permit persons to whom the Software is
 * furnished to do so, subject to the following conditions:
 *
 * The above copyright notice and this permission notice shall be included in all
 * copies or substantial portions of the Software.
 *
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
 * IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
 * FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
 * AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
 * LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
 * OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
 * SOFTWARE.
*/

package com.meapet.mobile.chat.tools

import android.util.Log
import com.meapet.mobile.client.model.ApiRequest
import com.meapet.mobile.client.model.ApiResponse
import kotlinx.coroutines.flow.collect
import kotlinx.serialization.json.JsonObject

/**
 * 一次工具循环的结果。
 *
 * @property finalContent 最终助手回复正文
 * @property rounds 实际请求轮数
 * @property toolCalls 实际执行的工具调用总数
 * @property promptTokens 最近一次请求响应里的真实 `usage.prompt_tokens`（上下文占用条分子）；
 *   provider 没给时为 null。多轮工具每轮都带全量历史，只取最后一轮——即"最近一次请求"的窗口占用。
 */
data class ToolLoopResult(
    val finalContent: String,
    val rounds: Int,
    val toolCalls: Int,
    val promptTokens: Int? = null,
    /** 最后一轮的思考内容（折叠展示用）；无思考为 null。 */
    val reasoning: String? = null,
    /** 请求失败（错误一等公民，不靠异常透传）；成功为 null。 */
    val failure: com.meapet.mobile.chat.pipeline.RequestOutcome.Failure? = null,
    /** 该轮下发的 tools（供 ChatService 判断 tools 拒绝后 fallback）。 */
    val toolsUsed: Boolean = true,
)

/** 工具调用轮次上限（与拦截提示共用同一常量，避免两处漂移）。 */
internal const val MAX_TOOL_ROUNDS: Int = 12
/** 单轮最多执行多少工具调用。 */
internal const val MAX_TOOL_CALLS_PER_ROUND: Int = 8
/** 轮次用尽后允许的请求余量（模型收到上限提示后通常一轮就收尾）。 */
internal const val MAX_TOOL_GRACE_ROUNDS: Int = 2

private const val TAG = "ChatToolLoop"

/**
 * 通用工具循环（OpenAI 兼容 tools / tool_calls），llz 同款流程的我方适配版。
 *
 * 我方与 llz 的差异：不解析 `rawAssistantJson` / `usage`（我方 ChatMessage 无这些字段），
 * 只保留循环契约——原样回灌 assistant 的 tool_calls、全程 tool_choice=auto、轮次用尽在
 * 执行端拦截、单轮调用上限、工具错误作为 tool 消息返回。
 *
 * @param onTranscript 工具的每次调用与结果（供上层写历史/展示）
 */
class ChatToolLoop(
    /** 请求管道（step 驱动每轮请求走它，错误一等公民）。 */
    private val executor: com.meapet.mobile.chat.pipeline.RequestExecutor,
    private val registry: ToolRegistry,
    private val maxRounds: Int = MAX_TOOL_ROUNDS,
    private val maxCallsPerRound: Int = MAX_TOOL_CALLS_PER_ROUND,
    /** 受保护工具执行（DSH core/tools）；默认单实例，可注入 Fake 独立验收。 */
    private val executionPipeline: ToolExecutionPipeline = DefaultToolExecutionPipeline(),
) {
    val hint: String? get() = registry.hint

    suspend fun run(
        protocol: com.meapet.mobile.client.model.ProtocolKind = com.meapet.mobile.client.model.ProtocolKind.OPENAI_COMPLETIONS,
        effort: String = "",
        /** 快照用：当前 provider 与系统提示词（ChatService 传入）。 */
        provider: String = "",
        apiKey: String = "",
        baseUrl: String = "",
        systemPrompt: String = "",
        compat: com.meapet.mobile.settings.ProviderCompat? = null,
        model: String,
        messages: List<JsonObject>,
        temperature: Double?,
        maxTokens: Int?,
        turnId: String = "",
        /** 工具轮的 assistant 片段与 tool 结果（供调用方整轮落库；失败/取消时不落）。 */
        onTranscript: (com.meapet.mobile.chat.ChatMessage) -> Unit = {},
        /** 工具轮附带正文时即时上抛给 UI（连发气泡）；与 onTranscript 是同一条记录。 */
        onVisibleFragment: (com.meapet.mobile.chat.ChatMessage) -> Unit = {},
        /** 流式临时预览（source-audit-fixes）：null=清预览，仅显示不落库。 */
        onPreview: ((String?) -> Unit)? = null,
        onToolCall: (name: String, result: String) -> Unit = { _, _ -> },
        /** 每轮请求记一条快照（与主路径同口径）；tools 是该轮实际下发的 schema。 */
        onSnapshot: suspend (com.meapet.mobile.chat.RequestSnapshot) -> Unit = {},
        /** 工具调用/结果事件（由 ChatService 写入 session log；无 log 时可省）。 */
        onToolEvent: ToolEventSink = { _, _, _ -> },
    ): ToolLoopResult {
        val conversation = messages.toMutableList()
        var totalCalls = 0
        var toolRoundsUsed = 0
        var round = 0
        var lastPromptTokens: Int? = null
        var lastReasoning: String? = null

        while (true) {
            if (round >= maxRounds + MAX_TOOL_GRACE_ROUNDS) {
                throw IllegalStateException("工具调用轮次已达上限，模型仍未给出最终回复")
            }
            round++

            // 每轮请求记一条快照（工具循环多轮，与主路径同口径）
            runCatching {
                onSnapshot(com.meapet.mobile.chat.RequestSnapshot(
                    turnId = turnId,
                    provider = provider,
                    model = model,
                    effort = effort,
                    maxTokens = maxTokens,
                    systemPrompt = systemPrompt,
                    tools = kotlinx.serialization.json.Json.encodeToString(
                        kotlinx.serialization.json.JsonArray.serializer(), registry.schemas,
                    ),
                ))
            }
            // step 驱动：每轮请求走请求管道（错误一等公民，不靠异常透传）
            val outcome = executor.execute(
                protocol = protocol,
                model = model,
                provider = provider,
                apiKey = apiKey,
                baseUrl = baseUrl,
                messages = conversation,
                temperature = temperature,
                maxTokens = maxTokens,
                tools = registry.schemas,
                effort = effort,
                compat = compat,
                turnId = turnId,
                stream = true,
                onPreview = onPreview,
            )
            if (outcome is com.meapet.mobile.chat.pipeline.RequestOutcome.Failure) {
                return ToolLoopResult("", round, totalCalls, lastPromptTokens, lastReasoning, outcome, toolsUsed = true)
            }
            if (outcome is com.meapet.mobile.chat.pipeline.RequestOutcome.Cancelled) {
                throw kotlinx.coroutines.CancellationException(outcome.reason)
            }
            // 逐帧聚合（流式多帧 / 非流式单帧同构）；非流式末帧 rawBody 走完整解析。
            val parser = com.meapet.mobile.chat.pipeline.DefaultResponseParser()
            var aggregatedContent: String? = null
            var aggregatedReasoning: String? = null
            var aggregatedTokens: Int? = null
            var calls = emptyList<com.meapet.mobile.chat.tools.ToolCall>()
            (outcome as com.meapet.mobile.chat.pipeline.RequestOutcome.Success).frames.collect { frame ->
                val parsed = parser.parseFrame(frame, protocol)
                parsed.content?.let { aggregatedContent = aggregatedContent.orEmpty() + it }
                parsed.reasoning?.let { aggregatedReasoning = aggregatedReasoning.orEmpty() + it }
                parsed.promptTokens?.let { aggregatedTokens = it }
                if (parsed.toolCalls.isNotEmpty()) calls = parsed.toolCalls
            }
            // 每轮覆盖：返回时只带最后一轮（最近一次请求）的真实 usage。
            lastPromptTokens = aggregatedTokens
            lastReasoning = aggregatedReasoning
            if (calls.isEmpty()) {
                val content = aggregatedContent?.takeIf { it.isNotBlank() }
                    ?: throw IllegalStateException("API 响应中没有有效的回复内容")
                Log.d(TAG, "Tool loop finished in $round round(s), $totalCalls tool call(s)")
                return ToolLoopResult(content, round, totalCalls, lastPromptTokens, lastReasoning)
            }

            val intercept = toolRoundsUsed >= maxRounds
            // 原样回灌 assistant 的 tool_calls（含全部字段），不重拼
            conversation += ApiRequest.assistantToolCallsMessage(calls)

            // 整轮事务记录：这一轮的 assistant（可能带正文）入 transcript，供调用方落历史。
            // 注意这里只交出「记录」，是否落库由调用方在整轮成功后决定（失败/取消丢弃）。
            val fragment = aggregatedContent.orEmpty()
            val assistantRecord = com.meapet.mobile.chat.ChatMessage(
                role = com.meapet.mobile.chat.ChatRole.assistant,
                content = fragment,
                turnId = turnId,
                // tool_calls 必须随消息落库：只靠内存 conversation 回灌，进程重启后历史里
                // 只剩 tool 消息，下一轮请求因缺配对 assistant 报 400（tool-call-history-pairing）。
                toolCalls = calls,
            )
            onTranscript(assistantRecord)
            // 连发气泡：工具轮附带正文时立即上屏（同一条记录，最终回复不会重复它）
            if (fragment.isNotBlank()) onVisibleFragment(assistantRecord)

            var executed = 0
            val roundNo = if (intercept) maxRounds else toolRoundsUsed + 1
            // 受保护执行（DSH core/tools）：一条输入一条 outcome，abort 后剩余 SKIPPED，
            // 事件由管线统一发——不再在循环里直接 registry.execute。
            val batch = executionPipeline.executeBatch(
                calls = calls,
                dispatch = { call ->
                    when {
                        intercept -> toolRoundLimitEnvelope()
                        executed >= maxCallsPerRound -> ToolEnvelope.error(
                            "too_many_calls", "单轮工具调用超过上限，未执行；请减少调用数量后重试"
                        )
                        else -> {
                            executed++
                            totalCalls++
                            registry.execute(call.name, call.argumentsJson)
                        }
                    }
                },
                onEvent = onToolEvent,
            )
            for (outcome in batch.outcomes) {
                val call = outcome.call
                val result = outcome.content
                conversation += ApiRequest.toolMessage(call.id, withRoundCounter(result, roundNo), call.name)
                onTranscript(
                    com.meapet.mobile.chat.ChatMessage(
                        role = com.meapet.mobile.chat.ChatRole.tool,
                        content = result,
                        turnId = turnId,
                        toolCallId = call.id,
                        toolName = call.name
                    )
                )
                onToolCall(call.name, result)
            }
            if (intercept) {
                Log.w(TAG, "Round $round: intercepted ${calls.size} call(s) (round limit)")
            } else {
                toolRoundsUsed++
                Log.d(TAG, "Round $round: executed $executed/${calls.size} tool call(s)")
            }
        }
    }

    private fun withRoundCounter(content: String, roundNo: Int): String {
        val remaining = (maxRounds - roundNo).coerceAtLeast(0)
        val hint = when {
            remaining == 0 -> "（已达上限，请直接回答）"
            remaining <= 2 -> "（接近上限，请尽快用文字回答）"
            else -> ""
        }
        return "$content\n\n【工具调用轮次】$roundNo/$maxRounds$hint"
    }

    private fun toolRoundLimitEnvelope(): String = ToolEnvelope.error(
        "tool_round_limit",
        "工具调用轮次已达上限，本次调用未执行；请不要再调用任何工具，直接基于上文已有信息用文字回答用户"
    )
}
