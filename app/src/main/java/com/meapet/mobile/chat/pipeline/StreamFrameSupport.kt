package com.meapet.mobile.chat.pipeline

import com.meapet.mobile.client.model.ApiResponse
import com.meapet.mobile.client.model.StreamDelta

/**
 * 流式末帧的兼容判定。
 *
 * 引擎的 `stream()` 默认实现（Fake / 不支持流式的网关）会把整块 body 当一个 chunk 回调；
 * 这时载荷其实是**非流式完整响应**（choices[0].message），delta 解码器取不到任何正文。
 * 判定方法：把收集到的载荷当完整 JSON 解析一次，能拿到正文/工具就走原 rawBody 路径，
 * 否则按流式结构化末帧（tool_calls/usage 由 decoder 拼装）处理。
 */
internal object StreamFrameSupport {
    fun finalFrame(request: FrozenRequest, collected: String, decoded: StreamDelta): ResponseFrame {
        val body = collected.trim()
        val fullResponse = body.startsWith("{") && (
            !ApiResponse.chatContentFor(request.adapter.kind, body).isNullOrBlank() ||
                ApiResponse.chatToolCallsFor(request.adapter.kind, body).isNotEmpty()
            )
        return if (fullResponse) {
            ResponseFrame(isFinal = true, rawBody = body)
        } else {
            ResponseFrame(
                isFinal = true,
                toolCalls = decoded.toolCalls,
                promptTokens = decoded.promptTokens,
            )
        }
    }
}
