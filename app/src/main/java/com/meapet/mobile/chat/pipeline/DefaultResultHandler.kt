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

package com.meapet.mobile.chat.pipeline

import com.meapet.mobile.R
import com.meapet.mobile.client.exception.ApiException
import com.meapet.mobile.client.model.ApiResponse
import com.meapet.mobile.client.model.CompletionOutcome
import com.meapet.mobile.client.model.ProtocolKind
import kotlinx.coroutines.flow.collect

/**
 * ResultHandler 默认实现（大模块 2）。
 *
 * 组合 Parser / Validator / Projector / Presenter，对外只暴露 handle → HandledResult。
 * 当前非流式：取末帧一次性解析；未来流式：逐帧聚合后末帧 commit。
 *
 * @param text 空正文判语的解析器（资源 id, 格式参) → 文案。error-passthrough A4：
 *   旧写法硬编码中文串「模型没有给出有效回复」——三语界面下仍只有中文、无类别。
 *   现按 ReasoningValidator 已握住的 reasoning 把「只出思考」与「真空正文」分开判。
 */
class DefaultResultHandler(
    private val parser: ResponseParser,
    private val validator: ReasoningValidator,
    private val projector: ResultProjector,
    private val presenter: ErrorPresenter,
    private val text: (res: Int, args: Array<out Any?>) -> String,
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
                // 逐帧聚合（对齐 DSH assistant-stream accumulator）：非流式单帧等价，
                // 流式多帧把增量 content/reasoning 拼接，tool_calls/usage 取末帧。
                var content: String? = null
                var reasoning: String? = null
                var toolCalls = emptyList<com.meapet.mobile.chat.tools.ToolCall>()
                var promptTokens: Int? = null
                var lastRawBody: String? = null
                outcome.frames.collect { frame ->
                    val parsed = parser.parseFrame(frame, protocol)
                    parsed.content?.let { content = content.orEmpty() + it }
                    parsed.reasoning?.let { reasoning = reasoning.orEmpty() + it }
                    if (parsed.toolCalls.isNotEmpty()) toolCalls = parsed.toolCalls
                    parsed.promptTokens?.let { promptTokens = it }
                    frame.rawBody?.let { lastRawBody = it }
                }
                val finalContent = content
                val verdict = validator.validate(effort, reasoning, finalContent)
                when {
                    toolCalls.isNotEmpty() -> HandledResult.ToolCalls(
                        calls = toolCalls,
                        content = finalContent,
                        reasoning = reasoning,
                    )
                    // error-passthrough A4：走 i18n 资源、按类别分开判——思考型模型只出了 reasoning
                    // 就被截断（上下文/输出上限不够）、「正文真空」、「结构异常」是三件事，
                    // 旧写法「模型没有给出有效回复」一句全包，且硬编码中文不走 i18n。
                    // rawBody 在且是 OpenAI completions 形状时才用解析层的不塌缩结论
                    // （completion() 读 choices，Anthropic/Google/Responses 的末帧换了形状，硬套会把
                    // 正常协议误判成 NoChoices）；其余走 validator 已握住的 reasoning 分「只出思考」与「真空」。
                    finalContent.isNullOrBlank() -> {
                        val parsedBody = lastRawBody
                            ?.takeIf { protocol == ProtocolKind.OPENAI_COMPLETIONS }
                            ?.let { ApiResponse.completion(it) }
                        val contentOutcome = parsedBody?.outcome
                            ?: if (verdict.hasReasoning) CompletionOutcome.ReasoningOnly
                            else CompletionOutcome.EmptyContent
                        HandledResult.Error(
                            ApiException.composeMessage(
                                text,
                                // 网关明说撞 token 上限时优先报截断档（DSH FinishReasonMap 口径）
                                ApiException.contentMessageRes(contentOutcome, parsedBody?.finishReason),
                                emptyArray(),
                                parsedBody?.gatewayDetail,
                            )
                        )
                    }
                    else -> HandledResult.Assistant(
                        content = finalContent,
                        reasoning = if (verdict.hasReasoning || verdict.declaredButAbsent) reasoning else null,
                        promptTokens = promptTokens,
                    )
                }
            }
        }
        projector.project(result, turnId)
        return result
    }
}
