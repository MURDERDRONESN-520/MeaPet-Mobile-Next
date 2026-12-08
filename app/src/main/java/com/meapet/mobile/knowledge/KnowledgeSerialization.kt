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

import com.meapet.mobile.dataconv.DataConversion
import com.meapet.mobile.dataconv.DataFormatRegistry
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * 知识库条目的 JSON 编解码器（唯一一套交换格式）。
 *
 * 基于 kotlinx.serialization，任意 content（含引号、换行、emoji）无损 round-trip。
 * 独立于 Android 组件，可直接在 JVM 单元测试中验证。
 *
 * 2026-11-18 起 Room 形态也用这一份编码：库内 `events` 列存事件列表的 JSON，
 * 导出/导入对账走 [encode]/[decode]——交换格式只有一套才有意义。
 *
 * ## 单向版本链（data-forward-conversion-module）
 * 版本写在数据本身（信封 [KnowledgeEnvelope] 的 `dataVersion`）：v1 是裸的
 * `List<KnowledgeCard>` 数组、无自我描述（1.8.1 开发周期内的导出形状）；
 * v2 起文件自己说自己是几版。读侧走全 app 唯一入口 [DataConversion] 的链，
 * 旧形状升上来，比应用新的形状整包拒收。
 */
@Serializable
data class KnowledgeEnvelope(
    val dataVersion: Int = DataFormatRegistry.KNOWLEDGE,
    val cards: List<KnowledgeCard> = emptyList(),
)

object KnowledgeSerialization {

    /** v1：裸数组，无版本字段。 */
    const val LEGACY_VERSION = 1

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private val steps = listOf(
        // v1 的整个文件就是天记录数组；包进信封即可，没有别的语义要翻
        DataConversion.wrapIntoEnvelope("cards", to = DataFormatRegistry.KNOWLEDGE),
    )

    /** 序列化天记录列表为 JSON 文本（写侧只写当前版本的信封）。 */
    fun encode(cards: List<KnowledgeCard>): String =
        json.encodeToString(KnowledgeEnvelope.serializer(), KnowledgeEnvelope(cards = cards))

    /**
     * 从 JSON 文本反序列化：任意历史形状沿链升到当前再解。
     *
     * @throws Exception 文本不是合法的知识列表 JSON（含比应用新的版本）时抛出，由调用方决定如何处置
     */
    fun decode(text: String): List<KnowledgeCard> {
        val element = json.parseToJsonElement(text)
        val fromVersion = DataConversion.detectVersion(element, "知识库数据", LEGACY_VERSION)
        val upgraded = DataConversion.forward("知识库数据", steps, DataFormatRegistry.KNOWLEDGE, fromVersion, element)
        return json.decodeFromJsonElement(KnowledgeEnvelope.serializer(), upgraded).cards
    }

    /** 事件列表 → Room 行内的 `events` 列文本（事件不单独落盘，这是它进库的唯一形状）。 */
    fun encodeEvents(events: List<KnowledgeEvent>): String = json.encodeToString(events)

    /** Room 行内的 `events` 列文本 → 事件列表。 */
    fun decodeEvents(text: String): List<KnowledgeEvent> = json.decodeFromString(text)
}
