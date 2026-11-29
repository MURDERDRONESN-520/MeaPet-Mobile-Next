package com.meapet.mobile.chat.pipeline

import com.meapet.mobile.client.model.ProtocolKind
import kotlinx.coroutines.flow.first

/**
 * ResultHandler 默认实现（大模块 2）。
 *
 * 组合 Parser / Validator / Projector / Presenter，对外只暴露 handle → HandledResult。
 * 当前非流式：取末帧一次性解析；未来流式：逐帧聚合后末帧 commit。
 */
class DefaultResultHandler(
    private val parser: ResponseParser,
    private val validator: ReasoningValidator,
    private val projector: ResultProjector,
    private val presenter: ErrorPresenter,
) : ResultHandler {
    override suspend fun handle(
        outcome: RequestOutcome,
        protocol: ProtocolKind,
        effort: String,
        turnId: String,
    ): HandledResult {
        val result = when (outcome) {
            is RequestOutcome.Failure -> presenter.present(outcome).let { HandledResult.Error(it, outcome.kind) }
            is RequestOutcome.Cancelled -> HandledResult.Cancelled
            is RequestOutcome.Success -> {
                val frame = outcome.frames.first() // 当前单帧；未来流式取最后一帧聚合
                val parsed = parser.parseFrame(frame, protocol)
                val verdict = validator.validate(effort, parsed.reasoning, parsed.content)
                when {
                    parsed.toolCalls.isNotEmpty() -> HandledResult.ToolCalls(
                        calls = parsed.toolCalls,
                        content = parsed.content,
                        reasoning = parsed.reasoning,
                    )
                    parsed.content.isNullOrBlank() -> HandledResult.Error("模型没有给出有效回复")
                    else -> HandledResult.Assistant(
                        content = parsed.content,
                        reasoning = if (verdict.hasReasoning || verdict.declaredButAbsent) parsed.reasoning else null,
                        promptTokens = parsed.promptTokens,
                    )
                }
            }
        }
        projector.project(result, turnId)
        return result
    }
}
