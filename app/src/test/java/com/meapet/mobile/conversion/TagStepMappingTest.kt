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
import org.junit.Assert.assertFalse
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
        // CURRENT 是目标态标识，不参与反查——否则已升级用户重跑迁移
        assertEquals(ConversionTag.V1_8_3, TagResolver.fromVersionCode(20))
        // 2026-12-14 补登记的三条已发布版本（versionCode 取各 tag 的 build.gradle.kts 实证）。
        // 补登记前它们反查为 null，按「表外不猜」它们的升级什么都不跑。
        assertEquals(ConversionTag.V1_8_4, TagResolver.fromVersionCode(21))
        assertEquals(ConversionTag.V1_9_0, TagResolver.fromVersionCode(22))
        assertEquals(ConversionTag.V1_10_0, TagResolver.fromVersionCode(23))
    }

    /**
     * DLC 开关改名必须覆盖**每一个可能存着旧名档位**的 tag。
     *
     * 挂漏某档会怎样：那档的用户 DataStore 里存着 `dlc_asr_enabled` 等旧名、拨过的值却读不到新名，
     * 新名查无记录即落默认值 —— 升级后功能档位被静默改掉（正是 dlc-as-plain-import 要消除的做法）。
     *
     * 旧名的引入版本取 git tag 逐档 grep 实证：`dlc_embedding_enabled` / `dlc_local_screen_enabled`
     * 自 v1.8.1；`dlc_asr_enabled` / `dlc_translation_enabled` 自 v1.8.2；v1.8.0 及更早零条。
     * 所以 V1_8_1 起每一档都要挂，V1_7_2 / V1_8_0 不挂（它们及其之前不可能写过旧名）。
     */
    @Test
    fun `DLC开关改名覆盖每个可能存旧名的tag`() {
        val mayHoldLegacyNames = listOf(
            ConversionTag.V1_8_1, ConversionTag.V1_8_2, ConversionTag.V1_8_3,
            ConversionTag.V1_8_4, ConversionTag.V1_9_0, ConversionTag.V1_10_0,
        )
        for (tag in mayHoldLegacyNames) {
            assertTrue(
                "${tag.versionName} 的升级链缺 DLC_SWITCH_RENAME——那档用户在用的档位会被默认值覆盖",
                TagStepMapping.stepsFrom(tag).contains(ConversionStepId.DLC_SWITCH_RENAME),
            )
        }
        // 更早的 tag 没有这些键，搬家对它们没有对象
        assertFalse(TagStepMapping.stepsFrom(ConversionTag.V1_7_2).contains(ConversionStepId.DLC_SWITCH_RENAME))
        assertFalse(TagStepMapping.stepsFrom(ConversionTag.V1_8_0).contains(ConversionStepId.DLC_SWITCH_RENAME))
        assertTrue(TagStepMapping.stepsFrom(ConversionTag.CURRENT).isEmpty())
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

        // 1.8.1 只需 schema 步 + 记忆转日记 + DLC 开关改名（见 DLC改名覆盖格）
        assertEquals(
            listOf(
                ConversionStepId.KNOWLEDGE_SCHEMA_5_6,
                ConversionStepId.CHAT_SCHEMA_1_6,
                ConversionStepId.MEMORY_TO_DIARY,
                ConversionStepId.DLC_SWITCH_RENAME,
            ),
            TagStepMapping.stepsFrom(ConversionTag.V1_8_1)
        )
        assertEquals(
            listOf(ConversionStepId.MEMORY_TO_DIARY, ConversionStepId.DLC_SWITCH_RENAME),
            TagStepMapping.stepsFrom(ConversionTag.V1_8_3)
        )
        assertTrue(TagStepMapping.stepsFrom(ConversionTag.CURRENT).isEmpty())
    }
}
