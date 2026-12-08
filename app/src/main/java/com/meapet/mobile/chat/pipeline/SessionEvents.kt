/*
 * Copyright 2026 FlexiAtom
 *
 * SPDX-License-Identifier: Apache-2.0
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
*/

package com.meapet.mobile.chat.pipeline

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * DSH SessionEvent 规范日志（对齐 `core/session` 的 append-only log + deriveMessages）。
 *
 * 语义（人裁 2026-11-28，提案 session-event-sourcing）：
 * - **Model-visible means logged**：每个模型可见事实（system/user/assistant/tool/compaction）
 *   追加一条事件；模型历史由事件流投影得出，而不是可变列表。
 * - attempt / request-header 事实也落事件，但**不进模型历史**（对齐 DSH
 *   `assistant/attempt` 与 `request/header` 的关系）。
 * - append-only：不改写旧事件；`/clear` 前移游标、`/compact` 记摘要边界，日志独立保留。
 */
enum class SessionEventKind {
    /** system 提示词（每次请求冻结时的声明）。 */
    SYSTEM_MESSAGE,
    /** 用户输入（模型可见）。 */
    USER_MESSAGE,
    /** 助手可见正文（模型可见）。 */
    ASSISTANT_MESSAGE,
    /** 助手思考（模型可见但不进 UI 主文案；DSH reasoning 块）。 */
    ASSISTANT_REASONING,
    /** 工具调用（模型可见，assistant tool_calls）。 */
    TOOL_CALL,
    /** 工具结果（模型可见，role=tool）。 */
    TOOL_RESULT,
    /** 压缩事务开始（log-only）；无配对 end 即 crash 孤儿锁。 */
    COMPACTION_START,
    /** 压缩摘要记录（log-only，不进模型；模型可见的是另发的摘要消息）。 */
    COMPACTION_SUMMARY,
    /** 压缩事务结束（log-only）。 */
    COMPACTION_END,

    /** 请求快照（不进模型历史；对应 request_snapshots）。 */
    REQUEST_HEADER,
    /** 请求尝试（不进模型历史；对应 request_attempts）。 */
    ATTEMPT,
}

/** 会被 [derive] 投影进模型历史的事件类型。 */
val MODEL_VISIBLE_KINDS: Set<SessionEventKind> = setOf(
    SessionEventKind.SYSTEM_MESSAGE,
    SessionEventKind.USER_MESSAGE,
    SessionEventKind.ASSISTANT_MESSAGE,
    SessionEventKind.ASSISTANT_REASONING,
    SessionEventKind.TOOL_CALL,
    SessionEventKind.TOOL_RESULT,
)

@Serializable
data class SessionEvent(
    val id: String,
    /** append-only 全局序号（单调递增）。 */
    val seq: Long,
    val turnId: String?,
    val kind: SessionEventKind,
    /** 载荷：模型可见消息 = ChatMessage JSON；header/attempt = 结构化 JSON。 */
    val payload: String,
    val provider: String? = null,
    val model: String? = null,
    val createdAt: Long = 0L,
) {
    val isModelVisible: Boolean get() = kind in MODEL_VISIBLE_KINDS
}

/** 一次请求的完整重建（replay，对齐 DSH `request/header` 重建）。 */
data class ReplayedRequest(
    val systemPrompt: String?,
    /** 从事件流投影出的模型可见消息（已排除 attempt/header）。 */
    val messages: List<com.meapet.mobile.chat.ChatMessage>,
    val provider: String?,
    val model: String?,
)

/** append-only 事件存储（Room 实现在 db 层；Fake 用于单测）。 */
interface SessionEventStore {
    suspend fun append(event: SessionEvent)
    suspend fun eventsForTurn(turnId: String): List<SessionEvent>
    suspend fun allEvents(): List<SessionEvent>
    /** 最后一条 request/header（前端恢复当前选择的持久化真源，DSH 同款）。 */
    suspend fun latestRequestHeader(): SessionEvent?
    suspend fun nextSeq(): Long
}

/** 从 request/header 恢复的选择（带完整 provider/model pair）。 */
data class ResumedSelection(
    val provider: String,
    val model: String,
)

/** 从事件流投影模型可见消息（对齐 DSH `deriveMessages()`）。 */
object SessionEventProjector {
    private val json = Json { ignoreUnknownKeys = true }

    fun derive(events: List<SessionEvent>): List<com.meapet.mobile.chat.ChatMessage> =
        events.filter { it.isModelVisible }
            .sortedBy { it.seq }
            .mapNotNull { event ->
                runCatching { json.decodeFromString<com.meapet.mobile.chat.ChatMessage>(event.payload) }.getOrNull()
            }

    /** 重建某 turn 的请求（含 system/历史；attempt 事件被排除）。 */
    fun replay(events: List<SessionEvent>, turnId: String): ReplayedRequest {
        val turn = events.filter { it.turnId == turnId }.sortedBy { it.seq }
        // REQUEST_HEADER 的 payload 是纯 system 文本；SYSTEM_MESSAGE 的 payload 是消息 JSON。
        val header = turn.firstOrNull { it.kind == SessionEventKind.REQUEST_HEADER }
        val system = header?.payload?.takeIf { it.isNotBlank() }
            ?: turn.firstOrNull { it.kind == SessionEventKind.SYSTEM_MESSAGE }?.payload
                ?.let { runCatching { json.decodeFromString<com.meapet.mobile.chat.ChatMessage>(it).content }.getOrNull() }
        return ReplayedRequest(
            systemPrompt = system,
            messages = derive(turn),
            provider = header?.provider ?: turn.firstOrNull { it.provider != null }?.provider,
            model = header?.model ?: turn.firstOrNull { it.model != null }?.model,
        )
    }

    /**
     * 检测 crash 遗留的压缩孤儿锁（DSH：compaction/start 无匹配 compaction/end）。
     * 返回未配对的 start seq；正常事务 start/end 成对抵消。
     */
    fun orphanedCompactionLocks(events: List<SessionEvent>): List<Long> {
        val open = ArrayDeque<Long>()
        events.sortedBy { it.seq }.forEach { event ->
            when (event.kind) {
                SessionEventKind.COMPACTION_START -> open.addLast(event.seq)
                SessionEventKind.COMPACTION_END -> if (open.isNotEmpty()) open.removeFirst()
                else -> Unit
            }
        }
        return open.toList()
    }

    fun encode(message: com.meapet.mobile.chat.ChatMessage): String = json.encodeToString(message)

    /**
     * 跨路由恢复（DSH：路由变则丢弃不透明 id）：只接受 provider 仍存在的 header；
     * model 缺省算有效（provider 未声明模型表时不拦）。
     */
    fun resumeSelection(
        header: SessionEvent?,
        validProviderIds: Set<String>,
    ): ResumedSelection? {
        if (header == null || header.kind != SessionEventKind.REQUEST_HEADER) return null
        val provider = header.provider?.takeIf { it in validProviderIds } ?: return null
        val model = header.model?.takeIf { it.isNotBlank() } ?: return null
        return ResumedSelection(provider, model)
    }
}
