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

package com.meapet.mobile.diary

import java.time.LocalDate

/**
 * 一条素材对话行。`fromUser` 是给生成请求看的最小结构提示（主人亲口与桌宠的话是两类）；
 * 原文照抄不做改写，忠实取证。识屏注入的原始文本不在这里——④改判（2026-11-20）后
 * 素材只收模型当场对屏的回复，它本就是一条普通 assistant 消息。
 */
data class DiaryChatEntry(
    val timestamp: Long,
    val fromUser: Boolean,
    val content: String,
)

/**
 * 一天的素材（生成请求的输入）。三路全空 ⇒ 这一天无事——
 * 上层据此走预制的「今日无事」，不发起生成请求。
 */
data class DiaryMaterial(
    val date: LocalDate,
    val chat: List<DiaryChatEntry> = emptyList(),
    val memories: List<String> = emptyList(),
    val utterances: List<PetUtterance> = emptyList(),
) {
    val isEmpty: Boolean get() = chat.isEmpty() && memories.isEmpty() && utterances.isEmpty()
}
