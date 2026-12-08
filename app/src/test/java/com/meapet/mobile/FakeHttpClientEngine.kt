/*
 * Copyright (c) 2026 llz121517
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

package com.meapet.mobile.client.test

import com.meapet.mobile.client.HttpClientEngine
import com.meapet.mobile.client.HttpRequest
import com.meapet.mobile.client.HttpResponse

/**
 * 单元测试使用的 Fake HTTP 引擎。
 *
 * 记录所有收到的请求，并按 [handler] 返回预设响应，便于验证请求构造与异常路径。
 */
class FakeHttpClientEngine(
    private val handler: suspend (HttpRequest) -> HttpResponse
) : HttpClientEngine {

    private val _requests = mutableListOf<HttpRequest>()
    val requests: List<HttpRequest> get() = _requests.toList()

    override suspend fun execute(request: HttpRequest): HttpResponse {
        _requests.add(request)
        return handler(request)
    }

    override fun close() {}
}
