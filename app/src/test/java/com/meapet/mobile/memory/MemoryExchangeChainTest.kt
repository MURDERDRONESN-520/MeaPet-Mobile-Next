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

package com.meapet.mobile.memory

import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/**
 * 记忆交换格式的单向版本链（data-forward-conversion-module）。
 *
 * 反证行「历史包导入」的 memory 部分：1.8.0 野外包里的裸数组要原样读得回来；
 * 写侧出去的必须是带 `dataVersion` 的信封；比应用新的整包拒收。
 */
class MemoryExchangeChainTest {

    private val legacyV1 = """[{"id":"old-1","content":"1.8.0 时代的记忆","type":"FACTUAL","importance":0.5}]"""

    @Test
    fun legacyBareArrayUpgradesThroughTheChain() {
        val items = MemorySerialization.decode(legacyV1)
        assertEquals(1, items.size)
        assertEquals("1.8.0 时代的记忆", items.first().content, "旧形状要读得出内容，不是升完就空")
        assertEquals(MemoryType.FACTUAL, items.first().type)
    }

    @Test
    fun encodeWritesEnvelopeWithDataVersion() {
        val text = MemorySerialization.encode(emptyList())
        assertTrue(text.contains("\"dataVersion\":2"), "写侧只写信封：$text")
        assertTrue(text.contains("\"items\""))
    }

    @Test
    fun envelopeRoundTrips() {
        val items = listOf(MemoryItem(id = "m1", content = "内容{\"}"), MemoryItem(id = "m2", content = "喵"))
        assertEquals(items, MemorySerialization.decode(MemorySerialization.encode(items)))
    }

    @Test
    fun tooNewEnvelopeIsRejectedWhole() {
        assertFailsWith<com.meapet.mobile.dataconv.FormatTooNewException> {
            MemorySerialization.decode("""{"dataVersion":9,"items":[]}""")
        }
    }

    @Test
    fun envelopeWithoutVersionFieldIsNotGuessed() {
        assertFailsWith<Exception> {
            MemorySerialization.decode("""{"items":[]}""")
        }
    }
}
