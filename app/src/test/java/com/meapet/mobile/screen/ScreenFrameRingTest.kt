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

package com.meapet.mobile.screen

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

/** 内存环形留存：只留最近 N 张、旧→新顺序、超容量淘汰最旧。 */
class ScreenFrameRingTest {

    private fun frame(pkg: String, at: Long) =
        ScreenFrameRing.Frame(pkg, at, byteArrayOf(at.toByte()), 1, 1)

    @Test
    fun keepsOnlyLastFive() {
        val ring = ScreenFrameRing()
        repeat(8) { ring.push(frame("p$it", it.toLong())) }

        assertEquals(5, ring.size())
        assertEquals(
            listOf(3L, 4L, 5L, 6L, 7L),
            ring.snapshot().map { it.capturedAt },
        )
    }

    @Test
    fun snapshotIsOldestToNewest() {
        val ring = ScreenFrameRing()
        ring.push(frame("a", 1))
        ring.push(frame("b", 2))

        assertEquals(listOf("a", "b"), ring.snapshot().map { it.packageName })
    }

    @Test
    fun clearEmptiesTheRing() {
        val ring = ScreenFrameRing()
        ring.push(frame("a", 1))
        ring.clear()

        assertEquals(0, ring.size())
    }

    @Test
    fun keepsJpegBytesIntact() {
        val ring = ScreenFrameRing()
        val payload = byteArrayOf(1, 2, 3)
        ring.push(ScreenFrameRing.Frame("a", 1, payload, 10, 20))

        assertArrayEquals(payload, ring.snapshot().single().jpeg)
    }
}
