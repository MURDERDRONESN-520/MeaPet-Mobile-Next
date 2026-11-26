package com.meapet.mobile.viewmodel

import com.meapet.mobile.memory.MemoryType

/**
 * 聊天事件——ViewModel 接收的用户操作。
 */
sealed interface ChatEvent {
    /** 发送消息。 */
    data class SendMessage(val content: String) : ChatEvent

    /** 更新输入框文本。 */
    data class UpdateInput(val text: String) : ChatEvent

    /** 请求跳回聊天页（系统文本气泡入口在非聊天页触发时用）。 */
    data object OpenChat : ChatEvent

    /** 系统文本气泡「和 MeaPet 说说」：跳回聊天页并强制进档2（浮现档有输入框，档1看不到）。 */
    data object OpenChatTier2 : ChatEvent

    /** 清除对话历史。 */
    data object ClearConversation : ChatEvent

    /**
     * 压缩上下文（/compact 与三点菜单里的「compact」都走这里）：
     * 把旧对话压成一条前情摘要替换掉，最近几轮原样留着，被替换的原文留一份可回退副本。
     */
    data object CompactContext : ChatEvent

    /** 清除记忆。 */
    data object ClearMemory : ChatEvent

    /** 打开记忆查看对话框。 */
    data object ShowMemories : ChatEvent

    /** 关闭记忆查看对话框。 */
    data object DismissMemories : ChatEvent

    /** 删除单条记忆。 */
    data class DeleteMemory(val id: String) : ChatEvent

    /** 人工新增一条记忆（类型/重要性编辑器可编，默认口径见 MemoryManager.addMemory）。 */
    data class AddMemory(val content: String, val type: MemoryType, val importance: Float) : ChatEvent

    /** 人工修改一条记忆——内容/类型/重要性可编，id/keywords/访问记录原样保留。 */
    data class UpdateMemory(val id: String, val content: String, val type: MemoryType, val importance: Float) : ChatEvent

    /** 重新发送上一条消息（失败后重试）。 */
    data object RetryLastMessage : ChatEvent

    /** 重发**指定**那条用户消息（失败气泡上的重试；id 由 UI 给，不再"猜最后一条"）。 */
    data class RetryMessage(val id: String) : ChatEvent

    /**
     * 重新生成：挂在最新一条气泡下的按键。
     *
     * 目标是助手回复时，找到它对应的那句提问、丢掉旧回复后重发；
     * 目标本身就是**发送失败的那句提问**时（这一版失败不再回滚，它会留在列表里当最新一条），
     * 「重新生成」就是把这句重发一次——不能往回找上一条提问，那是另一句话。
     */
    data class Regenerate(val messageId: String) : ChatEvent

    /** 撤回一条消息（连同它引发的回复一起从历史与显示里移除）。 */
    data class RecallMessage(val id: String) : ChatEvent

    /** 批量撤回多选模式里选中的若干条。 */
    data class RecallMessages(val ids: List<String>) : ChatEvent

    /**
     * /rewind：从最近第 [fromLast] 条提问起撤回（连同它引发的回复）。
     * fromLast=1 即撤回最近一轮。
     */
    data class Rewind(val fromLast: Int) : ChatEvent

    /** /export：把会话原文经 SAF 写成一份 JSON（用户自选落点）。 */
    data class Export(val uri: android.net.Uri) : ChatEvent

    /**
     * 修改一条消息的正文——**只改，不重发**（用户 2026-11-05 第 6 格）。
     *
     * 提问与回复都能改：改回复的场合是模型说错了、用户想把它纠正成正确说法留在历史里，
     * 那不需要一次新的请求；重发是「重新生成」那一格的事，两件事不搅在一起。
     */
    data class EditMessage(val id: String, val content: String) : ChatEvent

    /** 清除错误。 */
    data object DismissError : ChatEvent

    /** 打开全屏对局页（组件点按或 /命令，人裁 2026-11-09 两路入口）。 */
    data class OpenGame(val type: com.meapet.mobile.game.GameType) : ChatEvent

    /** 退出对局页（引擎留在宿主里，回来续战）。 */
    data object CloseGame : ChatEvent

    /** 清除记忆信息提示（Snackbar 已显示）。 */
    data object DismissMemoryInfo : ChatEvent

    /** 启动静默检测更新提示已展示。 */
    data object DismissUpdateNotice : ChatEvent

    /** 识屏失败提示（如云端识图失败已回退本地）已展示。 */
    data object DismissNotice : ChatEvent
}
