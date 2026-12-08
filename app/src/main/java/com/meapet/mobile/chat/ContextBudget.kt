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

import kotlin.math.max
import kotlin.math.min

/**
 * 上下文阈值怎么从"模型窗口 W"和"预留输出 O"算出来——本仓唯一的一处。
 *
 * 公式照 DeepSeek Harness（`compaction-basic/src/config.ts:172-197`）：
 * ```
 * threshold = floor( min(W × 0.8,  W − O − headroom) )
 * ```
 * 两个上界各有各的理由：前者是"别把窗口塞满"（留余量给 KV 与折返），
 * 后者是"给本轮输出留够地方"。取小者，所以窗口越大越受 0.8 那条约束，
 * 窗口越小越受 O 与 headroom 挤压。
 *
 * headroom 没照抄官方的 65536——那是百万 token 窗口上的常数，
 * 在手机上会把 32k 的窗口直接压成负数。这里按窗口比例取，并留一个绝对下限。
 *
 * **装不下时报错，不悄悄放弃下限**（官方同口径：`config.ts:172-190` 是配置加载当场失败）。
 * 一个静默缩到 0 的预算，症状是"它突然什么都不记得了"，没人会往设置上想。
 */
object ContextBudget {

    /** 阈值占窗口的比例（官方 `thresholdRatio`，默认 0.8）。 */
    const val THRESHOLD_RATIO = 0.8f

    /** 余量占窗口的比例；本仓按窗口比例取而不是官方那个绝对常数。 */
    private const val HEADROOM_RATIO = 0.1f
    private const val MIN_HEADROOM = 512

    /** 低于这个数就没法带任何有意义的内容了，判非法而不是硬算。 */
    private const val MIN_USABLE_TOKENS = 1024

    sealed interface Verdict {
        data class Ok(val thresholdTokens: Int) : Verdict
        data class Rejected(val reason: Reason) : Verdict
    }

    enum class Reason { TooSmallForOutputReserve, WindowUnset }

    fun thresholdTokens(contextWindowTokens: Int, outputReserveTokens: Int): Verdict {
        if (contextWindowTokens <= 0) return Verdict.Rejected(Reason.WindowUnset)
        val headroom = max(MIN_HEADROOM, (contextWindowTokens * HEADROOM_RATIO).toInt())
        val byRatio = (contextWindowTokens * THRESHOLD_RATIO).toInt()
        val byReserve = contextWindowTokens - outputReserveTokens - headroom
        val threshold = min(byRatio, byReserve)
        if (threshold < MIN_USABLE_TOKENS) return Verdict.Rejected(Reason.TooSmallForOutputReserve)
        return Verdict.Ok(threshold)
    }

    /**
     * 设置项的校验：返回 null = 可接受，否则返回要展示的拒绝理由。
     * 校验放在写入侧而不是读取侧——读的时候静默夹一个值，人看到的和生效的就不是一回事。
     */
    fun validate(contextWindowTokens: Int, outputReserveTokens: Int): Reason? =
        (thresholdTokens(contextWindowTokens, outputReserveTokens) as? Verdict.Rejected)?.reason
}
