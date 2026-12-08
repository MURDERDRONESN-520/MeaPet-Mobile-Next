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

import kotlinx.serialization.Serializable

@Serializable
/**
 * 一次请求的上下文用量，按内容类型分段——聊天页输入框下方的用量横条据此着色。
 *
 * **两个口径（人裁 2026-11-26，Claude Code `/context` 同款）**：
 * - **总量**用 API 回传的真实 `usage.prompt_tokens`（[actual]）——这是这次请求实际装进窗口的
 *   输入 token，分母是模型窗口；provider 没给时回落本地估算（[system]+[messages]+[tools]+[injection]）。
 * - **分段**（system/messages/tools/injection）只能本地估算（provider 不给分桶），用于决定占比；
 *   画条时按 [scaled] 缩放到真实总量，使四段和与 [total] 相等。
 *
 * 关键认知：上下文占用 = **这次请求装了多少**（每次整包重发），不是会话累计 token；
 * 缓存 token 仍占窗口、不扣减；多轮工具调用取最近一次请求的 usage。
 */
data class ContextUsage(
    val system: Int = 0,
    val messages: Int = 0,
    val tools: Int = 0,
    val injection: Int = 0,
    val window: Int = 0,
    val threshold: Int = 0,
    /** 最近一次请求响应的真实 `usage.prompt_tokens`；null = provider 没给，回落本地估算。 */
    val actual: Int? = null,
) {
    /** 横条总量：真实 usage 优先，缺则本地四段和。 */
    val total: Int get() = actual?.coerceAtLeast(0) ?: (system + messages + tools + injection)

    /** 是否用真实值（UI 可据此标注"实测/估算"）。 */
    val isActual: Boolean get() = actual != null

    val ratio: Float get() = if (window > 0) total.toFloat() / window else 0f

    /**
     * 分段按占比缩放到 [total]：真实值在场时和=actual，否则原样。
     * 上游估算和可能为 0，此时按等分兜底，保证条能画满总占比且不崩。
     */
    val scaled: List<Int>
        get() {
            val raw = listOf(system, messages, tools, injection)
            val rawSum = raw.sum()
            if (actual == null || rawSum <= 0) return raw
            // 先按比例取整数，再把余量补给最大段，保证严格求和=actual
            val out = raw.map { (it.toLong() * actual / rawSum).toInt() }.toMutableList()
            var diff = actual - out.sum()
            val maxIdx = raw.indexOfMax()
            if (maxIdx >= 0) out[maxIdx] += diff
            return out
        }

    private fun List<Int>.indexOfMax(): Int {
        var idx = -1
        var max = Int.MIN_VALUE
        forEachIndexed { i, v -> if (v > max) { max = v; idx = i } }
        return idx
    }

    companion object {
        /**
         * 从请求构造结果分段统计。[apiMessages] 是 [ConversationManager.buildApiMessages] 的产物
         * （首条必为 system），[tailTokens] 是本轮注入单独算——它已按 TailMode 并入最后一条 user，
         * 从 apiMessages 里拆不出来，所以用原始的 tailContext 文本另算一遍，并从 messages 段扣除，
         * 避免同一段被计两次。[actualTokens] 是响应回传的真实 usage（可为 null）。
         */
        fun from(
            apiMessages: List<ChatMessage>,
            tailTokens: Int,
            window: Int,
            threshold: Int,
            actualTokens: Int? = null,
        ): ContextUsage {
            val first = apiMessages.firstOrNull()
            val system = if (first?.role == ChatRole.system) TokenEstimate.tokens(first.content) else 0
            val toolTokens = apiMessages.filter { it.isTool }.sumOf { TokenEstimate.tokens(it) }
            val rest = apiMessages.drop(1).filterNot { it.isTool }
            val messages = (rest.sumOf { TokenEstimate.tokens(it) } - tailTokens).coerceAtLeast(0)
            return ContextUsage(
                system = system,
                messages = messages,
                tools = toolTokens,
                injection = tailTokens,
                window = window,
                threshold = threshold,
                actual = actualTokens,
            )
        }
    }
}
