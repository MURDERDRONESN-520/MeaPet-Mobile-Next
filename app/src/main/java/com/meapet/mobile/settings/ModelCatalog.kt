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

package com.meapet.mobile.settings

import android.content.Context
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * 内置供应商预设 + 模型 catalog（对齐 dsh 的 pi-ai 内置 catalog）。
 *
 * dsh 的"添加模型提供商"从内置预设选（每个预设自带 baseUrl/协议/模型目录），
 * "自定义 API 端点"才手填；模型预填也按 provider 分组（同一 model id 在不同 provider
 * 下数据不同）。这正是 dsh 页面能预填 "Gemma 3 12B IT / 131072 / 16384" 的来源。
 *
 * 数据：assets/model_catalog/providers.json，42 个 provider 预设（见 tools/gen-model-catalog.py）。
 */
class ModelCatalog(context: Context) {
    @Serializable
    data class Entry(
        val id: String,
        val name: String,
        val context: Int? = null,
        val output: Int? = null,
        val input: List<String> = emptyList(),
        /** 模型是否思考（dsh reasoning）。 */
        val reasoning: Boolean = false,
        /** 档位名→发送值；null=未声明（继承/不思考），空串值=发送时等于档位名。 */
        val efforts: Map<String, String>? = null,
        /** model 级 compat（pi-ai/DSH 语义：思考格式是模型能力，同 provider 下可不同）。 */
        val compat: ProviderCompat? = null,
    )

    @Serializable
    data class Preset(
        val id: String,
        val name: String,
        val baseUrl: String = "",
        val protocols: List<String> = emptyList(),
        /** pi-ai 固化 compat（有限字段：supportsDeveloperRole/supportsReasoningEffort/maxTokensField/thinkingFormat）。 */
        val compat: ProviderCompat? = null,
        val models: List<Entry> = emptyList(),
    )

    private val presets: List<Preset>
    private val byProvider: Map<String, Map<String, Entry>>
    private val byIdAny: Map<String, Entry>

    init {
        val json = Json { ignoreUnknownKeys = true }
        val raw = context.assets.open("model_catalog/providers.json").bufferedReader().use { it.readText() }
        presets = json.decodeFromString<List<Preset>>(raw)
        byProvider = presets.associate { p -> p.id to p.models.associateBy { it.id } }
        byIdAny = presets.asSequence().flatMap { it.models }.associateBy { it.id }
    }

    /** 所有内置供应商预设（供"添加供应商"选择）。 */
    fun presets(): List<Preset> = presets

    fun preset(id: String): Preset? = presets.firstOrNull { it.id == id }

    /** 按 provider + model id 查内置元数据；未收录返回 null（端点披露优先，catalog 补缺）。 */
    fun lookup(providerId: String, modelId: String): Entry? = byProvider[providerId]?.get(modelId)

    /** 跨 provider 按 id 查（当前 provider 未收录时的回退）。 */
    fun lookup(modelId: String): Entry? = byIdAny[modelId]
}
