package com.meapet.mobile.knowledge.embedding

/**
 * 文本 → 向量的最小契约。抽出接口不为抽象而抽象：[com.meapet.mobile.knowledge.LocalEmbeddingPath]
 * 在 JVM 单测里要换假实现（真引擎绑 ONNX 与盘上模型文件，单测里没法"就绪"）。
 */
interface TextEmbedder {

    /** 模型在位且可用。不可用不是错误，是档位——DLC 默认不装。 */
    val ready: Boolean

    /**
     * 一段文本 → L2 归一化向量。未就绪 / 失败返回 null，绝不抛。
     * instruct 前缀（查询带、被存不带）是调用方的措辞责任，这里只管"这段文本的向量"。
     */
    fun embed(text: String): FloatArray?
}
