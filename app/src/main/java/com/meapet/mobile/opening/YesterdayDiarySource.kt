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

import com.meapet.mobile.knowledge.KnowledgeStore
import java.time.LocalDate
import java.time.ZoneId

/**
 * 昨天的回归源（日记，人裁 2026-12-01「昨天的回归由日记承接」）。
 *
 * 读 `date == 昨天` 的日记卡：摘要打底，正文带上但不全文照抄——开场白要的是「昨天发生了什么」
 * 的一句话印象，不是把日记重播一遍。
 *
 * 时序前提（人裁 2026-12-02）：日记先生成落库、开场白后生成，所以触发链上这条读得到
 * 本轮刚落库的那张卡；日记关闭或补记失败时这里为空，属于「素材变薄」而不是失败。
 */
class YesterdayDiarySource(
    private val store: KnowledgeStore,
    /** 正文截断上限：给模型看头一段就够，长正文进素材只推高 token 与偏题风险。 */
    private val contentLimit: Int = 400,
) : OpeningContextSource {

    override val id: String = ID

    override suspend fun contribute(date: LocalDate, zone: ZoneId): List<OpeningSnippet> {
        val yesterday = date.minusDays(1).toString()
        return store.all()
            .filter { it.date == yesterday }
            .sortedBy { it.date }
            .map { card ->
                val summary = card.summary.trim().ifBlank { card.content.trim().take(contentLimit) }
                OpeningSnippet(LABEL, "$yesterday：$summary")
            }
    }

    companion object {
        const val ID = "yesterday-diary"
        const val LABEL = "昨天的日记"
    }
}
