/*
 * Copyright (c) 2026 llz121517
 * Copyright (c) 2026 FlexiAtom
 * Copyright (c) 2026 白喵喵喵喵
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

import com.meapet.mobile.security.CompromisedCaTrustManager
import io.ktor.client.HttpClient
import io.ktor.client.call.body
// OkHttp：内置 Happy Eyeballs（IPv6 不通快速回退 IPv4），CIO 会卡在 IPv6 超时
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.forms.MultiPartFormDataContent
import io.ktor.client.request.forms.formData
import io.ktor.client.request.header
import io.ktor.client.request.prepareRequest
import io.ktor.client.request.request
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.ContentType
import io.ktor.http.Headers
import io.ktor.http.HttpHeaders
import io.ktor.http.contentType
import io.ktor.utils.io.readAvailable

/**
 * 基于 Ktor Client (OkHttp) 的默认 [HttpClientEngine] 实现。
 *
 * 默认超时按 LLM 长回复放宽到 5 分钟；短预算场景（如点击取文）应另建实例。
 */
class KtorHttpClientEngine(
    private val connectTimeoutMillis: Long = 30_000,
    private val requestTimeoutMillis: Long = 300_000,
    private val socketTimeoutMillis: Long = 300_000,
) : HttpClientEngine {

    private val client = HttpClient(OkHttp) {
        expectSuccess = false
        engine {
            config {
                // 平台信任库 + CompromisedCaTrustManager 拒绝泄露中间证书。
                val tm = CompromisedCaTrustManager.shared
                val sslCtx = javax.net.ssl.SSLContext.getInstance("TLS").apply {
                    init(null, arrayOf(tm), null)
                }
                sslSocketFactory(sslCtx.socketFactory, tm)
            }
        }
        // 限定构造参数名，避免读到 install 配置 receiver 的默认值。
        install(HttpTimeout) {
            this.connectTimeoutMillis = this@KtorHttpClientEngine.connectTimeoutMillis
            this.requestTimeoutMillis = this@KtorHttpClientEngine.requestTimeoutMillis
            this.socketTimeoutMillis = this@KtorHttpClientEngine.socketTimeoutMillis
        }
    }

    /** 普通请求与未缓存的 SSE 共用请求构造。 */
    private fun HttpRequestBuilder.configure(request: HttpRequest) {
        method = when (request.method) {
            HttpMethod.GET -> io.ktor.http.HttpMethod.Get
            HttpMethod.POST -> io.ktor.http.HttpMethod.Post
        }
        request.headers.forEach { (key, value) -> header(key, value) }
        when (val body = request.body) {
            is RequestBody.Json -> {
                contentType(ContentType.Application.Json)
                setBody(body.content)
            }
            is RequestBody.Multipart -> setBody(
                MultiPartFormDataContent(
                    formData {
                        body.parts.forEach { part ->
                            append(part.name, part.body, Headers.build {
                                part.contentType?.let { append(HttpHeaders.ContentType, it) }
                                part.filename?.let { append(HttpHeaders.ContentDisposition, "filename=\"$it\"") }
                            })
                        }
                    },
                ),
            )
            null -> Unit
        }
    }

    override suspend fun execute(request: HttpRequest): HttpResponse {
        val t0 = System.currentTimeMillis()
        android.util.Log.d("KtorTiming", "start url=${request.url}")
        val response = client.request(request.url) { configure(request) }
        val tHeader = System.currentTimeMillis()
        android.util.Log.d("KtorTiming", "header=${response.status.value} elapsed=${tHeader - t0}ms")
        val body = response.body<ByteArray>()
        android.util.Log.d("KtorTiming", "body=${body.size} elapsed=${System.currentTimeMillis() - tHeader}ms")
        return HttpResponse(response.status.value, body, response.contentType()?.toString())
    }

    override suspend fun stream(request: HttpRequest, onEvent: (SseEvent) -> Unit): HttpResponse =
        // HttpStatement.execute(block) 不预缓存正文；只在回调生命周期内读取响应 channel。
        client.prepareRequest(request.url) { configure(request) }.execute { response ->
            val status = response.status.value
            val contentType = response.contentType()?.toString()
            if (status !in 200..299 || !contentType.isEventStream()) {
                return@execute HttpResponse(status, response.body<ByteArray>(), contentType)
            }

            val parser = SseEventParser(onEvent)
            val channel = response.bodyAsChannel()
            val buffer = ByteArray(8 * 1024)
            while (true) {
                val count = channel.readAvailable(buffer, 0, buffer.size)
                if (count < 0) break
                if (count > 0) parser.feed(buffer, count)
            }
            // 成功 SSE 不保留整份原文。协议完成/失败由下游解码器判定，不以 EOF 当成功。
            HttpResponse(status, ByteArray(0), contentType)
        }

    override fun close() {
        client.close()
    }
}
