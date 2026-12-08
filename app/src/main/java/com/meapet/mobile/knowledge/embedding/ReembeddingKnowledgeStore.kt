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

package com.meapet.mobile.knowledge.embedding

import com.meapet.mobile.knowledge.KnowledgeCard
import com.meapet.mobile.knowledge.KnowledgeStore

/**
 * 知识库写路的**重嵌挂点**（D5 硬要求的运行时形态）：包装 [upstream]，写方法完成后
 * 把受影响的事件**异步**交给 [EmbeddingIndexer]——调用侧拿到的返回值语义与直接用
 * upstream 完全一致（saveForDate 的旧记录、replaceWith 的回滚份），重嵌不进返回路径。
 *
 * 覆盖矩阵：
 * - `save` / `saveForDate` → 重嵌该卡的事件；
 * - `restoreAll` → 回滚装回了什么就重嵌什么；
 * - `replaceWith` → 导入整库，交全量回填（剪孤儿 + 补缺失）；
 * - `touchEventHit` → 只动命中埋点，内容没变，不重嵌。
 *
 * 模型未装载时 submit 是空操作（[TextEmbedder.ready] 门），零开销直通。
 */
class ReembeddingKnowledgeStore(
    private val upstream: KnowledgeStore,
    private val indexer: EmbeddingIndexer,
) : KnowledgeStore by upstream {

    override suspend fun save(card: KnowledgeCard) {
        upstream.save(card)
        indexer.submitCard(card)
    }

    override suspend fun saveForDate(card: KnowledgeCard): KnowledgeCard? {
        val previous = upstream.saveForDate(card)
        indexer.submitCard(card)
        return previous
    }

    override suspend fun replaceWith(text: String): List<KnowledgeCard>? {
        val previous = upstream.replaceWith(text) ?: return null
        indexer.submitCards(upstream.all())
        return previous
    }

    override suspend fun restoreAll(items: List<KnowledgeCard>) {
        upstream.restoreAll(items)
        indexer.submitCards(items)
    }
}
