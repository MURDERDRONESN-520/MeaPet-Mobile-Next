package com.meapet.mobile.chat.pipeline

/**
 * ResultProjector 默认实现（ResultHandler 小模块 3）。
 *
 * 职责单一：HandledResult → durable log + live UI 分层投影。
 * - durable：仅成功结果（Assistant / ToolCalls）经 [persist] 落库（suspend，Room）。
 * - live：通过 [LiveProjection] 只暴露瞬时字段，不含任何持久化语义。
 *
 * 对齐 DSH `assistant-stream.ts:79-110`：先落库（拿到 seq），再 emit live committed；
 * 落库失败时抛错由调用方决定 abandoned，live 侧不收到成功投影。
 */
class DefaultResultProjector(
    private val persist: suspend (HandledResult, String) -> Unit,
    private val live: (LiveProjection, String) -> Unit,
) : ResultProjector {
    override suspend fun project(result: HandledResult, turnId: String) {
        when (result) {
            is HandledResult.Assistant -> {
                persist(result, turnId) // durable 先落；失败则 live 不收到成功投影
                live(LiveProjection(assistantText = result.content), turnId)
            }
            is HandledResult.ToolCalls -> {
                persist(result, turnId)
                live(LiveProjection(assistantText = result.content), turnId)
            }
            is HandledResult.Error -> live(LiveProjection(error = result.message), turnId)
            HandledResult.Cancelled -> live(LiveProjection(cancelled = true), turnId)
        }
    }
}
