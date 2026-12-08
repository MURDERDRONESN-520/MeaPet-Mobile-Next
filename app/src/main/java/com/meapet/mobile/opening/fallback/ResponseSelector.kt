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

package com.meapet.mobile.opening.fallback

import androidx.annotation.ArrayRes
import com.meapet.mobile.opening.OpeningMaterial
import java.time.LocalDate
import kotlin.random.Random

/**
 * 兜底响应选择器（Valve Response Rules × BioWare/Dragon Age 的混合体）。
 *
 * 流程（对应提案「选择算法」六步）：
 * 1. [facts] 由调用侧构造（最具体节日 + phase + 星期 + 时段 + 季节）；
 * 2. 规则按 priority 升序遍历，`conditions.all { satisfiedBy }` 全满足的第一条胜出（DA「第一条可用」）；
 * 3. 组内筛掉冷却中 / onceOnly 已用 / 上一轮尾句（洗牌轮转：下一组首 ≠ 上组尾）；
 * 4. 全空则降级下一条规则；
 * 5. 末行兜底（priority=Int.MAX、无 conditions）永远非空；
 * 6. 同日重入直接返回 [PickState.lastLineId] 对应句（防人设漂移）。
 *
 * `@ArrayRes` 文案读取经 [linesOf] 注入——JVM 单测给假函数，App 侧接 Android Resources。
 * 加一句文案 = 在 string-array 末尾加一行，Kotlin 侧零改动（lineMeta 默认空）。
 */
class ResponseSelector(
    private val rules: List<ResponseRule>,
    private val store: FallbackPickStore,
    private val linesOf: (Int) -> List<String>,
    private val random: Random = Random.Default,
    private val todayProvider: () -> LocalDate = { LocalDate.now() },
) {

    /** 提案签名：material 必传（SubstantiveInputEmpty 条件依赖它）。 */
    fun pick(facts: CalendarFacts, date: LocalDate, material: OpeningMaterial): String {
        val today = todayProvider()
        val state = store.load()

        // 6. 同日重入：直接返回上次那句（即便 facts/material 不同也不换——当日锁定）
        if (state.isPickedToday(today) && state.lastLineId >= 0) {
            return lineAt(state.lastLineId, state.lastRes) ?: fallbackLine()
        }

        // 2~4. 按 priority 升序取第一条可用规则
        val ordered = rules.sortedBy { it.priority }
        for (rule in ordered) {
            if (!rule.conditions.all { it.satisfiedBy(facts, material) }) continue
            val lines = linesOf(rule.group.linesRes)
            if (lines.isEmpty()) continue

            // 3. 筛选可用下标：冷却 / onceOnly / 上一轮尾句
            var candidates = lines.indices.filter { idx ->
                !state.inCooldown(idx, today) && idx !in state.onceUsed
            }
            if (candidates.size > 1 && state.lastLineId in candidates) {
                candidates = candidates.filter { it != state.lastLineId }
            }
            if (candidates.isEmpty()) continue

            // 5. 加权抽取（默认等概率；weight 仅在 lineMeta 显式给出时生效）
            val picked = weightedPick(candidates, rule)
            val text = lines[picked]

            // 6. 写回 store（cooldown/onceOnly 取 lineMeta，默认 7 天 / 非一次性）
            val meta = rule.lineMeta.getOrNull(picked)
            val newCooldowns = state.cooldowns.toMutableMap()
            newCooldowns[picked] = today.plusDays((meta?.cooldownDays ?: 7).toLong()).toString()
            val newOnce = if (meta?.onceOnly == true) state.onceUsed + picked else state.onceUsed
            store.save(
                state.copy(
                    pickedDate = date.toString(),
                    lastLineId = picked,
                    lastRes = rule.group.linesRes,
                    onceUsed = newOnce,
                    cooldowns = newCooldowns,
                )
            )
            return text
        }

        // 末行兜底：规则表全不可用时的最后防线（DA 硬规矩）
        return fallbackLine()
    }

    private fun weightedPick(candidates: List<Int>, rule: ResponseRule): Int {
        val weights = candidates.map { idx -> (rule.lineMeta.getOrNull(idx)?.weight ?: 1).coerceAtLeast(1) }
        val total = weights.sum()
        if (total == candidates.size) return candidates[random.nextInt(candidates.size)] // 等概率快路径
        var roll = random.nextInt(total)
        for (i in candidates.indices) {
            roll -= weights[i]
            if (roll < 0) return candidates[i]
        }
        return candidates.last()
    }

    /** 末行兜底：优先取通用池，再退到任意非空池，最后硬编码一句——保证永不弹空。 */
    private fun fallbackLine(): String {
        val generic = rules.firstOrNull { it.priority == Int.MAX_VALUE }?.group?.linesRes
        if (generic != null) {
            val lines = linesOf(generic)
            if (lines.isNotEmpty()) return lines[random.nextInt(lines.size)]
        }
        for (rule in rules.sortedBy { it.priority }) {
            val lines = linesOf(rule.group.linesRes)
            if (lines.isNotEmpty()) return lines[random.nextInt(lines.size)]
        }
        return "新的一天喵，今天也请多关照。"
    }

    /** 按资源 id 找行（同日锁定路径用）；[resId] 为 -1 时全表找。 */
    private fun lineAt(index: Int, resId: Int): String? {
        if (resId >= 0) return linesOf(resId).getOrNull(index)
        return rules.firstNotNullOfOrNull { linesOf(it.group.linesRes).getOrNull(index) }
    }
}

/** 条件求值：facts + material 双输入。 */
private fun ResponseCondition.satisfiedBy(facts: CalendarFacts, material: OpeningMaterial): Boolean =
    when (this) {
        is ResponseCondition.Festival ->
            facts.festivalId == id && facts.phase == phase
        is ResponseCondition.Weekday -> facts.weekday in days
        is ResponseCondition.Period -> facts.period in periods
        is ResponseCondition.SubstantiveInputEmpty ->
            // 除 DateTimeSource（label="日期时间"）外全空
            material.sections.all { section ->
                section.all { it.label == "日期时间" }
            }
    }
