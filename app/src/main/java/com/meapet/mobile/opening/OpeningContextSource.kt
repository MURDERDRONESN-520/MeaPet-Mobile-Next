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

package com.meapet.mobile.opening

import java.time.LocalDate
import java.time.ZoneId

/**
 * 开场白的一类上下文输入（daily-opening-story，人裁 2026-12-02「注册式多源：谁注册就把什么作为
 * LLM 输入，源数量任意多」）。
 *
 * 实现侧的约定：
 * - 只**读**自己那份数据，不改任何状态、不弹窗、不写日志以外的副作用；
 * - 允许抛异常或超时——[OpeningSourceRegistry] 会把单源失败折叠成空分组，不拖垮整批素材；
 * - 返回的 [OpeningSnippet] 文本会进生成提示词的素材区，第三方内容（RSS 标题）由生成侧的
 *   素材隔离标记包住，不指望源自己消毒。
 */
interface OpeningContextSource {
    /** 注册标识（排查用，也是分组名来源之一）。 */
    val id: String

    /** 这一类源对 [date] 这天的贡献；没有内容就返回空表（空表不是失败）。 */
    suspend fun contribute(date: LocalDate, zone: ZoneId): List<OpeningSnippet>
}

/**
 * 一条素材片段。[label] 是给人和模型看的来源名（「今天的待办」「昨天的日记」…），
 * Registry 按它分组，让提示词里的素材有结构而不是一坨。
 */
data class OpeningSnippet(
    val label: String,
    val text: String,
)

/** 一天聚合好的素材（生成请求的输入）。 */
data class OpeningMaterial(
    val date: LocalDate,
    /** 按注册顺序分组的片段；组内为空表示该源这轮没贡献（失败或本就无内容）。 */
    val sections: List<List<OpeningSnippet>>,
) {
    val isEmpty: Boolean get() = sections.all { it.isEmpty() }
}
