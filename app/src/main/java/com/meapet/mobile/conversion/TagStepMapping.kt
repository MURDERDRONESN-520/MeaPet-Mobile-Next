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

/**
 * tag → 转换步骤列表的**静态映射表**（独立模块，可单独测试）。
 *
 * 表从各 tag 的源码实证提取，顺序即依赖顺序（不用运行时拓扑排序）。
 * 程序：判断当前 tag → 查本表得列表 → 交执行层挨个跑。
 */
object TagStepMapping {

    /** 从 [tag] 到当前的转换步骤（按执行顺序）。 */
    fun stepsFrom(tag: ConversionTag): List<ConversionStepId> = when (tag) {
        ConversionTag.V1_7_2 -> listOf(
            ConversionStepId.CHAT_FILE_TO_ROOM,
            ConversionStepId.MEMORY_FILE_TO_ROOM,
            ConversionStepId.CHAT_ENVELOPE_V2,
            ConversionStepId.MEMORY_ENVELOPE_V2,
            ConversionStepId.KNOWLEDGE_CREATE,
            ConversionStepId.KNOWLEDGE_SCHEMA_5_6,
            ConversionStepId.CHAT_SCHEMA_1_6,
            ConversionStepId.TTS_MODEL_CLEANUP,
            ConversionStepId.TTS_NATIVE_LIB_CLEANUP,
            ConversionStepId.TTS_SWITCH_RESET,
            ConversionStepId.MEMORY_TO_DIARY,
        )
        ConversionTag.V1_8_0 -> listOf(
            ConversionStepId.CHAT_FILE_TO_ROOM,
            ConversionStepId.MEMORY_FILE_TO_ROOM,
            ConversionStepId.CHAT_ENVELOPE_V2,
            ConversionStepId.MEMORY_ENVELOPE_V2,
            ConversionStepId.KNOWLEDGE_CREATE,
            ConversionStepId.KNOWLEDGE_SCHEMA_5_6,
            ConversionStepId.CHAT_SCHEMA_1_6,
            ConversionStepId.TTS_MODEL_CLEANUP,
            ConversionStepId.TTS_NATIVE_LIB_CLEANUP,
            ConversionStepId.TTS_SWITCH_RESET,
            ConversionStepId.MEMORY_TO_DIARY,
        )
        ConversionTag.V1_8_1 -> listOf(
            ConversionStepId.KNOWLEDGE_SCHEMA_5_6,
            ConversionStepId.CHAT_SCHEMA_1_6,
            ConversionStepId.MEMORY_TO_DIARY,
            // DLC 装载开关引入版本实证（git tag 逐档 grep）：1.8.1 有 dlc_embedding_enabled，
            // 1.8.2 起再加 dlc_asr_enabled / dlc_translation_enabled。搬家步按 tag 全挂 ——
            // 缺席的键在 migrate 里是「旧名不在即跳过」，无副作用；挂漏了某档，那档用户
            // 拨过的值读不到新名、直接落默认值（等于升级后档位被静默改掉）。
            ConversionStepId.DLC_SWITCH_RENAME,
        )
        ConversionTag.V1_8_2 -> listOf(
            ConversionStepId.CHAT_SCHEMA_1_6,
            ConversionStepId.MEMORY_TO_DIARY,
            ConversionStepId.DLC_SWITCH_RENAME,
        )
        ConversionTag.V1_8_3 -> listOf(
            ConversionStepId.MEMORY_TO_DIARY,
            ConversionStepId.DLC_SWITCH_RENAME,
        )
        // 这三条已发布版本此前不在 ConversionTag 表上，fromVersionCode 反查为 null（见该处补登记注释）：
        // 它们到当前的转换动作只有 DLC 开关改名——记忆迁完与 Room schema 迁移都已在各自版本闭合。
        ConversionTag.V1_8_4 -> listOf(ConversionStepId.DLC_SWITCH_RENAME)
        ConversionTag.V1_9_0 -> listOf(ConversionStepId.DLC_SWITCH_RENAME)
        ConversionTag.V1_10_0 -> listOf(ConversionStepId.DLC_SWITCH_RENAME)
        ConversionTag.CURRENT -> emptyList()
    }
}
