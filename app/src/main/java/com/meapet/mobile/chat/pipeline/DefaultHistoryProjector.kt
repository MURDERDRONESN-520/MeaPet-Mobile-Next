package com.meapet.mobile.chat.pipeline

/**
 * HistoryProjector 默认实现：包装 ConversationManager.buildApiMessages（durable log → 模型可见消息）。
 * 对齐 DSH deriveMessages；后续可替换为 event-log 投影而不改调用方。
 */
class DefaultHistoryProjector(
    private val conversation: com.meapet.mobile.chat.ConversationManager,
) : HistoryProjector {
    override fun derive(
        systemPrompt: String,
        stableContext: String,
        tailContext: String,
        memoryOpsEchoTurns: Int,
    ): List<com.meapet.mobile.chat.ChatMessage> = conversation.buildApiMessages(
        systemPrompt = systemPrompt,
        stableContext = stableContext,
        tailContext = tailContext,
        memoryOpsEchoTurns = memoryOpsEchoTurns,
    )
}
