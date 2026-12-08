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

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 独立模块单测：tag 判断 + tag→step 静态表。 */
class TagStepMappingTest {

    @Test
    fun `versionCode判断tag_表外拒绝`() {
        assertEquals(ConversionTag.V1_7_2, TagResolver.fromVersionCode(13))
        assertEquals(ConversionTag.V1_8_0, TagResolver.fromVersionCode(15))
        assertEquals(ConversionTag.V1_8_1, TagResolver.fromVersionCode(18))
        assertEquals(ConversionTag.V1_8_2, TagResolver.fromVersionCode(19))
        assertEquals(ConversionTag.V1_8_3, TagResolver.fromVersionCode(20))
        assertNull(TagResolver.fromVersionCode(999))
        // CURRENT 是目标态标识(versionCode 与 1.8.3 相同)，不参与反查——否则已升级用户重跑迁移
        assertEquals(ConversionTag.V1_8_3, TagResolver.fromVersionCode(20))
    }

    @Test
    fun `导入源签名判断tag`() {
        // llz 1.9.0 带 compaction → 按 1.8.0 形状
        assertEquals(ConversionTag.V1_8_0, TagResolver.fromImportSignature("1.9.0-abc", setOf("compaction"), mapOf("chat" to 1)))
        // 我方旧包：无 appVersion + schema=1
        assertEquals(ConversionTag.V1_8_0, TagResolver.fromImportSignature("", setOf("chat"), mapOf("chat" to 1)))
        // 我方 1.8.1+：schema=2
        assertEquals(ConversionTag.V1_8_1, TagResolver.fromImportSignature("", setOf("chat"), mapOf("chat" to 2)))
        // 认不得 → 不猜
        assertNull(TagResolver.fromImportSignature("", emptySet(), emptyMap()))
    }

    @Test
    fun `静态表每tag给出步骤_顺序符合实证依赖`() {
        val old = TagStepMapping.stepsFrom(ConversionTag.V1_8_0)
        assertTrue(old.isNotEmpty())
        // 入库在信封化之前
        assertTrue(old.indexOf(ConversionStepId.CHAT_FILE_TO_ROOM) < old.indexOf(ConversionStepId.CHAT_ENVELOPE_V2))
        // TTS 三步顺序：清理→清理→开关
        assertTrue(old.indexOf(ConversionStepId.TTS_MODEL_CLEANUP) < old.indexOf(ConversionStepId.TTS_SWITCH_RESET))
        assertTrue(old.indexOf(ConversionStepId.TTS_NATIVE_LIB_CLEANUP) < old.indexOf(ConversionStepId.TTS_SWITCH_RESET))
        // 记忆转日记在最后
        assertEquals(ConversionStepId.MEMORY_TO_DIARY, old.last())

        // 1.8.1 只需 schema 步 + 记忆转日记
        assertEquals(
            listOf(ConversionStepId.KNOWLEDGE_SCHEMA_5_6, ConversionStepId.CHAT_SCHEMA_1_6, ConversionStepId.MEMORY_TO_DIARY),
            TagStepMapping.stepsFrom(ConversionTag.V1_8_1)
        )
        assertEquals(listOf(ConversionStepId.MEMORY_TO_DIARY), TagStepMapping.stepsFrom(ConversionTag.V1_8_3))
        assertTrue(TagStepMapping.stepsFrom(ConversionTag.CURRENT).isEmpty())
    }
}
