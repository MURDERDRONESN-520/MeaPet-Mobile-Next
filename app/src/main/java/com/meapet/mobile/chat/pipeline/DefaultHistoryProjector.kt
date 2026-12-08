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
