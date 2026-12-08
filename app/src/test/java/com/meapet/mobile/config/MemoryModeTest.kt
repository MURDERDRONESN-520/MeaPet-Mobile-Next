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

package com.meapet.mobile.config

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 三档必要性论证后的模式语义（2026-11-25 人裁，收敛自 llz 四档）。 */
class MemoryModeTest {

    @Test
    fun `三档各自行为独立`() {
        assertTrue(MemoryMode.AUTO.usesTools)
        assertFalse(MemoryMode.READONLY.usesTools)
        assertFalse(MemoryMode.OFF.usesTools)

        assertTrue(MemoryMode.AUTO.injectsReadonly)
        assertTrue(MemoryMode.READONLY.injectsReadonly)
        assertFalse(MemoryMode.OFF.injectsReadonly)
    }

    @Test
    fun `宽容解析兼容旧四档名`() {
        assertEquals(MemoryMode.AUTO, MemoryMode.parse("AUTO"))
        assertEquals(MemoryMode.AUTO, MemoryMode.parse("tools")) // 旧 TOOLS 与 AUTO 行为相同
        assertEquals(MemoryMode.READONLY, MemoryMode.parse("TEXT")) // 旧 TEXT = 只读
        assertEquals(MemoryMode.READONLY, MemoryMode.parse("readonly"))
        assertEquals(MemoryMode.OFF, MemoryMode.parse("off"))
        assertEquals(MemoryMode.AUTO, MemoryMode.parse("garbage")) // 脏值退化默认
        assertEquals(MemoryMode.AUTO, MemoryMode.parse(null))
    }

    @Test
    fun `老布尔开关迁移`() {
        assertEquals(MemoryMode.AUTO, MemoryMode.fromLegacyEnabled(true))
        assertEquals(MemoryMode.OFF, MemoryMode.fromLegacyEnabled(false))
    }
}
