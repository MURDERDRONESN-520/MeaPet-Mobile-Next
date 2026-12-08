/*
 * Copyright (c) 2026 llz121517
 * Copyright (c) 2026 FlexiAtom
 * Copyright (c) 2026 furina315
 * Copyright (c) 2026 MuXue
 *
 * SPDX-License-Identifier: MIT
 *
 * Permission is hereby granted, free of charge, to any person obtaining a copy
 * of this software and associated documentation files (the "Software"), to deal
 * in the Software without restriction, including without limitation the rights
 * to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
 * copies of the Software, and to permit persons to whom the Software is
 * furnished to do so, subject to the following conditions:
 *
 * The above copyright notice and this permission notice shall be included in all
 * copies or substantial portions of the Software.
 *
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
 * IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
 * FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
 * AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
 * LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
 * OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
 * SOFTWARE.
*/

package com.meapet.mobile.chat

import com.meapet.mobile.game.GameType
import com.meapet.mobile.core.UndoableAction

/**
 * 聊天 UI 状态。
 *
 * 不可变数据类，由 ChatViewModel 持有并通过 StateFlow 下发。
 * UI 层仅读取此状态驱动渲染，不直接修改。
 *
 * @property messages 消息列表
 * @property isLoading 是否正在等待 AI 响应
 * @property error 错误信息（非 null 时在对话流末尾显示错误卡片）
 * @property inputText 输入框当前文本
 * @property updateNotice 启动静默检测发现的新版本提示（Snackbar 用）
 * @property notice 一次性提示（如「云端识图失败，这次改用本地识屏」；Snackbar 用，非错误）
 * @property memoryContextInfo 当前记忆上下文摘要（如 "已加载 3 条记忆"）
 * @property exportRequest /export 计数器（每次 +1 触发 UI 发起 SAF CreateDocument；
 *   不用 boolean：同一轮里再敲一次 /export 也要再弹一次）
 * @property diaryOpenRequest /diary 计数器（每次 +1 触发 UI 切到日记页；同 /export 不用 boolean）
 * @property exitRequest /quit 计数器（每次 +1 触发 UI 执行退出序列；同 /export 不用 boolean）
 * @property activeGame 全屏对局页在开的游戏（null=不在对局中）；引擎真值在 ChatViewModel 的 GameHost，
 *   这里只放渲染开关
 * @property gameTick 对局内每落一子/每一步 +1——驱动 GameScreen 定向重组（引擎可变，不靠 equals）
 * @property pendingUndo 刚执行、仍在撤销窗口内的破坏性操作（null = 无可撤销项）
 */
