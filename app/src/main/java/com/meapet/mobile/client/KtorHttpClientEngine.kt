package com.meapet.mobile.client

import com.meapet.mobile.security.CompromisedCaTrustManager
import io.ktor.client.HttpClient
import io.ktor.client.call.body
// OkHttp：内置 Happy Eyeballs（IPv6 不通快速回退 IPv4），CIO 会卡在 IPv6 超时
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.header
import io.ktor.client.request.request
import io.ktor.client.request.setBody
import io.ktor.client.request.forms.MultiPartFormDataContent
import io.ktor.client.request.forms.formData
import io.ktor.http.ContentType
import io.ktor.http.Headers
import io.ktor.http.HttpHeaders
import io.ktor.http.contentType

/**
 * 基于 Ktor Client (CIO) 的默认 [HttpClientEngine] 实现。
 *
 * 该实现与 [OpenAiCompatibleClient] 完全解耦，可替换为 OkHttp、Apache 或测试 Fake。
 *
 * 默认超时按 LLM 非流式长回复场景放宽到 5 分钟；短预算场景（如点击取文）
 * 应另建实例并传入各自的超时参数，不与 LLM 共用同一引擎。
 */
class KtorHttpClientEngine(
    private val connectTimeoutMillis: Long = 30_000,
    private val requestTimeoutMillis: Long = 300_000,
    private val socketTimeoutMillis: Long = 300_000
) : HttpClientEngine {

    private val client = HttpClient(OkHttp) {
        expectSuccess = false
        engine {
            // 失效 CA 兼容（CIO 的 https{trustManager} 在 OkHttp 引擎不适用）：
            // 用平台信任库 + CompromisedCaTrustManager 拒绝泄露中间证书
            config {
                val tm = CompromisedCaTrustManager.shared
                val sslCtx = javax.net.ssl.SSLContext.getInstance("TLS").apply {
                    init(null, arrayOf(tm), null)
                }
                sslSocketFactory(sslCtx.socketFactory, tm)
            }
        }
        // install 块内的裸名会解析到 HttpTimeoutConfig 自身的可空属性（receiver 遮蔽构造参数），
        // 必须用 this@KtorHttpClientEngine 限定，否则超时被静默设成 null。
        install(HttpTimeout) {
            this.connectTimeoutMillis = this@KtorHttpClientEngine.connectTimeoutMillis
            this.requestTimeoutMillis = this@KtorHttpClientEngine.requestTimeoutMillis
            this.socketTimeoutMillis = this@KtorHttpClientEngine.socketTimeoutMillis
        }
    }

    override suspend fun execute(request: HttpRequest): HttpResponse {
        val t0 = System.currentTimeMillis()
        android.util.Log.d("KtorTiming", "start url=${request.url}")
        val ktorResponse = client.request(request.url) {
            method = when (request.method) {
                HttpMethod.GET -> io.ktor.http.HttpMethod.Get
                HttpMethod.POST -> io.ktor.http.HttpMethod.Post
            }

            request.headers.forEach { (key, value) ->
                header(key, value)
            }

            when (val body = request.body) {
                is RequestBody.Json -> {
                    contentType(ContentType.Application.Json)
                    setBody(body.content)
                }
                is RequestBody.Multipart -> {
                    setBody(
                        MultiPartFormDataContent(
                            formData {
                                body.parts.forEach { part ->
                                    append(
                                        part.name,
                                        part.body,
                                        Headers.build {
                                            part.contentType?.let {
                                                append(HttpHeaders.ContentType, it)
                                            }
                                            part.filename?.let {
                                                append(
                                                    HttpHeaders.ContentDisposition,
                                                    "filename=\"$it\""
                                                )
                                            }
                                        }
                                    )
                                }
                            }
                        )
                    )
                }
                null -> {}
            }
        }

        val tHeader = System.currentTimeMillis()
        android.util.Log.d("KtorTiming", "header=${ktorResponse.status.value} elapsed=${tHeader - t0}ms")
        val bodyBytes = ktorResponse.body<ByteArray>()
        android.util.Log.d("KtorTiming", "body=${bodyBytes.size} elapsed=${System.currentTimeMillis() - tHeader}ms")
        return HttpResponse(
            statusCode = ktorResponse.status.value,
            body = bodyBytes,
            contentType = ktorResponse.contentType()?.toString()
        )
    }

    override fun close() {
        client.close()
    }
}
