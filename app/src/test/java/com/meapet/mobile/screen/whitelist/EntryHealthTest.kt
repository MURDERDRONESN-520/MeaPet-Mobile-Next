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

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [EntryHealth] 失效检测单测——钉死「连续 N 屏零命中/乱码即判失效、退回灰带」的状态机
 * 与「失效保持、不因偶发命中自动翻回」（裁单 47：改版即退、直到重新取证/重启）。
 */
class EntryHealthTest {

    private fun garble(n: Int) = "\uFFFD".repeat(n)

    @Test
    fun consecutiveZeroHits_disableAfterN() {
        val h = EntryHealth()
        val k = "com.example#form"
        assertFalse(h.isDisabled(k))
        h.recordOutcome(k, hit = 0, text = "正常字")  // 1
        h.recordOutcome(k, hit = 0, text = "正常字")  // 2
        assertFalse("未达 N 不应失效", h.isDisabled(k))
        h.recordOutcome(k, hit = 0, text = "正常字")  // 3 → disable
        assertTrue(h.isDisabled(k))
    }

    @Test
    fun aHitInBetween_resetsStreak() {
        val h = EntryHealth()
        val k = "com.example#form"
        h.recordOutcome(k, hit = 0, text = "")
        h.recordOutcome(k, hit = 0, text = "")
        h.recordOutcome(k, hit = 5, text = "有效内容") // 命中 → 清零连续计数
        h.recordOutcome(k, hit = 0, text = "")          // 从头再计 1
        h.recordOutcome(k, hit = 0, text = "")          // 2
        assertFalse("中间命中过，不应凑满连续 N", h.isDisabled(k))
    }

    @Test
    fun disabled_staysDisabled_evenAfterHit() {
        val h = EntryHealth()
        val k = "com.example#form"
        repeat(EntryHealth.CONSECUTIVE_MISS_TO_DISABLE) { h.recordOutcome(k, hit = 0, text = "") }
        assertTrue(h.isDisabled(k))
        // 偶发命中只清连续计数，不撤销失效（失效保持到重启/显式 reset）
        h.recordOutcome(k, hit = 9, text = "有效")
        assertTrue("失效应保持，不因一次命中自动翻回", h.isDisabled(k))
    }

    @Test
    fun garbledText_countsAsMiss_independentlyOfHit() {
        val h = EntryHealth()
        val k = "com.example#form"
        // 每屏都命中≥1（不会因 hit==0 触发），但文本乱码 → 各计一次 miss
        repeat(EntryHealth.CONSECUTIVE_MISS_TO_DISABLE) { h.recordOutcome(k, hit = 3, text = garble(10)) }
        assertTrue("乱码超阈应计入 miss 并最终失效", h.isDisabled(k))
    }

    @Test
    fun reset_clearsAll() {
        val h = EntryHealth()
        repeat(EntryHealth.CONSECUTIVE_MISS_TO_DISABLE) { h.recordOutcome("k", hit = 0, text = "") }
        assertTrue(h.isDisabled("k"))
        h.reset()
        assertFalse(h.isDisabled("k"))
    }

    @Test
    fun garbleThresholds() {
        assertFalse(EntryHealth.garbled("干净文本无替换字符"))
        // 7 个 U+FFFD 藏在长文本里：未达数量阈(8)、占比也 < 0.1 → 不判乱码
        assertFalse("数量与占比都未达阈", EntryHealth.garbled("字".repeat(100) + garble(7)))
        // 8 个 → 达数量阈即判乱码（占比即便很低也算）
        assertTrue(EntryHealth.garbled("字".repeat(200) + garble(8)))
        // 短文本里 2 个 → 占比 0.5 ≥ 0.1 → 判乱码（走占比这一路）
        assertTrue(EntryHealth.garbled("aa" + garble(2)))
        assertEquals(0f, EntryHealth.replacementRatio(""), 0f)
        assertEquals(0.5f, EntryHealth.replacementRatio("a\uFFFD"), 0.001f)
    }
}
