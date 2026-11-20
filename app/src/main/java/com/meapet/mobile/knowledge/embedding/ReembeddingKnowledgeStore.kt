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
 * - `discard` → 软删不动向量：检索面按候选事件 id 查向量，废卡事件永远不再是候选，
 *   孤儿无害（表注释同口径），下次回填时剪除；
 * - `remove` → 物理删同口径：事件 id 随行消失、永远不再是候选，孤儿等回填剪除；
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
