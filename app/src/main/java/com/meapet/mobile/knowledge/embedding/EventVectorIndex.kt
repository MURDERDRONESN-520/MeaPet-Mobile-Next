package com.meapet.mobile.knowledge.embedding

/**
 * 事件向量索引——dense 腿的查存面。按**事件 id** 键存（检索单位是事件，v3），
 * 值恒为 L2 归一化向量（点积即 cosine）。Room 实现在 db 侧（[com.meapet.mobile.db.RoomEventVectorIndex]），
 * 接口住这里让 [com.meapet.mobile.knowledge.LocalEmbeddingPath] 不感知存储形状。
 */
interface EventVectorIndex {

    /** 当前索引的向量维度。与查询向量不一致的行一律不进快照（换模型旧向量不冒充新语义）。 */
    val dim: Int

    /**
     * 全量快照（eventId → 向量）。实现方允许缓存：写侧增量维护、读侧不重复拉表。
     * 无窗检索一次查询要扫全库候选，逐条查表是不必要的慢。
     */
    suspend fun snapshot(): Map<String, FloatArray>

    /** 批量写入（重嵌与回填共用）。同 id 覆盖。 */
    suspend fun upsert(entries: List<Pair<String, FloatArray>>)

    /** 批量删除（回填剪孤儿：内容已不在库里的事件）。 */
    suspend fun remove(eventIds: List<String>)

    /** 整表清空（data-category-clear：知识库归零时派生向量一并归零）。 */
    suspend fun clearAll()
}
