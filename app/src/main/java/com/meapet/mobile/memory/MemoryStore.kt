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

package com.meapet.mobile.memory

/**
 * 记忆存储契约。
 *
 * 2026-11-18 起有两个实现：
 * - [com.meapet.mobile.memory.MemoryRepository]：JSON 文件形态（留作原名），迁移读源与既有测试的基座；
 * - [com.meapet.mobile.db.RoomMemoryStore]：SQLite（Room）形态，生产接线。
 *
 * 契约要点（两个实现都必须守住，否则上层语义会裂）：
 * - **读的方法碰到磁盘还不认识的数据，必须先把它并进来再回答**（JSON 形态是惰性
 *   `ensureLoadedLocked`，库形态是首访迁移）——「先写后载」的写入不得被旧盘内容覆盖，
 *   反过来旧盘内容也不得被一次新写入弄丢；
 * - 淘汰只动 [MemoryType.SHORT_TERM]/[MemoryType.LONG_TERM]：事实与特质永不自动淘汰，
 *   超过 [maxItems] 按「重要性 × 访问次数」从低到高淘汰；
 * - [replaceWith] 是导入语义：**先校验后替换**，解不动就原样返回 null 且一个字节都不动；
 *   校验通过后整体替换内存与磁盘（单事务），返回替换前真正在用的那份，供 [restoreAll] 回滚；
 * - [exportText] 是生成式导出：现算当前版本明文 JSON，不是回读盘上文件字节；
 * - [hasCipherStoredData] 回答的是「盘上的数据是不是密文形态」，**不看钥匙此刻在不在**——
 *   拿来提示「密钥丢了但密文还在」的那个警示。
 */
interface MemoryStore {

    /** 保存一条记忆（若 id 已存在则覆盖，不存在则新增）。 */
    suspend fun save(item: MemoryItem): MemoryItem

    /** 批量保存。 */
    suspend fun saveAll(items: List<MemoryItem>)

    /**
     * 在一次持锁/一个事务内应用一批新增/覆盖 + 删除，**整批只落盘一次**。
     *
     * @param upserts 要新增或按 id 覆盖的条目（按入参顺序应用）
     * @param deleteIds 要删除的条目 id
     */
    suspend fun applyChanges(upserts: List<MemoryItem>, deleteIds: Collection<String> = emptyList())

    /** 根据 ID 查询。 */
    suspend fun findById(id: String): MemoryItem?

    /** 获取所有记忆（按重要性降序）。 */
    suspend fun getAll(): List<MemoryItem>

    /** 按类型过滤（按重要性降序）。 */
    suspend fun getByType(type: MemoryType): List<MemoryItem>

    /**
     * 获取事实（[MemoryType.FACTUAL]）+ 特质（[MemoryType.CORE_TRAIT]），供每轮注入 system prompt。
     *
     * 超过 [maxCount] 时按重要性取前 N（**只影响注入**，存储与「查看记忆」界面仍是全量）。
     * 返回顺序固定按 [MemoryItem.createdAt] 升序——注入内容越稳定，服务端 prefix cache 越容易命中。
     */
    suspend fun getPersonaFacts(maxCount: Int = Int.MAX_VALUE): List<MemoryItem>

    /** 全文关键词搜索（简单包含匹配，按重要性降序）。 */
    suspend fun search(query: String): List<MemoryItem>

    /**
     * 获取与当前用户输入相关的短期/长期记忆。**纯读，不产生副作用。**
     *
     * 只匹配 [MemoryItem.keywords]（无视 content）；访问计数由调用方另行 [markAccessed]。
     *
     * @param userInput 当前对话上下文/用户输入
     * @param maxCount 最大返回条数
     */
    suspend fun getRelevant(userInput: String, maxCount: Int = 5): List<MemoryItem>

    /**
     * 标记一批记忆被访问（更新 [MemoryItem.accessCount] / [MemoryItem.lastAccessedAt] 的 LRU 权重）。
     * 找不到的 id 静默跳过。
     */
    suspend fun markAccessed(ids: Collection<String>)

    /** 删除指定记忆。 */
    suspend fun delete(id: String)

    /** 批量删除（整批只落盘一次）。 */
    suspend fun deleteAll(ids: Collection<String>)

    /** 清除所有记忆（包括事实/特质——这是用户手动操作，不受自动淘汰豁免规则限制）。 */
    suspend fun clear()

    /** 获取统计数据。 */
    suspend fun getStats(): MemoryStats

    /** 清除低价值缓存（内存压力时调用）。事实/特质不受影响。 */
    suspend fun trimCache()

    /** 启动预热用；任何公共方法都会先惰性加载，所以这只是提前触发同一逻辑。 */
    suspend fun loadFromDisk()

    /**
     * 导入用：整体替换内存与磁盘，成功返回**被替换掉的原内容**（调用方拿它回滚）。
     * 返回 null = 包内文本解不动，此时什么都没动。
     */
    suspend fun replaceWith(text: String): List<MemoryItem>?

    /** 回滚用：把 [replaceWith] 交还原样装回。 */
    suspend fun restoreAll(items: List<MemoryItem>)

    /**
     * 导出用：当前记忆清单的**明文 JSON**（磁盘形态与本方法无关）。
     * 没有可导出内容返回 null；密钥打不开当场抛
     * [com.meapet.mobile.security.KeyUnavailableException]。
     */
    suspend fun exportText(): String?

    /** 本店管理的数据在盘上是否处于密文形态（「密钥丢了还有密文」警示用，不看钥匙在不在）。 */
    fun hasCipherStoredData(): Boolean
}
