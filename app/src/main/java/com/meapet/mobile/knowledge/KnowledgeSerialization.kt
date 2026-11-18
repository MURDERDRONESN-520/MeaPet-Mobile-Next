package com.meapet.mobile.knowledge

import kotlinx.serialization.json.Json

/**
 * 知识库条目的 JSON 编解码器（唯一一套交换格式）。
 *
 * 基于 kotlinx.serialization，任意 content（含引号、换行、emoji）无损 round-trip。
 * 独立于 Android 组件，可直接在 JVM 单元测试中验证。
 *
 * 2026-11-18 起 Room 形态也用这一份编码：库内 `events` 列存事件列表的 JSON，
 * 导出/导入对账走 [encode]/[decode]——交换格式只有一套才有意义。
 */
object KnowledgeSerialization {

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    /** 序列化天记录列表为 JSON 文本。 */
    fun encode(cards: List<KnowledgeCard>): String = json.encodeToString(cards)

    /**
     * 从 JSON 文本反序列化天记录列表。
     *
     * @throws Exception 文本不是合法的知识列表 JSON 时抛出，由调用方决定如何处置
     */
    fun decode(text: String): List<KnowledgeCard> = json.decodeFromString(text)

    /** 事件列表 → Room 行内的 `events` 列文本（事件不单独落盘，这是它进库的唯一形状）。 */
    fun encodeEvents(events: List<KnowledgeEvent>): String = json.encodeToString(events)

    /** Room 行内的 `events` 列文本 → 事件列表。 */
    fun decodeEvents(text: String): List<KnowledgeEvent> = json.decodeFromString(text)
}
