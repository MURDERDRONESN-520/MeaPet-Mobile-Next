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

package com.meapet.mobile.diary

import java.io.File
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * 出口话落痕的钉子：时间窗半开口径与聊天/记忆两路一致、空白不收、7 天滚动保留、
 * 重启（新实例）能从盘上读回来——气泡说完就散，这里不留痕就永远找不回。
 */
class PetUtteranceLogTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val now = TimeUnit.DAYS.toMillis(20_000)

    @Test
    fun betweenTakesHalfOpenWindowSortedByTime() = runTest {
        val log = PetUtteranceLog(tmp.newFolder())
        log.add("早的诗", now = now - 3_600_000)
        log.add("午的诗", now = now - 1_800_000)
        log.add("此刻的诗", now = now)

        // [from, to) 与聊天/记忆两路同口径：to 上的那条归下一天，不串日
        val got = log.between(now - 3_600_000, now)

        assertEquals(listOf("早的诗", "午的诗"), got.map { it.text })
    }

    @Test
    fun blankTextIsNotCollected() = runTest {
        val log = PetUtteranceLog(tmp.newFolder())
        log.add("   ", now = now)

        assertTrue(log.between(Long.MIN_VALUE, Long.MAX_VALUE).isEmpty())
        assertNull(log.earliestTs())
    }

    @Test
    fun sevenDayRollingRetentionDropsOlderLines() = runTest {
        val log = PetUtteranceLog(tmp.newFolder())
        log.add("八天前的", now = now - TimeUnit.DAYS.toMillis(8))
        log.add("六天前的", now = now - TimeUnit.DAYS.toMillis(6))
        // 第二次 add 触发 prune：以新 now 为锚，滚出窗口的旧话被裁
        log.add("今天的", now = now)

        val got = log.between(Long.MIN_VALUE, Long.MAX_VALUE)
        assertEquals(listOf("六天前的", "今天的"), got.map { it.text })
        assertEquals(now - TimeUnit.DAYS.toMillis(6), log.earliestTs())
    }

    @Test
    fun earliestTsProbesEarliestLine() = runTest {
        val log = PetUtteranceLog(tmp.newFolder())
        log.add("后来的", now = now)
        log.add("更早的", now = now - 5_000)

        assertEquals(now - 5_000, log.earliestTs())
    }

    @Test
    fun restartReloadsFromDisk() = runTest {
        val dir = tmp.newFolder()
        val first = PetUtteranceLog(dir)
        first.add("留下痕的诗", now = now)
        first.add("也被留下的", now = now + 1)

        val second = PetUtteranceLog(File(dir.path))
        val got = second.between(now - 1, now + 2)

        assertEquals(listOf("留下痕的诗", "也被留下的"), got.map { it.text })
    }
}
