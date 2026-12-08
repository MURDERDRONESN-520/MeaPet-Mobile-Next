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

package com.meapet.mobile.notes

/**
 * 记事本存储契约（notes-todo）。写侧单入口 [write]，读侧多套检索。
 *
 * - 写：**带 [NoteItem.id] = 更新已有（必须存在），不带 = 新建**；不做内容匹配。
 * - 读：关键词、时间范围、分类、语义（语义在第二轮接，这里先留接口位置）。
 */
interface NoteStore {

    /** 单入口写入：新建或按 id 更新。@return 落库后的 note（新建时 id 已生成）。 */
    suspend fun write(note: NoteItem): NoteItem

    /** 按 id 读（不存在返回 null）。 */
    suspend fun get(id: String): NoteItem?

    /** 全部（列表/日历用），按 createdAt 升序。 */
    suspend fun all(): List<NoteItem>

    /** 删除。 */
    suspend fun delete(id: String)

    /**
     * 数据管理用（data-category-clear）：清空全部记事。@return 实际删掉的条数。
     * 与 [replaceWith] 的导入替换不同——这里不留回滚份，清完即终点。
     */
    suspend fun clearAll(): Int

    /** 关键词检索（吃纯文本，不绑 KnowledgeCard——复用日记检索的前提）。 */
    suspend fun search(query: String): List<NoteItem>

    /** 时间范围检索（createdAt 或 remindAt 落在 [from, to] 的）。 */
    suspend fun inRange(from: Long, to: Long): List<NoteItem>

    /** 分类检索。 */
    suspend fun byCategory(category: String): List<NoteItem>

    /** 备份导出：现算当前版本明文 JSON；无可导内容返回 null。 */
    suspend fun exportText(): String?

    /**
     * 备份导入：**先校验后替换**，解不动返回 null 且一个字节不动；
     * 解得出则整体替换并返回替换前的那份，供 [restoreAll] 回滚。
     */
    suspend fun replaceWith(text: String): List<NoteItem>?

    /** 回滚：把 [replaceWith] 交还原样装回。 */
    suspend fun restoreAll(items: List<NoteItem>)
}
