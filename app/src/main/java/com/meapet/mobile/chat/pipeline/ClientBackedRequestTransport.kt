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
import com.meapet.mobile.client.OpenAiCompatibleClient
import com.meapet.mobile.client.exception.ApiException

/**
 * RequestTransport 的另一实现：包装现有 OpenAiCompatibleClient（生产路径）。
 *
 * 与 DefaultRequestTransport（注入 HttpClientEngine，单测用）并存：
 * - 生产：ChatService 已有 clientProvider()，用本实现无需改 VM/AppContainer。
 * - 单测：DefaultRequestTransport + Fake engine（独立验收）。
 *
 * client 对非 2xx 抛 ApiException——此处转成 HttpResponse 让 classifier 统一分类，
 * 避免"错误靠异常透传"（错误一等公民目标）。
 */
class ClientBackedRequestTransport(
    private val clientProvider: () -> OpenAiCompatibleClient,
) : RequestTransport {
    override suspend fun send(request: FrozenRequest): HttpResponse = try {
        // client 自己会按 protocol 选 path/headers；这里只看状态码/正文，故忽略 FrozenRequest 的 path/headers
        val body = clientProvider().chatCompletion(request.body, request.model)
        HttpResponse(200, body.encodeToByteArray(), null)
    } catch (e: ApiException) {
        HttpResponse(e.statusCode, e.responseBody.encodeToByteArray(), null)
    }

    override suspend fun stream(
        request: FrozenRequest,
        onFrame: (ResponseFrame) -> Unit,
    ): HttpResponse {
        if (request.adapter.newStreamDecoder() == null) return super.stream(request, onFrame)
        return try {
            StreamFrameSupport.stream(request, onFrame) { onEvent ->
                clientProvider().chatCompletionStream(request.body, request.model, onEvent)
            }
        } catch (e: ApiException) {
            HttpResponse(e.statusCode, e.responseBody.encodeToByteArray(), null)
        }
    }

    override fun close() = Unit // client 生命周期由 VM 管，此处不关
}
