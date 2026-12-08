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

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 区分端点不支持 tools 与消息序列非法（tool-call-history-pairing）。
 *
 * 旧判定 detail.contains("tool") 会把「role tool 缺前置 tool_calls」这类**我方拼错请求**
 * 的 400 误判成端点能力问题 → 进程级置位、工具永久失效。钉住三类分流。
 */
class ToolsRejectionsTest {

    @Test
    fun `序列非法的400判为INVALID_SEQUENCE不置位`() {
        val detail = "Messages with role 'tool' must be a response to a preceding message with 'tool_calls' (request-id: abc)"
        assertEquals(
            ToolsRejection.INVALID_SEQUENCE,
            ToolsRejections.classify(400, detail),
        )
    }

    @Test
    fun `缺结果与未解调用也判为序列非法`() {
        assertEquals(
            ToolsRejection.INVALID_SEQUENCE,
            ToolsRejections.classify(400, "Messages with tool_calls must be followed by tool messages"),
        )
        assertEquals(
            ToolsRejection.INVALID_SEQUENCE,
            ToolsRejections.classify(400, "history ends with unresolved tools"),
        )
    }

    @Test
    fun `端点明确不支持tools才判ENDPOINT_UNSUPPORTED`() {
        assertEquals(
            ToolsRejection.ENDPOINT_UNSUPPORTED,
            ToolsRejections.classify(400, "Unsupported parameter(s): 'tools'"),
        )
        assertEquals(
            ToolsRejection.ENDPOINT_UNSUPPORTED,
            ToolsRejections.classify(422, "Unrecognized request argument supplied: tools"),
        )
        assertEquals(
            ToolsRejection.ENDPOINT_UNSUPPORTED,
            ToolsRejections.classify(404, "this model does not support function calling"),
        )
    }

    @Test
    fun `余额不足400含tool也不置位`() {
        // GLM 余额不足 code 1113 等，detail 可能含 tool 字样但不是端点不支持
        assertEquals(
            ToolsRejection.NONE,
            ToolsRejections.classify(400, "Insufficient balance (code 1113), tool call rejected"),
        )
    }

    @Test
    fun `含糊错误不置位`() {
        assertEquals(ToolsRejection.NONE, ToolsRejections.classify(500, "internal error"))
        assertEquals(ToolsRejection.NONE, ToolsRejections.classify(null, "something with tool happened"))
        assertEquals(ToolsRejection.NONE, ToolsRejections.classify(400, null))
    }
}
