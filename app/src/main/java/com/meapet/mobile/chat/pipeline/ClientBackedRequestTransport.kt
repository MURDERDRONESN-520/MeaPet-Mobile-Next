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
        val decoder = request.adapter.newStreamDecoder() ?: return super.stream(request, onFrame)
        val collected = StringBuilder()
        val response = try {
            clientProvider().chatCompletionStream(request.body, request.model) { payload ->
                collected.append(payload).append('\n')
                val delta = decoder.decode(payload)
                if (delta.content != null || delta.reasoning != null) {
                    onFrame(ResponseFrame(text = delta.content, reasoning = delta.reasoning, isFinal = false))
                }
            }
        } catch (e: ApiException) {
            HttpResponse(e.statusCode, e.responseBody.encodeToByteArray(), null)
        }
        onFrame(StreamFrameSupport.finalFrame(request, collected.toString(), decoder.decode("[DONE]")))
        return response
    }

    override fun close() = Unit // client 生命周期由 VM 管，此处不关
}
