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

package com.meapet.mobile.knowledge

/**
 * 知识库存储契约（2026-11-18 起两个实现）：
 * - [com.meapet.mobile.knowledge.KnowledgeRepository]：JSON 文件形态（留作原名），迁移读源与既有测试的基座；
 * - [com.meapet.mobile.db.RoomKnowledgeStore]：SQLite（Room）形态，生产接线。
 *
 * 契约要点（两个实现都必须守住，否则上层语义会裂）：
 * - **读的方法碰到磁盘还不认识的数据，必须先把它并进来再回答**（JSON 形态是惰性
 *   `ensureLoadedLocked`，库形态是首访迁移）；
 * - **落盘单位＝天**（v3 人裁 2026-11-16）：一天一条天记录，`date` 是逻辑主键，
 *   事件列表住在天记录里不单独落盘；[saveForDate] 按 `date` 命中整条替换，不看 id；
 * - 状态面只有 `DRAFT`/`ACTIVE`（人裁 2026-11-21 摘除 `DISCARDED`）：删除不是状态，
 *   是同 id 覆写（日记页删除＝覆写为「今日无事」预制，撤销＝覆写回快照）；
 * - [replaceWith] 是导入语义：**先校验后替换**，解不动就原样返回 null 且一个字节都不动；
 *   校验通过后整体替换，返回替换前真正在用的那份，供 [restoreAll] 回滚；
 * - [exportText] 是生成式导出：现算当前版本明文 JSON，不是回读盘上文件字节；
 * - [hasCipherStoredData] 回答的是「盘上的数据是不是密文形态」，**不看钥匙此刻在不在**。
 */
interface KnowledgeStore {

    /** 参与检索的天记录（`DRAFT` 永不出现）。 */
    suspend fun retrievable(): List<KnowledgeCard>

    /** 全部天记录（含 `DRAFT`），补记锚点与重嵌回填用。 */
    suspend fun all(): List<KnowledgeCard>

    /** 按 id 查天记录。 */
    suspend fun findById(id: String): KnowledgeCard?

    /** 按日取天记录（日记列表与「补记今天有没有写过」都走它）。 */
    suspend fun byDate(isoDate: String): KnowledgeCard?

    /** 时间主路的过滤窗口：`[fromInclusive, toInclusive]`，两端都是 ISO 日期，按日升序。 */
    suspend fun inDateRange(fromInclusive: String, toInclusive: String): List<KnowledgeCard>

    /** 直接落一条（编辑器改写正文、导入整库都走它）；同一 id 是覆盖语义。 */
    suspend fun save(card: KnowledgeCard)

    /**
     * 按日保存：`date` 命中就整条替换（不看 id）。生成器一天只产一条，
     * 重跑/重生成不会把同一天叠成两条；返回被换下的旧记录，供上层判断「今天已有」。
     */
    suspend fun saveForDate(card: KnowledgeCard): KnowledgeCard?

    /**
     * 命中埋点：落**事件**上（事件自带 id，按事件定位）。
     * 不 bump 天记录的 `updatedAt`——埋点是检索元数据，不是内容变更。
     */
    suspend fun touchEventHit(eventId: String, nowMs: Long)

    /**
     * 导入用：整体替换，成功返回**被替换掉的原内容**（调用方拿它回滚）。
     * 返回 null = 包内文本解不动，此时什么都没动。
     */
    suspend fun replaceWith(text: String): List<KnowledgeCard>?

    /**
     * 数据管理用（data-category-clear）：清空全部天记录与空日区间。@return 实际删掉的卡片数。
     * 与 [replaceWith] 的导入替换不同——这里不留回滚份，清完即终点。
     * 实现必须同时落「已清除于哪一天」锚点（[clearedOn]）——否则日切补记把空库
     * 误认成全新安装引导，从最早素材日把已清除的日记重新生成回来（真机实测 2026-12-05）。
     */
    suspend fun clearAll(): Int

    /** [clearAll] 落下的锚点：最近一次数据管理清除发生在哪一天；从未清除过返回 null。 */
    suspend fun clearedOn(): java.time.LocalDate?

    /**
     * 备份导入用：把清除锚点设为指定日（null=删除锚点，恢复"从未清除"）。
     * 与 [clearedOn] 成对——严格口径下这是用户操作产生的状态，换机须跟走。
     */
    suspend fun setClearedOn(day: java.time.LocalDate?)

    /** 回滚用：把 [replaceWith] 交还原样装回。 */
    suspend fun restoreAll(items: List<KnowledgeCard>)

    /** 启动预热用；任何公共方法都会先惰性加载/迁移，所以这只是提前触发同一逻辑。 */
    suspend fun loadFromDisk()

    /**
     * 导出用：当前天记录清单的**明文 JSON**（磁盘形态与本方法无关）。
     * 没有可导出内容返回 null；密钥打不开当场抛
     * [com.meapet.mobile.security.KeyUnavailableException]。
     */
    suspend fun exportText(): String?

    /** 本店管理的数据在盘上是否处于密文形态（「密钥丢了还有密文」警示用，不看钥匙在不在）。 */
    fun hasCipherStoredData(): Boolean
}
