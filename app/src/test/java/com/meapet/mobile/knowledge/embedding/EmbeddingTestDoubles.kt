package com.meapet.mobile.knowledge.embedding

/**
 * 嵌入线 JVM 测试共用替身：TextEmbedder 与 EventVectorIndex 的手写假体。
 * 真引擎绑 ONNX 与盘上模型，JVM 测试只验证契约形状，不碰原生库。
 */

/** 记录调用文本的假嵌入器：`result` 为 null 时模拟"还没算出来/失败"。 */
class FakeTextEmbedder(
    ready: Boolean = true,
    var result: FloatArray? = null,
) : TextEmbedder {
    override val ready: Boolean = ready
    val calls = mutableListOf<String>()
    override fun embed(text: String): FloatArray? {
        calls += text
        return result
    }
}

/** 内存版向量索引：测试直接往 [map] 里摆向量，dim 自报（可与实际摆的向量维数不一致，供错配分支用）。 */
class FakeEventVectorIndex(override val dim: Int = 1) : EventVectorIndex {
    val map = LinkedHashMap<String, FloatArray>()
    override suspend fun snapshot(): Map<String, FloatArray> = map.toMap()
    override suspend fun upsert(entries: List<Pair<String, FloatArray>>) {
        entries.forEach { (id, vec) -> map[id] = vec }
    }

    override suspend fun remove(eventIds: List<String>) {
        eventIds.forEach { map.remove(it) }
    }

    override suspend fun clearAll() {
        map.clear()
    }
}
