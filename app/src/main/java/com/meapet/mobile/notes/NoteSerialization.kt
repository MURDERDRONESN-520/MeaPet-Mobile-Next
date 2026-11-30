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
