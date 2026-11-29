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
    /** 原始 body，仅末帧携带，供排错，不进 UI。 */
    val rawBody: String? = null,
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
    UNKNOWN,
}

/** turn 输入抽象（唯一输入类型）：当前 = 直接消息，未来 = inbox 认领结果。 */
data class TurnInput(
    val content: String,
    val source: Source = Source.DIRECT,
    /** 认领坐标（未来 inbox 排队用）。 */
    val claim: String? = null,
) {
    enum class Source { DIRECT, INBOX }
}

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
