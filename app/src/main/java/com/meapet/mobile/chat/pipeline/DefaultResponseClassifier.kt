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

import com.meapet.mobile.client.exception.ApiException
import com.meapet.mobile.client.model.ApiResponse
import com.meapet.mobile.client.model.StreamProblem
import kotlinx.coroutines.flow.flowOf

/**
 * ResponseClassifier 默认实现（RequestExecutor 小模块 3）。
 *
 * 职责单一：HTTP 状态 / 网络异常 → Failure 分类 + 用户文案（错误一等公民）。
 * 复用现有 ApiException 状态码映射，不重复造文案。
 */
class DefaultResponseClassifier(
    private val text: (res: Int, args: Array<out Any?>) -> String,
) : ResponseClassifier {

    override fun classify(statusCode: Int, body: String, error: Throwable?): RequestOutcome.Failure? {
        if (statusCode in 200..299) return null
        val kind = if (statusCode in 400..499) FailureKind.HTTP_4XX else FailureKind.HTTP_5XX
        // 组句口径收进 ApiException.composeMessage：这里与 compact / 本地识屏 / 取诗 / 主聊天 /
        // 识图探测共用同一份「判语 + 网关原文」（人 2026-12-18 裁「要按 classifier 都治了」）。
        val gateway = ApiResponse.errorMessage(body)
        // Failure.detail 保持原语义（截 200 不加省略号，供日志/排错）；UI 文案走 composeMessage
        val detail = gateway?.trim()?.take(200)
        val message = ApiException.composeMessage(
            text,
            ApiException.baseMessageRes(statusCode),
            ApiException.baseMessageArgs(statusCode),
            gateway,
        )
        return RequestOutcome.Failure(kind, message, statusCode, detail)
    }

    internal fun classifyStream(problem: StreamProblem): RequestOutcome.Failure = RequestOutcome.Failure(
        FailureKind.STREAM_PROTOCOL,
        text(
            when (problem) {
                StreamProblem.FAILED -> com.meapet.mobile.R.string.api_error_stream_failed
                StreamProblem.INCOMPLETE -> com.meapet.mobile.R.string.api_error_stream_incomplete
            },
            emptyArray(),
        ),
    )

    /** 网络异常分类（超时/连接/其他）——与 HTTP 状态分开。 */
    fun classifyNetwork(error: Throwable): RequestOutcome.Failure {
        val kind = when {
            error is java.net.SocketTimeoutException ||
                error.message?.contains("timeout", ignoreCase = true) == true -> FailureKind.NETWORK_TIMEOUT
            error is java.net.ConnectException ||
                error.message?.contains("connect", ignoreCase = true) == true -> FailureKind.NETWORK_CONNECT
            else -> FailureKind.UNKNOWN
        }
        // 文案格式参必须与资源占位符匹配：timeout/network 无占位符，generic 是 %1$d（要 Int）
        val (res, args) = when (kind) {
            FailureKind.NETWORK_TIMEOUT -> com.meapet.mobile.R.string.api_error_timeout to emptyArray<Any?>()
            FailureKind.NETWORK_CONNECT -> com.meapet.mobile.R.string.api_error_network to emptyArray<Any?>()
            else -> com.meapet.mobile.R.string.api_error_generic to arrayOf<Any?>(0)
        }
        val base = text(res, args)
        // UNKNOWN 不吞原因：DNS/SSL/路由被拒等异常 message 拼进 UI（截断口径与 HTTP detail 一致，
        // ApiException.detailShown 复用）。异常栈仍只进日志（RequestExecutor），异常串进文案。
        val causeShown = if (kind == FailureKind.UNKNOWN) ApiException.detailShown(error.message) else null
        val message = if (causeShown == null) base else text(
            com.meapet.mobile.R.string.api_error_exception_fmt, arrayOf(base, causeShown)
        )
        return RequestOutcome.Failure(kind, message, null, error.message)
    }

    /**
     * 成功响应 → 单帧（text=null，rawBody 原样携带）。
     * 正文解析不在 classifier 职责内——交给 ResultHandler.ResponseParser（职责边界清晰）。
     */
    override fun success(body: String): RequestOutcome.Success =
        RequestOutcome.Success(flowOf(ResponseFrame(text = null, isFinal = true, rawBody = body)))
}
