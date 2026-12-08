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

package com.meapet.mobile.chat

/**
 * 归档历史的翻阅粒度：**按轮次取页**，不按片取（人 2026-11-16 裁「翻阅粒度改成轮次对齐分页」）。
 *
 * 三个数照 DeepSeek Harness 的翻阅口径：一页**至少 50 条且含两个提问起点**，单次**上限 500**。
 * 太小则翻一页只够看两句话，用户连点十几下才够到上周的对话；太大则一次把整月灌进列表，
 * 先卡一下再滚。
 *
 * 要紧的其实是另一半：**切点只能落在提问起点**。边界若落在"提问"和"它的回答"之间，
 * 翻出来的那页会以一句没有上文的回答开头——用户看到的第一条就是没头没尾的半句。
 * 官方在上下文压缩上立的是同一条不变量（成对绝不拆开），这里只是把它用到翻阅上。
 */
object HistoryPager {

    const val MIN_PAGE = 50
    const val MIN_TURNS = 2
    const val MAX_PAGE = 500

    /** 一轮 = 一个提问起点到下一个起点之前。识屏旁白与工具回显都不算起点。 */
    fun isTurnStart(message: ChatMessage): Boolean = message.role == ChatRole.user

    /**
     * @param pool 尚未翻出的归档消息，**由旧到新**。
     * @return 这一页从池子最新一端取走多少条；池子空则 0。
     */
    fun pageSize(pool: List<ChatMessage>): Int {
        val size = pool.size
        if (size == 0) return 0
        val starts = pool.indices.filter { isTurnStart(pool[it]) }
        // 整池一个提问起点都没有（全是回答或旁白）：一次取光，怎么切都拆不散轮次
        if (starts.isEmpty()) return size

        // 从最新一轮往老扩，凑够两个下限就停 → 得到「满足下限的最小页」
        var lo = starts.first()
        var metFloors = false
        for (k in starts.indices.reversed()) {
            lo = starts[k]
            if (size - lo >= MIN_PAGE && starts.size - k >= MIN_TURNS) { metFloors = true; break }
        }
        // 超上限时往年轻侧收，但只在下限已经全满足的前提下收。贪心给出的已是最小合法窗口，
        // 再小就得破某个下限，所以这条真正在做的是给三个数排次序：
        // 破条数下限（48 条 vs 50 条，翻起来没差别）可以让；破「至少两轮」不能让，
        // 因为那正是「翻出来第一句是没头的一句」；两头都保不住就整页超上限翻过去。
        if (metFloors && size - lo > MAX_PAGE) {
            starts.lastOrNull { size - it <= MAX_PAGE }?.let { lo = it }
            while (starts.count { it >= lo } < MIN_TURNS) {
                lo = starts.lastOrNull { it < lo } ?: break
            }
        }
        // 池子最老一段可能是跨月切片留下的半轮（它的提问在更早的片里），
        // 只有整池翻空时才带上它——否则这几条谁都翻不到
        if (lo == starts.first()) lo = 0
        return size - lo
    }

    /** 取页：返回"这一页（由旧到新）"和"剩下的池子"，免得调用方各写一遍 takeLast/dropLast。 */
    fun takePage(pool: List<ChatMessage>): Page {
        val n = pageSize(pool)
        return Page(page = pool.takeLast(n), remaining = pool.dropLast(n))
    }

    data class Page(val page: List<ChatMessage>, val remaining: List<ChatMessage>)
}
