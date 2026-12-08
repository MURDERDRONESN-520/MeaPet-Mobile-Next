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

package com.meapet.mobile.diary

import com.meapet.mobile.chat.ChatMessage
import com.meapet.mobile.chat.ChatRole
import com.meapet.mobile.chat.ConversationManager
import com.meapet.mobile.memory.MemoryStore
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * 日记素材采集器。收录判据是**交互落在谁身上**（人裁 2026-11-20）：与「桌宠」这个
 * 主体的交互才收——聊天里主人亲口与桌宠的回复、识屏时桌宠的当场回复、取诗的诗评；
 * 拖动/捏合/开关菜单动的是窗体部件，主体不在场，不算主体经历。
 *
 * - **聊天路**：时间窗查询（[ConversationManager.messagesBetween]，活跃段含未落盘写 +
 *   归档段，Room 侧走 period 收窄 + ts 谓词）。「清除对话＝清屏不清历史」的裁定
 *   在这里兑现成素材语义：被清屏的、被归档的段落照样是那天发生过的事。
 *   识屏注入的**原始屏文本不进素材**（④改判 2026-11-20：总结在识屏当下已发生，
 *   日记不二次消化原始素材；原始文本只在识屏那次请求出端一次）——桌宠对屏的当场
 *   回复是普通 assistant 消息，本路照收。
 * - **记忆路**：当天**形成**的记忆条目（`createdAt` 落在当天）。上个月形成、今天才被
 *   想起的不是今天的事；今天形成的短期记忆是。
 * - **出口话路**：[PetUtteranceLog] 里当天的桌宠发言（现只有取诗——气泡不落盘，
 *   说过的话只有这里接得住）。
 * - **不进素材的**：system 消息（不是对话）、发送失败（桌宠没收到，没经历过）、
 *   /compact 摘要（它讲的是更早的天，挂在哪天就冒充哪天的事）、injected 原始屏文本
 *   （④改判，见上）、部件级手势（人裁：不是主体交互）。
 *
 * 采集是**忠实取证**，不做重要度筛选——「不能含有不重要的」管的是日记成品，
 * 由生成请求的指示把关（voice 03:33:40）；素材这边筛错了就永远找不回来。
 */
class DiaryMaterialCollector(
    private val conversationManager: ConversationManager?,
    private val memoryStore: MemoryStore?,
    private val utteranceLog: PetUtteranceLog? = null,
    private val zone: ZoneId = ZoneId.systemDefault(),
) {
    /** 取集一天的素材。三个来源都可以缺（没接的路线照空算，不抛）。 */
    suspend fun collect(day: LocalDate): DiaryMaterial {
        val from = day.atStartOfDay(zone).toInstant().toEpochMilli()
        val to = day.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()

        val chat = conversationManager?.let { cm ->
            // 时间窗下沉到 messagesBetween（索引窗查，不再全量扫两遍）；排除与
            // fromUser 拆分是素材语义，仍留在这边
            cm.messagesBetween(from, to)
                .filter(::isMaterial)
                // fromUser＝主人亲口：应用替用户塞的消息不是主人说的话（injected 已在
                // isMaterial 排除，本行只管真实用户消息）
                .map { DiaryChatEntry(it.timestamp, it.isUser, it.content) }
        }.orEmpty()

        val memories = memoryStore?.getAll()
            ?.filter { it.createdAt >= from && it.createdAt < to }
            ?.sortedBy { it.createdAt }
            ?.map { it.content }
            .orEmpty()

        val utterances = utteranceLog?.between(from, to).orEmpty()

        return DiaryMaterial(day, chat, memories, utterances)
    }

    /**
     * 最早有素材的那天（三源全空 = null）。空库补写的初始化起点从它定起——
     * 「只此一次的初始化」要从最早的历史补起，光靠逐日 collect 探不到头在哪。
     */
    suspend fun firstMaterialDay(): LocalDate? {
        val chatEarliest = conversationManager?.let { cm ->
            (cm.getMessages() + cm.loadArchivedPool())
                .distinctBy { it.id }
                .filter(::isMaterial)
                .minOfOrNull { it.timestamp }
        }
        val memoryEarliest = memoryStore?.getAll()?.minOfOrNull { it.createdAt }
        val utteranceEarliest = utteranceLog?.earliestTs()
        val earliest = listOfNotNull(chatEarliest, memoryEarliest, utteranceEarliest).minOrNull()
            ?: return null
        return Instant.ofEpochMilli(earliest).atZone(zone).toLocalDate()
    }

    private fun isMaterial(m: ChatMessage): Boolean = when {
        m.role == ChatRole.system -> false
        m.failed -> false
        m.summary -> false
        // ④改判（2026-11-20）：原始屏文本不进素材，桌宠对屏的当场回复才算经历
        m.injected -> false
        else -> true
    }
}
