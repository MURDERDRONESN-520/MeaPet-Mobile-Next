package com.meapet.mobile.chat

import com.meapet.mobile.game.GameType
import com.meapet.mobile.memory.MemoryItem
import com.meapet.mobile.memory.MemoryStats

/**
 * 聊天 UI 状态。
 *
 * 不可变数据类，由 ChatViewModel 持有并通过 StateFlow 下发。
 * UI 层仅读取此状态驱动渲染，不直接修改。
 *
 * @property messages 消息列表
 * @property isLoading 是否正在等待 AI 响应
 * @property error 错误信息（非 null 时在对话流末尾显示错误卡片）
 * @property memoryContextInfo 当前记忆上下文摘要（如 "已加载 3 条记忆"）
 * @property inputText 输入框当前文本
 * @property updateNotice 启动静默检测发现的新版本提示（Snackbar 用）
 * @property notice 一次性提示（如「云端识图失败，这次改用本地识屏」；Snackbar 用，非错误）
 * @property memoryDialog 记忆查看对话框数据（null = 不显示）
 * @property exportRequest /export 计数器（每次 +1 触发 UI 发起 SAF CreateDocument；
 *   不用 boolean：同一轮里再敲一次 /export 也要再弹一次）
 * @property activeGame 全屏对局页在开的游戏（null=不在对局中）；引擎真值在 ChatViewModel 的 GameHost，
 *   这里只放渲染开关
 * @property gameTick 对局内每落一子/每一步 +1——驱动 GameScreen 定向重组（引擎可变，不靠 equals）
 */
data class ChatUiState(
    val messages: List<ChatMessage> = emptyList(),
    val isLoading: Boolean = false,
    val error: String? = null,
    val memoryContextInfo: String? = null,
    val inputText: String = "",
    val updateNotice: UpdateNoticeUi? = null,
    val notice: String? = null,
    val memoryDialog: MemoryDialogUi? = null,
    val exportRequest: Int = 0,
    val activeGame: GameType? = null,
    val gameTick: Int = 0,
    /**
     * 从归档片翻出来的更早消息，排在当前可见段**之前**。
     *
     * 它们是只读的历史：不进上下文、不参与预算、也不被 `/compact` 收拢。
     * 归档只该因为"人往上翻"而重新出现在屏幕上，不该因为别的原因回到模型的视野里——
     * 所以它单独一格，不并进 [messages]。
     */
    val olderMessages: List<ChatMessage> = emptyList(),
    /** 还有更早的片可翻。为 false 时列表顶部不再挂"上滑加载"的钩子。 */
    val hasMoreHistory: Boolean = false,
)

/** UI 层展示的更新提示。 */
data class UpdateNoticeUi(
    val message: String,
    val url: String
)

/** 记忆查看对话框数据。 */
data class MemoryDialogUi(
    val memories: List<MemoryItem> = emptyList(),
    val stats: MemoryStats = MemoryStats(),
    val isMemoryEnabled: Boolean = true
)

