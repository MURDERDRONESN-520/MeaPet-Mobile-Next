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

import com.meapet.mobile.client.model.ProtocolAdapter
import kotlinx.coroutines.flow.Flow

/**
 * 请求管道数据契约（request-pipeline-modular 提案，全面对齐 DSH）。
 *
 * 设计要点（人裁）：
 * - 错误是一等公民（对齐 DSH agent/request-error），不靠异常透传。
 * - 流式接口先行：RequestOutcome 从一开始就是 Flow<ResponseFrame>，当前一次性正文 = 单帧。
 * - 请求冻结：FrozenRequest 构造后不可变，取消信号仍 live。
 */

/** 冻结请求：协议适配完成后的不可变快照（重试复用，不重新装配）。 */
data class FrozenRequest(
    val adapter: ProtocolAdapter,
    val path: String,
    val headers: Map<String, String>,
    val body: String,
    val model: String,
    val provider: String,
)

/** 响应帧（流式预留）：当前一次性正文 = 单帧 isFinal=true；未来 SSE = 多帧。 */
data class ResponseFrame(
    /** 增量正文（流式时为片段，非流式时为完整正文）。 */
    val text: String? = null,
    /** 末帧标志；durable log 等末帧才 commit（对齐 DSH settle-then-commit）。 */
    val isFinal: Boolean = true,
    /** 原始 body，仅非流式末帧携带；流式末帧为 null（结构化字段已带出）。 */
    val rawBody: String? = null,
    /** 流式增量思考片段。 */
    val reasoning: String? = null,
    /** 流式末帧带出的完整工具调用（由 delta 拼装）。 */
    val toolCalls: List<com.meapet.mobile.chat.tools.ToolCall> = emptyList(),
    /** 流式 usage 的 prompt tokens。 */
    val promptTokens: Int? = null,
)

/** 请求结果：成功 / 失败分类 / 取消，三态穷尽（错误一等公民）。 */
sealed interface RequestOutcome {
    /** 成功：帧序列（当前单帧，未来流式多帧）。 */
    data class Success(val frames: Flow<ResponseFrame>) : RequestOutcome

    /** 失败：分类 + 用户可见文案 + 状态码（可选）。 */
    data class Failure(
        val kind: FailureKind,
        val message: String,
        val statusCode: Int? = null,
        /** 网关原始说明（排错用，不进 UI 主文案）。 */
        val detail: String? = null,
    ) : RequestOutcome

    /** 主动取消：turn 被取消/新消息抢占。 */
    data class Cancelled(val reason: String? = null) : RequestOutcome
}

/** 失败分类：HTTP 与非 HTTP 分开，网络异常不再 raw 透传。 */
enum class FailureKind {
    HTTP_4XX,
    HTTP_5XX,
    NETWORK_TIMEOUT,
    NETWORK_CONNECT,
    /** HTTP 已返回，但流内明确报错，或连接结束时尚无合法协议终止事件。 */
    STREAM_PROTOCOL,
    UNKNOWN,
}

/** turn 输入抽象（唯一输入类型）：当前 = 直接消息，未来 = inbox 认领结果。 */
data class TurnInput(
    val content: String,
    val source: Source = Source.DIRECT,
    /** 认领坐标（inbox 队列位置）。 */
    val claim: String? = null,
    /** 乐观 user 消息 id——入史/UI 合并靠它认同一条。 */
    val messageId: String = "",
    /** 本轮一次性整屏图（不进历史）。 */
    val imageDataUrl: String? = null,
) {
    enum class Source { DIRECT, INBOX }
}

/**
 * live 侧投影（DSH durable vs live 分层）：只含瞬时 UI 需要的字段，
 * 与 durable log（会话存储）正交——ResultProjector 是二者的唯一分界。
 */
data class LiveProjection(
    val assistantText: String? = null,
    val error: String? = null,
    val cancelled: Boolean = false,
)

/** 处理后的结果：助手消息 / 工具调用 / 用户可见错误（ResultHandler 输出）。 */
sealed interface HandledResult {
    data class Assistant(
        val content: String,
        val reasoning: String? = null,
        val promptTokens: Int? = null,
    ) : HandledResult

    data class ToolCalls(
        val calls: List<com.meapet.mobile.chat.tools.ToolCall>,
        val content: String? = null,
        val reasoning: String? = null,
    ) : HandledResult

    data class Error(val message: String, val kind: FailureKind? = null) : HandledResult

    data object Cancelled : HandledResult
}
