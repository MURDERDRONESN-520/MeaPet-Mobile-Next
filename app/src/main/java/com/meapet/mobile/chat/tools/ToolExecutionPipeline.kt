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

import com.meapet.mobile.chat.pipeline.SessionEventKind

/**
 * 受保护工具执行管线（对齐 DSH `core/tools` ToolExecutor.execute / ToolBatchResult）。
 *
 * DSH 契约：一条输入 call 对应一条 outcome，**包括 abort 时的 skipped calls**；
 * started work 必须 drain 完才 settle；错误归一化成结构化 outcome（不再靠异常透传）。
 */
enum class ToolOutcomeStatus { SUCCESS, ERROR, SKIPPED }

/** DSH 风格工具错误码（失败 scenario 可定位）。 */
object ToolErrorCodes {
    const val TOOL_OUTCOME_UNKNOWN = "TOOL_OUTCOME_UNKNOWN"
    const val ABORTED_BEFORE_DISPATCH = "ABORTED_BEFORE_DISPATCH"
    const val TOOL_NOT_STARTED = "TOOL_NOT_STARTED"
}

data class ToolOutcome(
    val call: ToolCall,
    val status: ToolOutcomeStatus,
    /** 回灌给模型的 tool result 正文（错误也作为 result 回灌，不让对话悬空）。 */
    val content: String,
    val errorCode: String? = null,
)

data class ToolBatchResult(
    /** 与输入 calls 等长、同序；abort 后的 call 也在其中（SKIPPED）。 */
    val outcomes: List<ToolOutcome>,
    /** 是否正常收尾（DSH concluded：成功结果是否结束本轮）。 */
    val concluded: Boolean,
)

/** 工具事件钩子（由 ChatService 接事件日志；无 log 时传空实现即可，DSH log-absent 语义）。 */
typealias ToolEventSink = suspend (SessionEventKind, ToolCall, String) -> Unit

interface ToolExecutionPipeline {
    suspend fun executeBatch(
        calls: List<ToolCall>,
        dispatch: suspend (ToolCall) -> String,
        isAborted: () -> Boolean = { false },
        onEvent: ToolEventSink = { _, _, _ -> },
    ): ToolBatchResult
}

/** 默认实现：串行执行（手机端工具无并发需求），abort 后剩余全部 SKIPPED。 */
class DefaultToolExecutionPipeline : ToolExecutionPipeline {
    override suspend fun executeBatch(
        calls: List<ToolCall>,
        dispatch: suspend (ToolCall) -> String,
        isAborted: () -> Boolean,
        onEvent: ToolEventSink,
    ): ToolBatchResult {
        val outcomes = ArrayList<ToolOutcome>(calls.size)
        var aborted = false
        for (call in calls) {
            if (aborted || isAborted()) {
                aborted = true
                val result = ToolOutcome(
                    call, ToolOutcomeStatus.SKIPPED,
                    "tool skipped: aborted before dispatch",
                    ToolErrorCodes.ABORTED_BEFORE_DISPATCH,
                )
                outcomes += result
                onEvent(SessionEventKind.TOOL_RESULT, call, result.content)
                continue
            }
            onEvent(SessionEventKind.TOOL_CALL, call, call.argumentsJson)
            val outcome = try {
                ToolOutcome(call, ToolOutcomeStatus.SUCCESS, dispatch(call))
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e // 协程取消是控制流
            } catch (e: Exception) {
                ToolOutcome(
                    call, ToolOutcomeStatus.ERROR,
                    "tool error: ${e.message ?: e::class.simpleName}",
                    ToolErrorCodes.TOOL_OUTCOME_UNKNOWN, // 具体码由工具的 ToolEnvelope 提供时优先（见下）
                )
            }
            outcomes += outcome
            onEvent(SessionEventKind.TOOL_RESULT, call, outcome.content)
        }
        return ToolBatchResult(outcomes, concluded = outcomes.all { it.status == ToolOutcomeStatus.SUCCESS })
    }
}
