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

import com.meapet.mobile.screen.ScreenNodeSignal
import com.meapet.mobile.screen.ScreenText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [WhitelistMatch] 纯函数单测——钉死白名单命中判据（resource-id 集合 ∩ + content-desc 前缀）
 * 与多形态取最优的口径。全不触达 Android 运行时，可在纯 JVM 里跑。
 */
class WhitelistMatchTest {

    private fun sig(ids: Set<String>, descs: List<String> = emptyList()) =
        ScreenNodeSignal(texts = listOf(ScreenText("x", 0, 0)), resourceIds = ids, descriptions = descs)

    private fun entry(
        matchIds: Set<String> = emptySet(),
        prefixes: Set<String> = emptySet(),
        minHit: Int = 1,
        formKey: String? = null,
    ) = WhitelistEntry(
        pkg = "com.example",
        formKey = formKey,
        matchIds = matchIds,
        matchDescPrefixes = prefixes,
        minHit = minHit,
    )

    @Test
    fun normalizeId_stripsPkgAndIdPrefix() {
        assertEquals("comment_title", WhitelistMatch.normalizeId("tv.danmaku.bili:id/comment_title"))
        assertEquals("bare", WhitelistMatch.normalizeId("id/bare"))
        assertEquals("nopal", WhitelistMatch.normalizeId("nopal"))
        assertNull(WhitelistMatch.normalizeId(null))
        assertNull(WhitelistMatch.normalizeId("   "))
    }

    @Test
    fun hitCount_countsIdIntersectionPlusDescPrefixMatches() {
        val e = entry(matchIds = setOf("a", "b", "c"), prefixes = setOf("弹幕", "回复"))
        val signal = sig(ids = setOf("a", "c", "z"), descs = listOf("弹幕一条", "普通文本", "回复：ok"))
        // id 命中 a,c = 2；desc 前缀命中「弹幕一条」「回复：ok」= 2 → 合计 4
        assertEquals(4, WhitelistMatch.hitCount(signal, e))
    }

    @Test
    fun pick_requiresMinHitAndChoosesHighest() {
        val weak = entry(prefixes = setOf("弹幕"), minHit = 1, formKey = "weak")
        val strong = entry(matchIds = setOf("a", "c"), minHit = 2, formKey = "strong")
        val signal = sig(ids = setOf("a", "c"), descs = listOf("弹幕x"))
        // weak hit=1（≥minHit1）；strong hit=2（≥minHit2）→ 取最高的 strong
        val picked = WhitelistMatch.pick(signal, listOf(weak, strong))
        assertEquals("strong", picked?.formKey)
    }

    @Test
    fun pick_returnsNull_whenNothingMeetsMinHit() {
        val e = entry(matchIds = setOf("a"), minHit = 3)
        val signal = sig(ids = setOf("a")) // hit=1 < 3
        assertNull(WhitelistMatch.pick(signal, listOf(e)))
    }

    @Test
    fun emptyCriterionEntry_isNotMatchWorthy_neverPicked() {
        // 判据全空（取证前的占位条目）不参与命中，避免永远 0 命中被误降。
        val placeholder = entry()
        assertTrue(!WhitelistMatch.isMatchWorthy(placeholder))
        assertNull(WhitelistMatch.pick(sig(ids = setOf("anything")), listOf(placeholder)))
    }
}
