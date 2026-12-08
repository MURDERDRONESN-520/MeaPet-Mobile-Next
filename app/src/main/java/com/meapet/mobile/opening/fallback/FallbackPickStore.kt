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

import java.time.LocalDate

/**
 * 兜底选句的持久化（当日锁定 + 冷却 + onceOnly 已用集）。
 *
 * 形状仿 RunGuard 的注入式：装配侧接 SettingsManager 的字符串键 `opening_fallback_pick`，
 * 单测给内存 fake。存储是**应用态运行进度**，不进备份白名单（与 opening_last_date 同口径）。
 *
 * 序列化格式（单行，管道分隔，不用 JSON——省一个依赖且格式简单）：
 * ```
 * pickedDate|lastLineId|lastRes|onceUsed(a,b,c)|cooldowns(idx:endDate,idx:endDate)
 * ```
 * 空串 = 从没选过。
 */
interface FallbackPickStore {
    fun load(): PickState
    fun save(state: PickState)

    /** 内存实现（单测 / 无 DataStore 环境）。 */
    class InMemory : FallbackPickStore {
        private var state: PickState = PickState()
        override fun load(): PickState = state
        override fun save(newState: PickState) { state = newState }
    }
}

/** 持久化状态。下标指 string-array 里的元素位置。 */
data class PickState(
    val pickedDate: String = "",
    val lastLineId: Int = -1,
    /** 上次用的组资源 id（-1 = 无）：同日重入时据此精确定位句子。 */
    val lastRes: Int = -1,
    val onceUsed: Set<Int> = emptySet(),
    /** 行下标 → 冷却截止日期（ISO）。 */
    val cooldowns: Map<Int, String> = emptyMap(),
) {
    fun isPickedToday(date: LocalDate): Boolean = pickedDate == date.toString()

    /** 该行是否在冷却中（截止日 > 今天）。 */
    fun inCooldown(index: Int, today: LocalDate): Boolean {
        val until = cooldowns[index] ?: return false
        return runCatching { LocalDate.parse(until).isAfter(today) }.getOrDefault(false)
    }
}

/** 纯函数序列化/反序列化（供 SettingsManager 接入与单测）。 */
internal object PickStateCodec {
    fun encode(state: PickState): String = buildString {
        append(state.pickedDate).append('|')
        append(state.lastLineId).append('|')
        append(state.lastRes).append('|')
        append(state.onceUsed.sorted().joinToString(","))
        append('|')
        append(
            state.cooldowns.entries.sortedBy { it.key }.joinToString(",") { "${it.key}:${it.value}" }
        )
    }

    fun decode(raw: String): PickState {
        if (raw.isBlank()) return PickState()
        val parts = raw.split('|')
        if (parts.size < 5) return PickState()
        val date = parts[0]
        val last = parts[1].toIntOrNull() ?: -1
        val lastRes = parts[2].toIntOrNull() ?: -1
        val once = parts[3].split(',').mapNotNull { it.toIntOrNull() }.toSet()
        val cool = parts[4].split(',').mapNotNull { part ->
            val kv = part.split(':')
            if (kv.size == 2) kv[0].toIntOrNull()?.let { idx -> idx to kv[1] } else null
        }.toMap()
        return PickState(date, last, lastRes, once, cool)
    }
}