data class ChatUiState(
    val messages: List<ChatMessage> = emptyList(),
    val isLoading: Boolean = false,
    val error: String? = null,
    val inputText: String = "",
    /**
     * 待发送的附件 chip（attachment-input）：选择器回来、已落盘的引用，发送时随消息清空。
     * 只活在这一行的待发状态里——发送前它们不是历史。
     */
    val pendingAttachments: List<com.meapet.mobile.chat.AttachmentRef> = emptyList(),
    val updateNotice: UpdateNoticeUi? = null,
    val notice: String? = null,
    val memoryContextInfo: String? = null,
    val exportRequest: Int = 0,
    /** 系统文本气泡入口跳回聊天页的计数器（每次 +1 触发 UI 切回 Page.CHAT，同 diaryOpenRequest 口径）。 */
    val chatOpenRequest: Int = 0,
    /** 系统文本气泡「和 MeaPet 说说」：每次 +1 触发 UI 切回聊天页并强制进档2（浮现档有输入框）。 */
    val talkTier2Request: Int = 0,
    val diaryOpenRequest: Int = 0,
    /** /model 计数器：每次 +1 触发 UI 弹出当前模型选择列表（同 diaryOpenRequest 口径）。 */
    val modelPickerRequest: Int = 0,
    /** /provider 计数器：每次 +1 触发 UI 跳设置→供应商页（同 diaryOpenRequest 口径）。 */
    val providerOpenRequest: Int = 0,
    /** 用户显式选过的思考档位名（null=未显式选，跟随模型默认档）。 */
    val explicitEffort: String? = null,
    /** /affection 计数器：每次 +1 触发 UI 切到关系页（同 diaryOpenRequest 口径）。 */
    val affectionOpenRequest: Int = 0,
    /** /notes 计数器：每次 +1 触发 UI 切到记事本页（同 diaryOpenRequest 口径；menu-to-widget-entry 补的入口）。 */
    val notesOpenRequest: Int = 0,
    val exitRequest: Int = 0,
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
    val pendingUndo: ChatUndo? = null,
    /** 启动首屏历史是否已加载完成（完成前不自动滚动，避免滚到中途又插页；llz c1f8536）。 */
    val initialLoadDone: Boolean = false,
    /**
     * 会话代际：清空/撤销恢复时自增，UI 据此重建消息列表与 LazyListState。
     * 把「数百条消息的滚动状态」原地切成 0 条会让 LazyLayout 回收 item 时内部 NPE
     * （llz b392560）；换一代整块重建更安全，清空/撤销是低频操作，成本可忽略。
     */
    val conversationEpoch: Long = 0,
    /** 手动压缩上下文进行中（状态条 MeaBusyBar 用它决定显示，见 ChatScreen）。 */
    val isCompacting: Boolean = false,
    /** 只对这张错误卡对应的发送轮次重试；其他操作报错时无目标（source-audit-fixes / MP-S01）。 */
    val errorRetryTargetId: String? = null,
    /**
     * 最近一次请求的上下文分段用量（聊天页输入框下侧横条用）。null = 还没发过请求。
     * 发送时由 ChatService 回传（apiMessages 构造那一刻最准），清空/读档后按同口径重算。
     */
    val contextUsage: ContextUsage? = null,
)

/**
 * 瞬时 UI 状态（DSH durable vs live 分层的 live 侧）。
 *
 * [ChatUiState] 仍是唯一的 StateFlow 出口（60+ 处 update 不动），但这些字段属于
 * live：不进 durable log、进程重启即丢。`live()` / `withLive()` 是 ResultProjector
 * 与 ViewModel 之间的边界映射，模块侧只认本结构，不碰持久化字段。
 */
data class LiveUiState(
    val isLoading: Boolean = false,
    val error: String? = null,
    val notice: String? = null,
    val isCompacting: Boolean = false,
    val contextUsage: ContextUsage? = null,
    val updateNotice: UpdateNoticeUi? = null,
)

fun ChatUiState.live(): LiveUiState = LiveUiState(
    isLoading = isLoading,
    error = error,
    notice = notice,
    isCompacting = isCompacting,
    contextUsage = contextUsage,
    updateNotice = updateNotice,
)

fun ChatUiState.withLive(live: LiveUiState): ChatUiState = copy(
    isLoading = live.isLoading,
    error = live.error,
    notice = live.notice,
    isCompacting = live.isCompacting,
    contextUsage = live.contextUsage,
    updateNotice = live.updateNotice,
)

/** UI 层展示的更新提示。 */
data class UpdateNoticeUi(
    val message: String,
    val url: String
)

/**
 * 聊天页可撤销的破坏性操作。
 *
 * 每个分支携带**执行前的快照**：这是撤销窗口内唯一的回滚依据，因此必须在
 * 真正执行清空之前取好。窗口到期后快照随之丢弃（ViewModel 置空 [ChatUiState.pendingUndo]）。
 */
sealed interface ChatUndo : UndoableAction {
    override val undoLabel: String get() = "撤销"

    /** 清除对话：快照为清空前的完整会话历史。 */
    data class ClearConversation(
        override val id: Long,
        override val deadlineMs: Long,
        /** 消息 + 压缩游标一起快照，撤销时完整还原（见 ChatService.ClearSnapshot）。 */
        val snapshot: com.meapet.mobile.chat.ChatService.ClearSnapshot
    ) : ChatUndo {
        override val message: String get() = "已清除 ${snapshot.messages.size} 条对话"
    }


}
