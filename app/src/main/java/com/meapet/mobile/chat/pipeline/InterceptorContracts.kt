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

import com.meapet.mobile.client.HttpResponse

/**
 * waterfall / 扩展点（对齐 DSH `ctx.on('agent/pre-step'|'agent/request'|'agent/request-error', …)`）。
 *
 * 三类 hook 都按 waterfall 语义：`next()` 调下游，调用方拿到下游结果后再决定改写或短路。
 * 默认实现全直通——注册成本为零；后续加功能只注册 interceptor，不改 RequestExecutor。
 */

/** request-error waterfall 的返回值（对齐 DSH `RequestErrorAction`）。 */
sealed interface ErrorAction {
    /** 重试当前 step（不重跑 pre-step、不重复 user 入史）。 */
    data object Retry : ErrorAction
    /** 终态失败。 */
    data object Terminal : ErrorAction
}

/** pre-request：可改写 body（messages/tools），但不可改 model/provider/path/headers。 */
interface RequestInterceptor {
    suspend fun onRequest(
        request: FrozenRequest,
        next: suspend (FrozenRequest) -> HttpResponse,
    ): HttpResponse
}

/** post-classify：拿到 RequestOutcome 后再决定是否改写。 */
interface ResponseInterceptor {
    suspend fun onResponse(
        outcome: RequestOutcome,
        next: suspend () -> RequestOutcome,
    ): RequestOutcome
}

/** request-error：返回 Retry 驱动 step 内重试；null / Terminal = 终态。 */
interface ErrorInterceptor {
    suspend fun onError(failure: RequestOutcome.Failure, turnId: String): ErrorAction?
}

/** step 内重试策略（对齐 DSH llm-retry 插件的 retryPolicy）。 */
interface RetryPolicy {
    fun shouldRetry(failure: RequestOutcome.Failure, attempt: Int): Boolean
    /** 退避毫秒；attempt 从 1 起（首次重试）。 */
    fun backoffMs(attempt: Int): Long = 250L * (1L shl (attempt - 1).coerceAtLeast(0))
}

/** 默认策略：只重试 429 / 5XX / 网络类，maxRetries 次；4XX 其余与 UNKNOWN 终态。 */
class DefaultRetryPolicy(
    private val maxRetries: Int = 2,
) : RetryPolicy {
    override fun shouldRetry(failure: RequestOutcome.Failure, attempt: Int): Boolean {
        if (attempt >= maxRetries) return false
        return when (failure.kind) {
            FailureKind.HTTP_4XX -> failure.statusCode == 429
            FailureKind.HTTP_5XX,
            FailureKind.NETWORK_TIMEOUT,
            FailureKind.NETWORK_CONNECT,
            -> true
            FailureKind.STREAM_PROTOCOL, FailureKind.UNKNOWN -> false
        }
    }
}

/**
 * interceptor 链默认实现：三类 hook 全直通；request 越权字段改动被忽略（与 DSH
 * `agent/request` 禁改 provider/model/reasoningEffort 同一约束，保前缀缓存）。
 */
class DefaultInterceptorChain(
    private val requestInterceptors: List<RequestInterceptor> = emptyList(),
    private val responseInterceptors: List<ResponseInterceptor> = emptyList(),
    private val errorInterceptors: List<ErrorInterceptor> = emptyList(),
) {
    suspend fun interceptRequest(
        request: FrozenRequest,
        next: suspend (FrozenRequest) -> HttpResponse,
    ): HttpResponse {
        suspend fun apply(index: Int, current: FrozenRequest): HttpResponse {
            if (index >= requestInterceptors.size) return next(current)
            return requestInterceptors[index].onRequest(current) { candidate ->
                // 只读身份字段不可改；body（messages/tools）可改
                val safe = if (candidate.model == current.model &&
                    candidate.provider == current.provider &&
                    candidate.path == current.path &&
                    candidate.headers == current.headers
                ) candidate else current
                apply(index + 1, safe)
            }
        }
        return apply(0, request)
    }

    suspend fun interceptResponse(outcome: RequestOutcome): RequestOutcome {
        suspend fun apply(index: Int): RequestOutcome {
            if (index >= responseInterceptors.size) return outcome
            return responseInterceptors[index].onResponse(outcome) { apply(index + 1) }
        }
        return apply(0)
    }

    suspend fun errorAction(failure: RequestOutcome.Failure, turnId: String): ErrorAction? =
        errorInterceptors.firstNotNullOfOrNull { it.onError(failure, turnId) }
}
