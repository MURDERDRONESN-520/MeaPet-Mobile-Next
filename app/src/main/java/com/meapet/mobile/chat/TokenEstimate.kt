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

package com.meapet.mobile.chat

/**
 * 上下文的 token 估算。
 *
 * **这是估算，不是会计**：客户端拿不到 provider 回传的真实 usage，中文也没有本地精确分词。
 * 口径照原来 `/context` 那格——汉字约 1.6 char/token（Qwen/DeepSeek 的实测区间），
 * 其余约 4 char/token，每条消息再按角色/结构固定加 8。
 *
 * 从 `ChatViewModel` 里搬出来是因为上下文游标也要用它：
 * 预算判断在 [ConversationManager]，用量展示在 VM，两处各写一份估算公式
 * 迟早会让"屏幕上说的数"和"实际切的数"对不上——那正是这次分层要消灭的那类分家。
 */
object TokenEstimate {

    /** 一条消息的结构性开销（角色标记、分隔符），粗估用。 */
    private const val PER_MESSAGE_OVERHEAD = 8

    fun tokens(text: String): Int {
        val cjk = text.count { it.code in 0x4E00..0x9FFF }
        val other = text.length - cjk
        return (cjk / 1.6).toInt() + (other + 3) / 4
    }

    /**
     * 一条带图片附件的消息额外计 [IMAGE_TOKEN_ESTIMATE]（attachment-input：预算必须看见图）。
     * 供应商真实计费拿不到（类注释本意），所以用保守常量起步；文本类文档的内容本就是 content，
     * 不另计。
     */
    const val IMAGE_TOKEN_ESTIMATE = 1000

    fun tokens(message: ChatMessage): Int =
        tokens(message.content) + PER_MESSAGE_OVERHEAD +
            (if (message.attachment?.kind == AttachmentKind.IMAGE) IMAGE_TOKEN_ESTIMATE else 0)

    fun tokens(messages: List<ChatMessage>): Int = messages.sumOf { tokens(it) }
}
