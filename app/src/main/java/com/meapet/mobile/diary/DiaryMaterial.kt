package com.meapet.mobile.diary

import java.time.LocalDate

/**
 * 一条素材对话行。`fromUser`/`injected` 是给生成请求看的最小结构提示
 * （桌宠视角里主人说的话、与"应用替用户塞进来的屏上内容"是两类素材）；
 * 原文照抄不做改写，忠实取证。
 */
data class DiaryChatEntry(
    val timestamp: Long,
    val fromUser: Boolean,
    val injected: Boolean,
    val content: String,
)

/**
 * 一天的素材（生成请求的输入）。两路都空 ⇒ 这一天无事——
 * 上层据此走预制的「今日无事」，不发起生成请求。
 */
data class DiaryMaterial(
    val date: LocalDate,
    val chat: List<DiaryChatEntry> = emptyList(),
    val memories: List<String> = emptyList(),
) {
    val isEmpty: Boolean get() = chat.isEmpty() && memories.isEmpty()
}
