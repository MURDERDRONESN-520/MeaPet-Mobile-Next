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

import com.meapet.mobile.client.model.ProtocolKind
import kotlinx.coroutines.flow.collect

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
                // 逐帧聚合（对齐 DSH assistant-stream accumulator）：非流式单帧等价，
                // 流式多帧把增量 content/reasoning 拼接，tool_calls/usage 取末帧。
                var content: String? = null
                var reasoning: String? = null
                var toolCalls = emptyList<com.meapet.mobile.chat.tools.ToolCall>()
                var promptTokens: Int? = null
                outcome.frames.collect { frame ->
                    val parsed = parser.parseFrame(frame, protocol)
                    parsed.content?.let { content = content.orEmpty() + it }
                    parsed.reasoning?.let { reasoning = reasoning.orEmpty() + it }
                    if (parsed.toolCalls.isNotEmpty()) toolCalls = parsed.toolCalls
                    parsed.promptTokens?.let { promptTokens = it }
                }
                val finalContent = content
                val verdict = validator.validate(effort, reasoning, finalContent)
                when {
                    toolCalls.isNotEmpty() -> HandledResult.ToolCalls(
                        calls = toolCalls,
                        content = finalContent,
                        reasoning = reasoning,
                    )
                    finalContent.isNullOrBlank() -> HandledResult.Error("模型没有给出有效回复")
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
