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
    }
}
