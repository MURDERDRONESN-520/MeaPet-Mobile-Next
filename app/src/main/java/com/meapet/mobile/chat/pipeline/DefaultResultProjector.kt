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
