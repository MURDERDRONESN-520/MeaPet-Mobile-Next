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
