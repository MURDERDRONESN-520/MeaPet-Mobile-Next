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
