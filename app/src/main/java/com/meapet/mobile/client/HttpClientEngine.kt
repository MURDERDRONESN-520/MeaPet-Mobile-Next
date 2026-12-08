/*
 * Copyright (c) 2026 llz121517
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

package com.meapet.mobile.client

/**
 * HTTP 引擎抽象接口。
 *
 * 生产环境可注入 [KtorHttpClientEngine]；单元测试可注入 Fake/Mock 实现，
 * 从而避免任何真实网络 I/O 与具体 HTTP 客户端库耦合。
 */
interface HttpClientEngine {
    suspend fun execute(request: HttpRequest): HttpResponse

    /**
     * 每收到一个完整 SSE 事件就回调；非 SSE 或非 2xx 只返回原始正文，不触发回调。
     * 默认实现用于只实现普通 HTTP 的引擎（包括单测 Fake），返回 JSON 兼容回退。
     */
    suspend fun stream(request: HttpRequest, onEvent: (SseEvent) -> Unit): HttpResponse = execute(request)

    fun close()
}

data class HttpRequest(
    val method: HttpMethod,
    val url: String,
    val headers: Map<String, String> = emptyMap(),
    val body: RequestBody? = null
)

enum class HttpMethod {
    GET,
    POST
}

sealed class RequestBody {
    data class Json(val content: String) : RequestBody()
    data class Multipart(val parts: List<MultipartPart>) : RequestBody()
}

data class MultipartPart(
    val name: String,
    val filename: String?,
    val contentType: String?,
    val body: ByteArray
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (javaClass != other?.javaClass) return false
        other as MultipartPart
        return name == other.name &&
            filename == other.filename &&
            contentType == other.contentType &&
            body.contentEquals(other.body)
    }

    override fun hashCode(): Int {
        var result = name.hashCode()
        result = 31 * result + (filename?.hashCode() ?: 0)
        result = 31 * result + (contentType?.hashCode() ?: 0)
        result = 31 * result + body.contentHashCode()
        return result
    }
}

data class HttpResponse(
    val statusCode: Int,
    val body: ByteArray,
    val contentType: String?
) {
    fun bodyAsText(): String = body.decodeToString()

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (javaClass != other?.javaClass) return false
        other as HttpResponse
        return statusCode == other.statusCode &&
            body.contentEquals(other.body) &&
            contentType == other.contentType
    }

    override fun hashCode(): Int {
        var result = statusCode
        result = 31 * result + body.contentHashCode()
        result = 31 * result + (contentType?.hashCode() ?: 0)
        return result
    }
}
