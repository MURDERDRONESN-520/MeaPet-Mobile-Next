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

import java.time.YearMonth

/**
 * 会话历史存储契约。
 *
 * 2026-11-18 起有两个实现：
 * - [JsonConversationStore]：JSON 文件形态（活动信封 + 月片），迁移读源与既有测试的基座；
 * - [com.meapet.mobile.db.RoomConversationStore]：SQLite（Room）形态，生产接线。
 *
 * 契约要点（两个实现都必须守住，否则管理器的语义会裂）：
 * - 写入收**整个信封**（消息 + 上下文游标 + 压缩边界 + 显示锚点），散装参数必漏；
 * - [persistAsync] 合并写（conflate）：连续提交只落最新快照，且**旧快照不得倒灌**
 *   （排队中的旧写撞上更新的同步写时作废）；
 * - 「归档」是一条内部边界：归档段不进 [loadEnvelope] 的信封，但 [loadArchived] /
 *   [loadArchivedPool] / [messagesBetween] / [removeFromShards] / [editInShard] 都要够得着它；
 * - 导入（[parseSnapshot]）按版本链判包，比应用新的包拒绝、不静默丢字段。
 */
/** 请求快照最小集（multi-provider）：使 Provider ID 永久在本地成立。 */
data class RequestSnapshot(
    val turnId: String,
    val provider: String,
    val model: String,
    val effort: String,
    val maxTokens: Int?,
    val systemPrompt: String,
    /** 工具 schema 数组 JSON。 */
    val tools: String,
)

interface ConversationStore {

    /** 启动加载：返回**活跃段信封**（游标/边界/锚点与消息同帧交出）。 */
    suspend fun loadEnvelope(): ConversationEnvelope

    /** 提交快照，异步合并落盘（不阻塞调用方）。 */
    fun persistAsync(snapshot: ConversationEnvelope)

    /** 记录信封并同步落盘，直到写完才返回（确定性落盘见 [ConversationManager.flush]）。 */
    suspend fun persist(snapshot: ConversationEnvelope)

    /** 归档段的时间段（月份），从新到旧。 */
    fun archivedMonths(): List<YearMonth>

    /** 读一段归档历史（只读，不并进内存列表，也不进上下文）。 */
    suspend fun loadArchived(month: YearMonth): ConversationEnvelope?

    /** 翻阅用的一池归档历史：所有归档段按时间由旧到新拼起来。 */
    suspend fun loadArchivedPool(): List<ChatMessage>

    /**
     * 时间窗取历史：`[fromInclusive, toExclusive)`，**归档段与活跃段一并覆盖**——
     * 素材采集按日取历史，窗口跨水位是常态，只扫一段就漏另一半。
     * 各形态按自己的索引过滤（Room 走 period 收窄 + ts 谓词；JSON 无索引就地过滤）。
     * 不承诺跨来源全序，要序由调用方排。
     */
    suspend fun messagesBetween(fromInclusive: Long, toExclusive: Long): List<ChatMessage>

    /** 归档段的删除（多选）。@return 实际删掉的条数。 */
    suspend fun removeFromShards(ids: Set<String>): Int

    /**
     * 归档段整体清空（data-category-clear）。@return 实际删掉的条数。
     *
     * 与 [removeFromShards] 的区别：清空要连空片文件一起收掉——按 id 删完会把片留成
     * 空壳，下次读取照旧枚举到它。「清屏」不走这里（那是 [ConversationManager.clear]，历史保留）。
     */
    suspend fun clearArchivedShards(): Int

    /** 归档段内改写某条的正文。@return 是否改到。 */
    suspend fun editInShard(id: String, content: String): Boolean

    /**
     * 导入用：判定包内文本是不是合法会话快照；返回 null = 解不动，调用方必须拒绝。
     */
    fun parseSnapshot(text: String): List<ChatMessage>?

    /**
     * 生成式导出：当前版本信封的**明文 JSON**（磁盘形态与本方法无关）。
     * 没有可导内容返回 null；密钥打不开当场抛 [com.meapet.mobile.security.KeyUnavailableException]。
     */
    suspend fun exportText(): String?

    /** 本店管理的数据在盘上是否处于密文形态（「密钥丢了还有密文」警示用，不看钥匙在不在）。 */
    fun hasCipherStoredData(): Boolean

    /** 记一条请求快照（默认 no-op，Room 实现落库；非 Room 存储无需快照）。 */
    suspend fun recordRequestSnapshot(snapshot: RequestSnapshot) = Unit
}
