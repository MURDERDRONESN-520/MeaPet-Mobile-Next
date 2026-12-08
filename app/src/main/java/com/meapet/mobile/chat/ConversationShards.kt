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

import java.io.File
import java.time.Instant
import java.time.YearMonth
import java.time.ZoneId

/**
 * 会话分片的命名与切分判据。
 *
 * 人已裁：**按周期切分片，且后续要提供管理器**（清理/导出/查看某一片）。
 * 管理器本次不做，但它依赖的三件事在这里就定死了：
 * - **片名即索引**——列目录 + 一个正则就是全部片，不另建一份会漂移的清单文件；
 * - **单片可读**——一片就是一个完整的 [ConversationEnvelope]，读法与活动片同一条路；
 * - **活动片名字不变**——`meapet_conversation.json` 一直是"当前那一片"，
 *   升级前已经写下的文件不用改名就仍然是活动片。
 *
 * 切分是**机会主义**的：只在启动时把"比本月更早、且在压缩边界之前"的那一段挪走。
 * 不做后台常驻切割，也不保证一片恰好等于一个自然月——理由见 [archiveCut]。
 */
object ConversationShards {

    const val ACTIVE_NAME = "meapet_conversation.json"

    private val SHARD_PATTERN = Regex("meapet_conversation_(\\d{4}-\\d{2})\\.json")

    fun shardName(month: YearMonth): String = "meapet_conversation_$month.json"

    /** 从文件名认月份；认不出来返回 null（临时文件、`.corrupt`、`.v1.bak` 都该走到 null）。 */
    fun monthOf(fileName: String): YearMonth? {
        val m = SHARD_PATTERN.matchEntire(fileName) ?: return null
        return runCatching { YearMonth.parse(m.groupValues[1]) }.getOrNull()
    }

    /** 归档片，按月份**从新到旧**排——往回翻阅就是这个顺序。 */
    fun archivedMonths(dir: File): List<YearMonth> =
        dir.list()?.mapNotNull { monthOf(it) }?.sortedDescending() ?: emptyList()

    /**
     * 活动片里该切走多少条：`min(本月第一条的下标, 压缩边界的下标)`。
     *
     * 两个上界各有各的理由：
     * - **本月第一条**：这就是"按周期切"的周期线；
     * - **压缩边界**：边界之前的原文才是"模型已经不看"的那段。切走边界之后、
     *   又早于本月的消息，会把摘要留在活动片而把它的**上下文**归档掉——
     *   模型丢掉前情去续话，而这正是压缩最不该发生的事。
     *
     * 三条上界，少一条都会出事：
     * - **周期线**：这就是"按周期切"的意思；
     * - **压缩边界**：越过它就把摘要连同它锚定的前情归档掉了，模型会丢前情去续话；
     * - **上下文游标**：越过它就是把**还在发**的消息归档——用户会突然觉得"它不记得上周说的事了"，
     *   而盘上明明还在。这条是后加的：只按前两条切时，跨月但没压缩过的会话里，
     *   最近几天仍在上下文内的原文会被一起切走。
     *
     * 没有边界时那个上界取列表长度（不是 0），否则一条都切不动，分片就失去意义。
     */
    fun archiveCut(
        messages: List<ChatMessage>,
        now: YearMonth,
        boundaryIndex: Int,
        contextStartIndex: Int,
        zone: ZoneId = ZoneId.systemDefault(),
    ): Int {
        if (messages.isEmpty()) return 0
        val firstThisMonth = messages.indexOfFirst { YearMonth.from(Instant.ofEpochMilli(it.timestamp).atZone(zone)) == now }
        val periodCut = if (firstThisMonth < 0) messages.size else firstThisMonth
        return minOf(
            periodCut,
            boundaryIndex.coerceIn(0, messages.size),
            contextStartIndex.coerceIn(0, messages.size),
        )
    }

    /** 把要归档的那一段按月份分组（保持原有先后），供逐片追加。 */
    fun groupByMonth(
        slice: List<ChatMessage>,
        zone: ZoneId = ZoneId.systemDefault(),
    ): Map<YearMonth, List<ChatMessage>> =
        slice.groupBy { YearMonth.from(Instant.ofEpochMilli(it.timestamp).atZone(zone)) }
            .toSortedMap()
}
