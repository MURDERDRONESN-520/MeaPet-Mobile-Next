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

/**
 * 区分端点「不支持 tools 字段」与「消息序列非法」（tool-call-history-pairing）。
 *
 * 旧判定是 `status∈{400,404,422} && detail.contains("tool")`，这会把
 * `Messages with role 'tool' must be a response to a preceding message with 'tool_calls'`
 * 这类**我方消息序列错误**误判成端点不支持 tools → 置进程级 toolsUnsupported →
 * 此后所有轮永久走无工具路径、不自愈。必须在源头分类。
 */
internal enum class ToolsRejection {
    /** 端点明确拒绝 tools 字段/函数：才允许 fallback 并置「不支持」缓存。 */
    ENDPOINT_UNSUPPORTED,
    /** 我方请求的消息序列非法（孤儿 tool / 缺结果 / 未解调用）：直接报错，不置位。 */
    INVALID_SEQUENCE,
    /** 其余（余额不足、无效 key、含糊 400 等）：一律失败，不置位。 */
    NONE,
}

internal object ToolsRejections {
    /** 序列非法的 detail 特征——这类 400 是**我方拼错请求**，不是端点能力问题。 */
    private val INVALID_SEQUENCE_PATTERNS = listOf(
        "must be a response to a preceding message with 'tool_calls'",
        "tool_call_id",
        "unresolved tools",
        "need immediate results",
        "must be followed by tool messages",
        "expecting tool response",
    )

    /** 端点不支持 tools 的 detail 特征（主流 OpenAI 兼容端点的报错文案）。 */
    private val ENDPOINT_UNSUPPORTED_PATTERNS = listOf(
        "unsupported parameter",
        "unrecognized request argument supplied: tools",
        "unknown parameter",
        "does not support function calling",
        "does not support tools",
        "tool_choice",
        "extra inputs are not permitted",
    )

    fun classify(status: Int?, detail: String?): ToolsRejection {
        val text = detail.orEmpty()
        if (INVALID_SEQUENCE_PATTERNS.any { text.contains(it, ignoreCase = true) }) {
            return ToolsRejection.INVALID_SEQUENCE
        }
        if (status in setOf(400, 404, 422) &&
            ENDPOINT_UNSUPPORTED_PATTERNS.any { text.contains(it, ignoreCase = true) }
        ) {
            return ToolsRejection.ENDPOINT_UNSUPPORTED
        }
        return ToolsRejection.NONE
    }
}
