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

import com.meapet.mobile.dataconv.DataFormatRegistry
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** 记事本交换信封（备份包内 `files/notes` 的形状）。 */
@Serializable
data class NoteEnvelope(
    val dataVersion: Int = DataFormatRegistry.NOTES,
    val items: List<NoteItem> = emptyList(),
)

/** 记事本 JSON 编解码：任意 content（引号/换行/emoji）无损 round-trip。 */
object NoteSerialization {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    fun encode(items: List<NoteItem>): String =
        json.encodeToString(NoteEnvelope.serializer(), NoteEnvelope(items = items))

    /** @throws Exception 文本不是合法记事数据时抛出，由调用方决定处置。 */
    fun decode(text: String): List<NoteItem> {
        val env = json.decodeFromString<NoteEnvelope>(text)
        require(env.dataVersion == DataFormatRegistry.NOTES) {
            "不支持的记事数据版本：${env.dataVersion}"
        }
        return env.items
    }
}
