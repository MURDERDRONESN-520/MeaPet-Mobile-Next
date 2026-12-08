/*
 * Copyright (c) 2026 llz121517
 * Copyright (c) 2026 FlexiAtom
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

import java.util.UUID
import com.meapet.mobile.chat.tools.ToolCall
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient

/**
 * 消息角色枚举。
 */
@Serializable
enum class ChatRole {
    system, user, assistant,
    /** 工具执行结果（OpenAI role=tool）：属于某轮 turn 的历史记录，不展示给用户。 */
    tool
}

/**
 * 聊天消息领域模型。
 *
 * 该模型贯穿整个聊天子系统，从 ChatService → ConversationManager → ViewModel → UI。
 * 可序列化以支持会话历史持久化（[ConversationStore]）。
 *
 * @property role 消息角色
 * @property content 消息文本内容（助手消息已剥离记忆协议块，即用户看到的正文）
 * @property memoryOpsBlock 助手回复里附带的记忆协议块原文（含围栏），无则为 null。
 *   不参与 UI 展示，仅在组装 API 请求时贴回历史——模型是照着自己过去的回复学格式的，
 *   历史里若全是「没有块」的回复，system prompt 里写多少遍「必须输出」都压不过这份实证。
 * @property id 唯一标识（UUID）
 * @property timestamp 消息时间戳
 * @property isStreaming 是否正在流式输出中（运行时状态，不持久化）
 * @property failed 这条 user 消息**没能送达模型**（网络断、额度、响应无内容、被取消）。
 *   它留在历史里并照常持久化——用户说过的话不该因为一次失败就蒸发；
 *   但被 [ConversationManager.buildApiMessages] 排除：没发出去过的话不能冒充发出去过，
 *   那正是当初"失败即回滚"想挡住的幽灵消息污染。
 * @property summary /compact 产出的前情摘要。它**必须挂在 assistant 角色上**才会被发回模型
 *   （组装请求时 system 只留开头那条系统提示），但它不是模型说的话——所以 UI 给它单独一种
 *   居中圆角气泡，不占 LLM 那一侧、也不带头像（用户 2026-11-05 第 8 格）。
 * @property injected 这条 user 消息是**应用替用户**把屏幕内容塞进去的（识屏文本通道 / 云端视觉）。
 *   它进上下文（那正是识屏的意义），但不进聊天列表显示——屏上文字动辄几百行，
 *   混在对话里既读不懂也滚不动（用户 2026-11-05 裁：标记并隐藏）。
 */
@Serializable
data class ChatMessage(
    val role: ChatRole,
    val content: String,
    val memoryOpsBlock: String? = null,
    val id: String = UUID.randomUUID().toString(),
    val timestamp: Long = System.currentTimeMillis(),
    @Transient val isStreaming: Boolean = false,
    val failed: Boolean = false,
    val injected: Boolean = false,
    val summary: Boolean = false,
    /**
     * 仅 role=assistant：用户在生成途中**打断**后保留的半截回复标记（cancel-interrupted-transcript）。
     * 对齐 DSH `assistant/message` 的 `interrupted:true`（agent.ts:493-515、types.ts:346-364）——
     * 半截正文对用户可见、入后续请求投影（模型知道自己上次只说到一半），但不得被当成功回复
     * 参与互校或作为重试锚点。无正文可留时不落这条（见 ChatService 取消分支）。
     */
    val interrupted: Boolean = false,
    /** 所属 turn 的 id：同一轮的 user + assistant 片段 + tool 结果共用，供整轮事务回滚/重试。 */
    val turnId: String? = null,
    /** 仅 role=tool：对应 assistant 声明里 tool_calls[].id。 */
    val toolCallId: String? = null,
    /** 仅 role=tool：被调用的工具名（排查用，不参与请求）。 */
    val toolName: String? = null,
    /**
     * 仅 role=assistant：该轮模型声明的工具调用（含真实 argumentsJson）。必须与本轮 tool 消息
     * 成对落库/回灌——OpenAI 兼容端点要求 role=tool 前面有带 tool_calls 的 assistant，否则 HTTP 400
     * （"Messages with role 'tool' must be a response to a preceding message with 'tool_calls'"）。
     * 旧历史/JSON 缺此字段读 null（ignoreUnknownKeys），由投影层与存量清理兜底。
     */
    val toolCalls: List<ToolCall>? = null,
    /** 助手消息：模型的思考内容（折叠展示用，不参与请求、不进预算裁剪）。 */
    val reasoning: String? = null,
    /** 发送这条消息时用的 provider/model（会话归属：已发消息保留自身模型，不随当前选择变）。 */
    val provider: String? = null,
    val model: String? = null,
    /**
     * 仅 role=user（attachment-input，DSH 解耦）：非空 = 这是一条**独立附件消息**——
     * 它自己的删除/显示/生命周期都是「这一条」的事，不挂在文本消息上。
     * 正文与字节在 `AttachmentStore` 磁盘里，这里只放引用；UI 给独立气泡（缩略/文件名）。
     * 发请求时按 [turnId] 投影合并进该轮 user 文本消息（防连续 user 触发 alternation）。
     */
    val attachment: AttachmentRef? = null,
) {
    /** 是否为用户消息。 */
    val isUser: Boolean get() = role == ChatRole.user

    /** 是否为助手消息。 */
    val isAssistant: Boolean get() = role == ChatRole.assistant

    /** 是否为系统消息。 */
    val isSystem: Boolean get() = role == ChatRole.system

    /** 是否为工具结果消息（不展示给用户，也不参与预算裁剪为普通对话）。 */
    val isTool: Boolean get() = role == ChatRole.tool

    /** 是否在聊天列表里可见（tool 与 system 不展示）。 */
    val isVisibleInUi: Boolean get() = role != ChatRole.tool && role != ChatRole.system
}
