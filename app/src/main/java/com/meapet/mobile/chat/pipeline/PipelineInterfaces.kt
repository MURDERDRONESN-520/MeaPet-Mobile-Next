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

package com.meapet.mobile.chat.pipeline

import com.meapet.mobile.client.model.ProtocolKind
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject

/**
 * 管道模块接口（capability seam 三角色：Service Definition / Provider / Consumer）。
 *
 * 每个接口都有默认实现（后续小模块）与 Fake 实现（单测），Consumer 只依赖接口。
 */

/** 请求组装：当前选择 + canonical messages + tools → FrozenRequest。 */
interface RequestAssembler {
    fun assemble(
        protocol: ProtocolKind,
        model: String,
        provider: String,
        apiKey: String,
        baseUrl: String,
        messages: List<JsonObject>,
        temperature: Double?,
        maxTokens: Int?,
        tools: JsonArray?,
        effort: String,
        compat: com.meapet.mobile.settings.ProviderCompat?,
        stream: Boolean = false,
    ): FrozenRequest
}

/** HTTP 传输：FrozenRequest → HttpResponse（超时/取消由实现处理）。 */
interface RequestTransport {
    suspend fun send(request: FrozenRequest): com.meapet.mobile.client.HttpResponse

    /**
     * 流式发送：每个 delta 一帧；默认回退为非流式单帧（Fake 引擎/旧实现零改动）。
     * 底层产出多帧即对齐 DSH；表层是否逐字上屏是另一回事。
     */
    suspend fun stream(
        request: FrozenRequest,
        onFrame: (ResponseFrame) -> Unit,
    ): com.meapet.mobile.client.HttpResponse {
        val response = send(request)
        onFrame(ResponseFrame(text = null, isFinal = true, rawBody = response.bodyAsText()))
        return response
    }

    fun close()
}

/** 响应分类：HTTP 状态 / 网络异常 → RequestOutcome.Failure（错误一等公民）。 */
interface ResponseClassifier {
    fun classify(statusCode: Int, body: String, error: Throwable? = null): RequestOutcome.Failure?
    /** 成功响应 → 单帧（当前非流式）；未来流式可扩展。 */
    fun success(body: String): RequestOutcome.Success
}

/** 可观测：记录 attempt + 耗时 + 请求冻结快照。 */
interface RequestObserver {
    fun onFrozen(request: FrozenRequest)
    fun onAttempt(turnId: String, outcome: RequestOutcome, elapsedMs: Long)
}

/** 请求执行器（大模块）：组合上述小模块，对外只暴露 execute。 */
interface RequestExecutor {
    suspend fun execute(
        protocol: ProtocolKind,
        model: String,
        provider: String,
        apiKey: String,
        baseUrl: String,
        messages: List<JsonObject>,
        temperature: Double?,
        maxTokens: Int?,
        tools: JsonArray?,
        effort: String,
        compat: com.meapet.mobile.settings.ProviderCompat?,
        turnId: String,
        /** 重试复用上次冻结证据：非 null 时跳过 assemble，直接执行该 FrozenRequest。 */
        reuse: FrozenRequest? = null,
        /** 流式传输：只有协议确认完成后才返回可提交的帧。 */
        stream: Boolean = false,
        /** 仅用于临时显示；null 表示清空本次请求的预览，不是历史记录。 */
        onPreview: ((String?) -> Unit)? = null,
    ): RequestOutcome
}

/** 响应解析（流式接口先行）：parseFrame 为主接口，当前单帧。 */
interface ResponseParser {
    fun parseFrame(frame: ResponseFrame, protocol: ProtocolKind): ParsedFrame
    fun parseError(outcome: RequestOutcome.Failure): HandledResult.Error
}

/** 单帧解析结果（增量聚合由 ResultHandler 做）。 */
data class ParsedFrame(
    val content: String? = null,
    val reasoning: String? = null,
    val promptTokens: Int? = null,
    val toolCalls: List<com.meapet.mobile.chat.tools.ToolCall> = emptyList(),
)

/** 思考互校：声明档位 vs 响应 reasoning。 */
interface ReasoningValidator {
    fun validate(effort: String, reasoning: String?, content: String?): ReasonVerdict
}

data class ReasonVerdict(
    /** 响应确实有思考。 */
    val hasReasoning: Boolean,
    /** 声明了思考档但响应无思考（UI 不谎报已开）。 */
    val declaredButAbsent: Boolean,
)

/** 结果投影：HandledResult → durable log + live UI（分层）。 */
interface ResultProjector {
    /** durable 先落库（Room 为 suspend），成功后才向 live 侧投影（DSH settle-then-commit）。 */
    suspend fun project(result: HandledResult, turnId: String)
}

/** 错误文案：失败分类 → 用户可见文案。 */
interface ErrorPresenter {
    fun present(outcome: RequestOutcome.Failure): String
}

/** 结果处理器（大模块）：组合解析/互校/投影/文案，对外只暴露 handle。 */
interface ResultHandler {
    suspend fun handle(
        outcome: RequestOutcome,
        protocol: ProtocolKind,
        effort: String,
        turnId: String,
    ): HandledResult
}

/** turn 守卫：唯一输入类型 = TurnInput（当前直接消息，未来 inbox 认领）。 */
interface TurnGuard {
    fun claim(input: TurnInput): Boolean
    fun release()
    fun cancel(reason: String?)
    val isActive: Boolean
}

/** 系统提示装配（声明 → 装配 → systemUpdates）。 */
interface PromptAssembler {
    fun assemble(base: String, toolHint: String?, memory: String?): String
    fun systemUpdates(base: String, previous: String?): List<String>
}

/** 历史投影：durable log → 模型可见消息（对齐 DSH deriveMessages）。 */
interface HistoryProjector {
    fun derive(
        systemPrompt: String,
        stableContext: String = "",
        tailContext: String = "",
        memoryOpsEchoTurns: Int = 0,
    ): List<com.meapet.mobile.chat.ChatMessage>
}
