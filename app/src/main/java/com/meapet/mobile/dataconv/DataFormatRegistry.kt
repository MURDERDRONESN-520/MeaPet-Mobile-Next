/*
 * Copyright (c) 2026 FlexiAtom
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

package com.meapet.mobile.dataconv

/**
 * 全 app 数据格式版本的统一登记表。
 *
 * 曾经三处分裂的版本登记（各格式 CURRENT_VERSION / BackupFormat.SUPPORTED_SCHEMA /
 * Room @Database version）都引到这里——一张表看全"每种数据现在是第几版"，
 * 备份 manifest 的逐条目 `schema` 与数据自身的 `dataVersion` 同源同值（同一条交换格式线）。
 *
 * 演进口径：只增不减；每前进一步，链上补一个 N→N+1 的转换器（JSON 链见
 * [DataConversion]；Room 链见各 Database 的 Migration 对），消费方照旧只引这里的常量。
 */
object DataFormatRegistry {

    // ── JSON 交换格式（信封 dataVersion ＝ 导出包 manifest 的逐条目 schema）──

    /** 会话历史：1 = 裸 `List<ChatMessage>` 数组；2 = [com.meapet.mobile.chat.ConversationEnvelope]。 */
    const val CHAT = 2

    /** 记忆库交换格式：1 = 裸 `List<MemoryItem>` 数组（1.8.0 出端时的形状）；2 = [com.meapet.mobile.memory.MemoryEnvelope]。 */
    const val MEMORY = 2

    /** 知识库交换格式：1 = 裸 `List<KnowledgeCard>` 数组（1.8.1 开发周期曾短暂出端）；2 = [com.meapet.mobile.knowledge.KnowledgeEnvelope]。 */
    const val KNOWLEDGE = 2

    /** 记事本交换格式：1 = [com.meapet.mobile.notes.NoteEnvelope]（新功能，无历史形状）。 */
    const val NOTES = 1

    // ── Room schema 版本（链步骤＝各 Database 的 Migration 对，执行引擎归 Room）──

    const val ROOM_CHAT = 10
    const val ROOM_MEMORY = 1
    /** 记事本（notes-todo）：独立库，1 = 首版。 */
    const val ROOM_NOTES = 1
    const val ROOM_KNOWLEDGE = 6
}
