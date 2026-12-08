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

/**
 * session projection seam（对齐 DSH `ctx.sessionProjections` / `ProjectionDefinition`）。
 *
 * 领域注册纯 unit：`apply(state, event)` 必须同步、确定；**与 unit 无关的事件返回同一 state
 * 引用**（DSH：unchanged reference = zero downstream work）。registry 订阅 committed events
 * 并增量 fold，carrier 只读 snapshot——两边互不认识。
 */
interface SessionProjection<S> {
    val key: String
    val stateVersion: Int
    fun initial(): S
    fun apply(state: S, event: SessionEvent): S
}

/** 某 unit 在某 cursor 的完整状态（DSH snapshot 的 state + lastSeq 配对）。 */
data class ProjectionSnapshot<S>(
    val state: S,
    val lastSeq: Long,
)

/** 注册句柄：dispose 后仍能读（保留原 unit，按需对事件 fold）。 */
class ProjectionHandle<S> internal constructor(
    private val definition: SessionProjection<S>,
    private val registry: SessionProjectionRegistry,
) {
    fun stateOf(events: List<SessionEvent> = registry.committedEvents()): S =
        events.fold(definition.initial()) { state, event -> definition.apply(state, event) }

    fun readerFor(events: () -> List<SessionEvent>): () -> S = { stateOf(events()) }

    fun dispose() = registry.unregister(definition.key)
}

/** 轻量 registry：单会话（手机端），registry 驱动、领域不订阅。 */
class SessionProjectionRegistry {
    private data class Cell<S>(
        val definition: SessionProjection<S>,
        var state: S,
        var lastSeq: Long,
    )

    private val cells = LinkedHashMap<String, Cell<*>>()
    private val events = mutableListOf<SessionEvent>()

    fun <S> register(definition: SessionProjection<S>): ProjectionHandle<S> {
        val existing = cells[definition.key]
        require(existing == null || existing.definition.stateVersion == definition.stateVersion) {
            "projection key=${definition.key} version mismatch"
        }
        if (existing == null) {
            cells[definition.key] = Cell(definition, definition.initial(), currentSeq())
        }
        return ProjectionHandle(definition, this)
    }

    /** 提交事件：registry 统一驱动所有 unit（apply 必须纯；无关事件保留同引用）。 */
    fun drive(event: SessionEvent) {
        events += event
        cells.values.forEach { cell ->
            @Suppress("UNCHECKED_CAST")
            val cellTyped = cell as Cell<Any>
            cellTyped.state = cellTyped.definition.apply(cellTyped.state, event)
            cellTyped.lastSeq = event.seq
        }
    }

    fun <S> snapshot(key: String): ProjectionSnapshot<S>? {
        @Suppress("UNCHECKED_CAST")
        val cell = cells[key] as? Cell<S> ?: return null
        return ProjectionSnapshot(cell.state, cell.lastSeq)
    }

    fun committedEvents(): List<SessionEvent> = events.toList()

    fun currentSeq(): Long = events.lastOrNull()?.seq ?: 0L

    fun unregister(key: String) { cells.remove(key) }
}

/**
 * 内置 unit：模型可见消息投影（把 [SessionEventProjector.derive] 变成注册单元）。
 * 与 DSH 一致：attempt/header 等无关事件返回同一 List 引用，下游零工作。
 */
class ModelVisibleMessagesProjection : SessionProjection<List<com.meapet.mobile.chat.ChatMessage>> {
    override val key: String = "modelVisibleMessages"
    override val stateVersion: Int = 1
    override fun initial(): List<com.meapet.mobile.chat.ChatMessage> = emptyList()

    override fun apply(
        state: List<com.meapet.mobile.chat.ChatMessage>,
        event: SessionEvent,
    ): List<com.meapet.mobile.chat.ChatMessage> {
        if (!event.isModelVisible) return state
        val message = runCatching {
            kotlinx.serialization.json.Json.decodeFromString<com.meapet.mobile.chat.ChatMessage>(event.payload)
        }.getOrNull() ?: return state
        return state + message
    }
}
