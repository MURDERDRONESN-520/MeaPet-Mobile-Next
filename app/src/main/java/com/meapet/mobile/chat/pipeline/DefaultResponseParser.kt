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

import com.meapet.mobile.client.model.ApiResponse
import com.meapet.mobile.client.model.ProtocolKind

/**
 * ResponseParser 默认实现（ResultHandler 小模块 1）。
 *
 * 职责单一：ResponseFrame → ParsedFrame。parseFrame 是主接口（流式接口先行）；
 * 当前非流式单帧：末帧时按协议解析全部字段（复用 ApiResponse 分派）。
 * 未来流式：每帧只解析增量 text/reasoning，末帧汇总 tool_calls。
 */
class DefaultResponseParser : ResponseParser {
    override fun parseFrame(frame: ResponseFrame, protocol: ProtocolKind): ParsedFrame {
        val body = frame.rawBody ?: return ParsedFrame(
            content = frame.text,
            reasoning = frame.reasoning,
            promptTokens = frame.promptTokens,
            toolCalls = frame.toolCalls,
        )
        // 当前单帧：完整解析（正文/思考/tokens/工具调用）
        return ParsedFrame(
            content = ApiResponse.chatContentFor(protocol, body),
            reasoning = ApiResponse.chatReasoningFor(protocol, body),
            promptTokens = ApiResponse.promptTokensFor(protocol, body),
            toolCalls = ApiResponse.chatToolCallsFor(protocol, body),
        )
    }

    override fun parseError(outcome: RequestOutcome.Failure): HandledResult.Error =
        HandledResult.Error(outcome.message, outcome.kind)
}
