package com.meapet.mobile.chat.pipeline

/**
 * ResultProjector 默认实现（ResultHandler 小模块 3）。
 *
 * 职责单一：HandledResult → durable log + live UI 分层投影。
 * 通过注入的两个回调分别承载持久化与瞬时状态，不依赖 ChatService/VM（可独立验收）。
 */
class DefaultResultProjector(
    private val persist: (HandledResult, String) -> Unit,
    private val live: (HandledResult, String) -> Unit,
) : ResultProjector {
    override fun project(result: HandledResult, turnId: String) {
        when (result) {
            is HandledResult.Assistant, is HandledResult.ToolCalls -> persist(result, turnId)
            is HandledResult.Error, HandledResult.Cancelled -> Unit // 错误/取消不落 durable assistant
        }
        live(result, turnId) // live 侧全部要（含错误提示）
    }
}
