/*
 * Copyright (c) 2026 FlexiAtom
 * Copyright (c) 2026 白喵喵喵喵
 *
 * SPDX-License-Identifier: MIT
 *
 * Permission is hereby granted, free of charge, to any person obtaining a copy
 * of this software and associated documentation files (the "Software"), to deal
 * in the Software without restriction, including without limitation the rights
 * to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
 * copies of the Software, and to permit persons to whom the Software is
 * furnished to do so, subject to the following conditions:
 *
 * The above copyright notice and this permission notice shall be included in all
 * copies or substantial portions of the Software.
 *
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
 * IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
 * FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
 * AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
 * LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
 * OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
 * SOFTWARE.
*/

package com.meapet.mobile.memory

import com.meapet.mobile.dataconv.DataConversion
import com.meapet.mobile.dataconv.DataFormatRegistry
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * 记忆条目的 JSON 编解码器。
 *
 * 基于 kotlinx.serialization，保证任意 content（含引号、花括号、换行、emoji 等）
 * 均可无损 round-trip。独立于 Android 组件，可直接在 JVM 单元测试中验证。
 *
 * 2026-11-18 起 Room 形态也用这一份编码做导出/导入对账（[com.meapet.mobile.db.RoomMemoryStore]），
 * 所以由 internal 放开为 public——JSON 在迁移后退位为交换格式，交换格式只有一套才有意义。
 *
 * ## 单向版本链（data-forward-conversion-module）
 * 版本写在数据本身（信封 [MemoryEnvelope] 的 `dataVersion`）：v1 是裸的
 * `List<MemoryItem>` 数组、无自我描述（1.8.0 出端时的形状，野外包真实存在）；
 * v2 起文件自己说自己是几版。读侧走全 app 唯一入口 [DataConversion] 的链，
 * 旧形状升上来，比应用新的形状整包拒收。
 */
@Serializable
data class MemoryEnvelope(
    val dataVersion: Int = DataFormatRegistry.MEMORY,
    val items: List<MemoryItem> = emptyList(),
)

object MemorySerialization {

    /** v1：裸数组，无版本字段。 */
    const val LEGACY_VERSION = 1

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private val steps = listOf(
        // v1 的整个文件就是条目数组；包进信封即可，没有别的语义要翻
        DataConversion.wrapIntoEnvelope("items", to = DataFormatRegistry.MEMORY),
    )

    /** 序列化为 JSON 文本（写侧只写当前版本的信封）。 */
    fun encode(items: List<MemoryItem>): String =
        json.encodeToString(MemoryEnvelope.serializer(), MemoryEnvelope(items = items))

    /**
     * 从 JSON 文本反序列化：任意历史形状沿链升到当前再解。
     *
     * @throws Exception 文本不是合法的记忆 JSON（含比应用新的版本）时抛出，由调用方决定如何处置
     */
    fun decode(text: String): List<MemoryItem> {
        val element = json.parseToJsonElement(text)
        val fromVersion = DataConversion.detectVersion(element, "记忆数据", LEGACY_VERSION)
        val upgraded = DataConversion.forward("记忆数据", steps, DataFormatRegistry.MEMORY, fromVersion, element)
        return json.decodeFromJsonElement(MemoryEnvelope.serializer(), upgraded).items
    }
}
