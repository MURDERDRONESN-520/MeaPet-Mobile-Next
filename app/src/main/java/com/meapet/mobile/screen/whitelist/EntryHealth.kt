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

package com.meapet.mobile.screen.whitelist

/**
 * 白名单条目健康度（片 3）——把「条目改版失效」这件事做成**进程内存**里的连续 miss 计数，
 * 命中判据（裁单 47）：**命中率＝0 或 乱码率超阈** ⇒ 计一次 miss；**连续 N 屏 miss ⇒ 该条目判失效、
 * 自动退回灰带通用路径**（不弹窗、不新增用户面）。判据复活只清连续计数，**不自动撤销已判失效**——
 * 裁单 47 口径是「改版即退、直到重新取证/重启」，失效保持到进程重启（内存态自然清零）或显式 [reset]。
 *
 * 用**进程内存**而非落盘：失效检测是关于「这段运行期这个 App 是不是改版了」的运行时判定，
 * 重启清零即可（改版当期失去特化收益本就是一次性代价），与灰带「默认可读」自洽。
 *
 * 纯核（[replacementRatio]/[garbled]）与状态转换分离，便于 JVM 单测。状态本身非线程安全——
 * 但 [recordOutcome]/[isDisabled] 只在识屏读取路径串行调用（两条触发通路各自在单协程里跑一次读），
 * 无并发累加需求；如后续引入并发触发，再上锁。
 */
class EntryHealth {

    private val misses = HashMap<String, Int>()
    private val disabled = HashSet<String>()

    /** 条目当前是否判失效（失效即当没有这条预置物 → 走灰带）。 */
    fun isDisabled(key: String): Boolean = key in disabled

    /**
     * 记一次读取结果。**只有「读到了但这屏判据没命中或文本乱码」才算 miss**——
     * 取帧失败/熄屏/非本条目场景应由调用方**不调**本方法（miss 计数不掺入失败噪声）。
     * @param hit 该条目这屏的判据命中数（[WhitelistMatch.hitCount]）。
     * @param text 本轮文本通道输出（乱码判据看它）。
     */
    fun recordOutcome(key: String, hit: Int, text: String) {
        val miss = hit == 0 || garbled(text)
        if (miss) {
            val n = (misses[key] ?: 0) + 1
            misses[key] = n
            if (n >= CONSECUTIVE_MISS_TO_DISABLE) {
                if (disabled.add(key)) {
                    // 降档不无痕——留一条可读日志由调用方打；这里只置状态。
                    misses.remove(key)
                }
            }
        } else {
            // 命中且不乱码：清连续计数（"连续"语义），但**不自动撤销已判失效**——
            // 裁单 47 是"改版即退、直到重新取证"，失效保持到进程重启（内存态自然清零）或显式 reset。
            misses.remove(key)
        }
    }

    /** 复位全部健康态（进程内；测试与后续「重新取证」钩子可用）。 */
    fun reset() {
        misses.clear()
        disabled.clear()
    }

    companion object {
        /** 失效下限 N＝连续 3 屏（AI 读法，与裁单 46-b「三次」同构，待用户验收）。 */
        const val CONSECUTIVE_MISS_TO_DISABLE = 3

        /** 乱码第二判据阈值（AI 实现口径，待用户验收）。 */
        const val GARBLE_MIN_COUNT = 8
        const val GARBLE_MIN_RATIO = 0.1f

        /** 文本里 U+FFFD（替换字符，＝设备侧丢字的信号）占比。空文本 0。 */
        fun replacementRatio(text: String): Float {
            if (text.isEmpty()) return 0f
            var bad = 0
            for (ch in text) if (ch == '\uFFFD') bad++
            return bad.toFloat() / text.length
        }

        /**
         * 乱码判定：替换字符数 ≥ [GARBLE_MIN_COUNT] **或** 占比 ≥ [GARBLE_MIN_RATIO]。
         * 命中≠可信（正证 17：DeepSeek 公式行 35 个 U+FFFD 而其余 15 节点零替换字符）。
         */
        fun garbled(text: String): Boolean {
            var bad = 0
            for (ch in text) if (ch == '\uFFFD') bad++
            if (bad == 0) return false
            return bad >= GARBLE_MIN_COUNT ||
                (text.isNotEmpty() && bad.toFloat() / text.length >= GARBLE_MIN_RATIO)
        }
    }
}
