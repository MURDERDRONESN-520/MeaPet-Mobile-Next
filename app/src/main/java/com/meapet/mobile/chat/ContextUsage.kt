package com.meapet.mobile.chat

/**
 * 一次请求实际送进模型的上下文用量，按内容类型分段——聊天页输入框下方的用量横条据此着色。
 *
 * 参照 DSH TUI 的分段进度条（user-guide 5.2：按 system/prompt/assistant/tools 分段着色，
 * 右缘一个读数）。我方按自己的上下文分层分四段，每段都能从 `buildApiMessages` 的结果
 * 精确算出来（估算口径统一走 [TokenEstimate]，与预算裁剪同源，避免"屏上数字"和"实际切的"分家）：
 * - [system]：system 消息（人设 + 工具 hint + 常驻记忆 stable），基本不变；
 * - [messages]：可见对话（user + assistant + 压缩摘要），根窗口内随轮次增长；
 * - [tools]：`role=tool` 的工具结果，不展示但占上下文；
 * - [injection]：本轮 tailContext（时间 / 相关记忆 / 知识卡 / 回复语言指令），每轮都变。
 *
 * 本轮新增不单独占一段（DSH context-usage 同口径），[total] 是四段之和，即这次请求送出去的
 * 全部 token 估算。[window] 是模型窗口，[threshold] 是压缩阈值（ContextBudget 的判定线），
 * 横条右缘显示 `total/window 占比`，阈值处可画一根刻度。
 */
data class ContextUsage(
    val system: Int = 0,
    val messages: Int = 0,
    val tools: Int = 0,
    val injection: Int = 0,
    val window: Int = 0,
    val threshold: Int = 0,
) {
    val total: Int get() = system + messages + tools + injection

    val ratio: Float get() = if (window > 0) total.toFloat() / window else 0f

    companion object {
        /**
         * 从请求构造结果分段统计。[apiMessages] 是 [ConversationManager.buildApiMessages] 的产物
         * （首条必为 system），[tailTokens] 是本轮注入单独算——它已按 TailMode 并入最后一条 user，
         * 从 apiMessages 里拆不出来，所以用原始的 tailContext 文本另算一遍，并从 messages 段扣除，
         * 避免同一段被计两次。
         */
        fun from(
            apiMessages: List<ChatMessage>,
            tailTokens: Int,
            window: Int,
            threshold: Int,
        ): ContextUsage {
            val first = apiMessages.firstOrNull()
            val system = if (first?.role == ChatRole.system) TokenEstimate.tokens(first.content) else 0
            val toolTokens = apiMessages.filter { it.isTool }.sumOf { TokenEstimate.tokens(it) }
            // 其余为 user + assistant（含摘要）；扣掉并入的 tail，剩下才是纯对话
            val rest = apiMessages.drop(1).filterNot { it.isTool }
            val messages = (rest.sumOf { TokenEstimate.tokens(it) } - tailTokens).coerceAtLeast(0)
            return ContextUsage(
                system = system,
                messages = messages,
                tools = toolTokens,
                injection = tailTokens,
                window = window,
                threshold = threshold,
            )
        }
    }
}
