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

package com.meapet.mobile.conversion

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 总线拼装单测：tag→查表→挨个执行→进度跳过。 */
class ConversionBusTest {
    private class FakeProgress : ConversionProgress {
        val done = mutableSetOf<ConversionStepId>()
        override suspend fun isDone(step: ConversionStepId) = step in done
        override suspend fun markDone(step: ConversionStepId) { done += step }
        override suspend fun clear() { done.clear() }
        override suspend fun resetStep(step: ConversionStepId) { done -= step }
    }

    @Test
    fun `按表执行_进度跳过_中断续传`() = runTest {
        val progress = FakeProgress()
        val executed = mutableListOf<ConversionStepId>()
        val bus = ConversionBus(executor = { step, _ -> executed += step; true }, progress = progress)

        // 第一次：跑 1.8.3 的两步（记忆转日记 + DLC 开关改名）
        assertEquals(2, bus.run(ConversionTag.V1_8_3))
        assertEquals(
            listOf(ConversionStepId.MEMORY_TO_DIARY, ConversionStepId.DLC_SWITCH_RENAME),
            executed,
        )

        // 第二次：进度已记 → 跳过
        assertEquals(0, bus.run(ConversionTag.V1_8_3))
        assertEquals(2, executed.size)

        // 中断续传：清掉进度后重跑
        progress.clear()
        assertEquals(2, bus.run(ConversionTag.V1_8_3))
        assertEquals(4, executed.size)
    }

    @Test
    fun `执行失败外抛_不记进度`() = runTest {
        val progress = FakeProgress()
        val boom = IllegalStateException("boom")
        val bus = ConversionBus(executor = { _, _ -> throw boom }, progress = progress)
        try {
            bus.run(ConversionTag.V1_8_3)
            assertTrue("失败应外抛", false)
        } catch (e: IllegalStateException) {
            assertEquals("boom", e.message)
        }
        assertTrue("失败步不应记进度", progress.done.isEmpty())
    }

    @Test
    fun `CURRENT无步骤_不执行`() = runTest {
        val executed = mutableListOf<ConversionStepId>()
        val bus = ConversionBus(executor = { step, _ -> executed += step; true }, progress = FakeProgress())
        assertEquals(0, bus.run(ConversionTag.CURRENT))
        assertTrue(executed.isEmpty())
    }
}
