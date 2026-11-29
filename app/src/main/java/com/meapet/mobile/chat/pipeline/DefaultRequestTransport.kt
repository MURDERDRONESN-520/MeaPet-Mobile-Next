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
        val decoder = request.adapter.newStreamDecoder() ?: return super.stream(request, onFrame)
        val collected = StringBuilder()
        val response = engine.stream(
            HttpRequest(
                method = HttpMethod.POST,
                url = request.path,
                headers = request.headers,
                body = RequestBody.Json(request.body),
            )
        ) { payload ->
            collected.append(payload).append('\n')
            val delta = decoder.decode(payload)
            if (delta.content != null || delta.reasoning != null) {
                onFrame(ResponseFrame(text = delta.content, reasoning = delta.reasoning, isFinal = false))
            }
        }
        // 末帧：非流式完整 body 回退 rawBody 路径；真流式走结构化 tool_calls/usage
        onFrame(StreamFrameSupport.finalFrame(request, collected.toString(), decoder.decode("[DONE]")))
        return response
    }

    override fun close() = engine.close()
}
