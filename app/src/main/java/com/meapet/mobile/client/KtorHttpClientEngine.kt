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
import io.ktor.client.statement.HttpResponse as KtorResponse
import io.ktor.http.ContentType
import io.ktor.http.Headers
import io.ktor.http.HttpHeaders
import io.ktor.http.contentType

/**
 * 基于 Ktor Client (OkHttp) 的默认 [HttpClientEngine] 实现。
 *
 * 该实现与 [OpenAiCompatibleClient] 完全解耦，可替换为 OkHttp、Apache 或测试 Fake。
 *
 * 默认超时按 LLM 非流式长回复场景放宽到 5 分钟；短预算场景（如点击取文）
 * 应另建实例并传入各自的超时参数，不与 LLM 共用同一引擎。
 */
class KtorHttpClientEngine(
    private val connectTimeoutMillis: Long = 30_000,
    private val requestTimeoutMillis: Long = 300_000,
    private val socketTimeoutMillis: Long = 300_000,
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

    /** 请求构造抽出来，execute 与 stream 共用，避免两处漂移。 */
    private suspend fun perform(request: HttpRequest): KtorResponse {
        android.util.Log.d("KtorTiming", "start url=${request.url}")
        return client.request(request.url) {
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
                is RequestBody.Multipart -> {
                    setBody(
                        MultiPartFormDataContent(
                            formData {
                                body.parts.forEach { part ->
                                    append(
                                        part.name,
                                        part.body,
                                        Headers.build {
                                            part.contentType?.let { append(HttpHeaders.ContentType, it) }
                                            part.filename?.let {
                                                append(HttpHeaders.ContentDisposition, "filename=\"$it\"")
                                            }
                                        },
                                    )
                                }
                            },
                        ),
                    )
                }
                null -> {}
            }
        }
    }

    override suspend fun execute(request: HttpRequest): HttpResponse {
        val t0 = System.currentTimeMillis()
        val ktorResponse = perform(request)
        val tHeader = System.currentTimeMillis()
        android.util.Log.d("KtorTiming", "header=${ktorResponse.status.value} elapsed=${tHeader - t0}ms")
        val bodyBytes = ktorResponse.body<ByteArray>()
        android.util.Log.d("KtorTiming", "body=${bodyBytes.size} elapsed=${System.currentTimeMillis() - tHeader}ms")
        return HttpResponse(
            statusCode = ktorResponse.status.value,
            body = bodyBytes,
            contentType = ktorResponse.contentType()?.toString(),
        )
    }

    /**
     * SSE 流式：按空行切事件，事件里的 `data:` 行拼成载荷回调（对齐 DSH sse.ts 的
     * EventSourceParserStream 语义）。非 2xx 不走流——整块 body 一次性回调，由
     * classifier 按状态分类，避免把错误 JSON 喂给 delta 解析器。
     */
    override suspend fun stream(request: HttpRequest, onChunk: (String) -> Unit): HttpResponse {
        val ktorResponse = perform(request)
        val status = ktorResponse.status.value
        val ctype = ktorResponse.contentType()?.toString()

        if (status !in 200..299) {
            val bytes = ktorResponse.body<ByteArray>()
            onChunk(String(bytes, Charsets.UTF_8))
            return HttpResponse(status, bytes, ctype)
        }

        // 非 SSE 响应（普通 JSON 网关）整块读取，由 StreamFrameSupport 走非流式完整 body 解析。
        if (ctype?.contains("text/event-stream", ignoreCase = true) != true) {
            val bytes = ktorResponse.body<ByteArray>()
            onChunk(String(bytes, Charsets.UTF_8))
            return HttpResponse(status, bytes, ctype)
        }

        // SSE 分帧照抄 DSH `packages/llm/llm-deepseek/src/sse.ts` 的 parseSse 语义：
        // 1) 交给成熟的解析层处理 chunked（这里由 Ktor body<String>() 完整解码，
        //    不再用 ByteReadChannel.readUTF8Line()——它在 chunked 末尾会把下一块头当数据，
        //    抛 ClosedByteChannelException: expected chunk size ... "[DONE]"）。
        // 2) 只处理**以空行终止的完整帧**，未终止的尾部不当事件（DSH 原注释同款）。
        // 3) event: 名与 JSON type 一致性由各协议 decoder 校验（对齐 DSH event.type mismatch）。
        val text = ktorResponse.body<String>()
        val collected = StringBuilder()
        val frames = text.split(Regex("\r?\n\r?\n"))
        for (frame in frames) {
            val lines = frame.lineSequence().toList()
            val payload = lines.filter { it.startsWith("data:") }
                .joinToString("\n") { it.removePrefix("data:").trimStart() }
            if (payload.isBlank()) continue
            collected.append(payload).append('\n')
            onChunk(payload)
        }
        return HttpResponse(status, collected.toString().encodeToByteArray(), ctype)
    }

    override fun close() {
        client.close()
    }
}
