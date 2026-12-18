/*
 * Copyright (c) 2026 llz121517
 * Copyright (c) 2026 FlexiAtom
 * Copyright (c) 2026 furina315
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

package com.meapet.mobile.client.exception

import com.meapet.mobile.R
import com.meapet.mobile.client.model.CompletionOutcome

/**
 * OpenAI 兼容 API 的统一异常封装。
 *
 * @property statusCode HTTP 状态码
 * @property responseBody 服务端返回的原始响应体（JSON 字符串）
 */
class ApiException(
    val statusCode: Int,
    val responseBody: String,
    message: String
) : RuntimeException(message) {

    companion object {
        /** 拼进用户可见文案的网关错误说明最大长度（超出截断，避免错误卡片被长堆栈撑爆）。 */
        private const val MAX_DETAIL_LENGTH = 200

        /**
         * 常见状态码 → 基础判语的资源 id（i18n 批 E：client 层无 Context，
         * 字面改成 id 映射，组句由持有 resolver 的调用方做）。
         */
        fun baseMessageRes(statusCode: Int): Int = when (statusCode) {
            401 -> R.string.api_error_401
            402 -> R.string.api_error_402
            403 -> R.string.api_error_403
            404 -> R.string.api_error_404
            429 -> R.string.api_error_429
            else -> R.string.api_error_generic
        }

        /** 基础判语的格式参：通用档带 HTTP 码，其余无参。 */
        fun baseMessageArgs(statusCode: Int): Array<out Any?> =
            if (baseMessageRes(statusCode) == R.string.api_error_generic) {
                arrayOf(statusCode)
            } else {
                emptyArray()
            }

        /**
         * 网关错误说明的截断整形；返回 null = 没有可拼的说明（调用方就不拼详情行）。
         *
         * 只给状态码文案时，用户看到的永远是「请求过于频繁」这类笼统说法，
         * 无从判断是哪个模型、哪条限额触发的；把网关的 `error.message`
         * 拼进来才有排查价值（原始响应体仍只进日志，不进 UI）。
         *
         * @param detail 网关错误说明，通常来自 [com.meapet.mobile.client.model.ApiResponse.errorMessage]
         */
        internal fun detailShown(detail: String?): String? {
            val trimmed = detail?.trim()?.takeIf { it.isNotEmpty() } ?: return null
            return if (trimmed.length > MAX_DETAIL_LENGTH) {
                trimmed.take(MAX_DETAIL_LENGTH) + "..."
            } else {
                trimmed
            }
        }

        /**
         * 统一的「判语 + 网关原文」组句（error-passthrough 的基准口径，人 2026-12-18 裁
         * 「要按 DefaultResponseClassifier 都治了」）。classifier 原先内联的这两行抽到这里，
         * classifier 与所有旁路（compact / 本地识屏 / 取诗 / 主聊天 / 识图探测）共用一份，
         * 不得各自再写一句笼统判词。
         *
         * 有网关原文就拼 [R.string.api_error_detail_fmt]（判语 + 「服务端返回：…」），
         * 没有就只留判语——原文缺席本身是事实，不能编一条详情。
         */
        fun composeMessage(
            text: (res: Int, args: Array<out Any?>) -> String,
            baseRes: Int,
            baseArgs: Array<out Any?>,
            gatewayDetail: String?,
        ): String {
            val base = text(baseRes, baseArgs)
            val detail = detailShown(gatewayDetail)
            return if (detail == null) base else text(R.string.api_error_detail_fmt, arrayOf(base, detail))
        }

        /**
         * 「判语 + 内部原因」组句（error-passthrough A8）：与 [composeMessage] 同一条截断与
         * 同样的"原文缺席就不编详情"，差别只在详情来自本仓自己（网络异常消息、嵌入事实），
         * 不是网关响应体——落 [R.string.api_error_exception_fmt]（「原因：…」）而非「服务端返回」。
         */
        fun composeReasonMessage(
            text: (res: Int, args: Array<out Any?>) -> String,
            baseRes: Int,
            baseArgs: Array<out Any?>,
            reason: String?,
        ): String {
            val base = text(baseRes, baseArgs)
            val detail = detailShown(reason)
            return if (detail == null) base else text(R.string.api_error_exception_fmt, arrayOf(base, detail))
        }

        /** 2xx 但正文坏掉的三档判语（[CompletionOutcome]）→ 资源 id。 */
        fun contentMessageRes(outcome: CompletionOutcome): Int = contentMessageRes(outcome, null)

        /**
         * 判语选取带终止原因这一轴（DSH 对齐，人 2026-12-18 裁「接 finish_reason」）。
         * 网关明说「输出撞 token 上限截断」时优先报截断档——它比「正文空」「只出思考」更准：
         * 后两者在截断场景下只是表象，cap 才是原因（DSH `summarizer.ts` finishError 的 MAX_TOKENS 独立 fail-closed）。
         */
        fun contentMessageRes(
            outcome: CompletionOutcome,
            finishReason: com.meapet.mobile.client.model.CompletionFinishReason?,
        ): Int = when {
            finishReason == com.meapet.mobile.client.model.CompletionFinishReason.MAX_TOKENS ->
                R.string.api_error_max_tokens
            else -> when (outcome) {
                CompletionOutcome.EmptyContent -> R.string.api_error_no_content
                CompletionOutcome.ReasoningOnly -> R.string.api_error_reasoning_only
                CompletionOutcome.NoChoices -> R.string.api_error_no_choices
                CompletionOutcome.HasContent -> error("HasContent 没有判语：正文在，不该走失败支")
            }
        }
    }
}
