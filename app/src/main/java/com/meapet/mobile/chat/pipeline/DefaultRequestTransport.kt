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

import com.meapet.mobile.client.HttpClientEngine
import com.meapet.mobile.client.HttpMethod
import com.meapet.mobile.client.HttpRequest
import com.meapet.mobile.client.RequestBody

/**
 * RequestTransport 默认实现（RequestExecutor 小模块 2）。
 *
 * 职责单一：FrozenRequest → HttpResponse。超时/取消由注入的 engine 处理。
 * Fake engine 可注入独立验收（不依赖真实网络）。
 */
class DefaultRequestTransport(
    private val engine: HttpClientEngine,
) : RequestTransport {
    override suspend fun send(request: FrozenRequest): com.meapet.mobile.client.HttpResponse =
        engine.execute(
            HttpRequest(
                method = HttpMethod.POST,
                url = request.path, // FrozenRequest.path 已是完整 URL（assembler 拼好）
                headers = request.headers,
                body = RequestBody.Json(request.body),
            )
        )

    override suspend fun stream(
        request: FrozenRequest,
        onFrame: (ResponseFrame) -> Unit,
    ): com.meapet.mobile.client.HttpResponse {
        if (request.adapter.newStreamDecoder() == null) return super.stream(request, onFrame)
        return StreamFrameSupport.stream(request, onFrame) { onEvent ->
            engine.stream(
                HttpRequest(
                    method = HttpMethod.POST,
                    url = request.path,
                    headers = request.headers,
                    body = RequestBody.Json(request.body),
                ),
                onEvent,
            )
        }
    }

    override fun close() = engine.close()
}
