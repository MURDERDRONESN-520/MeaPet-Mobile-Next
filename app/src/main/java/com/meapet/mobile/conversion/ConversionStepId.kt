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
 * 转换步骤标识——静态表里的每个"转换程序"的 ID。
 *
 * 步骤的**执行体**不在这里（总线不重写执行器）：这里只登记"这一步是什么"，
 * 由执行层（LegacyMigration 扩展后）按 ID 找到对应执行器。
 */
enum class ConversionStepId {
    /** chat/memory：旧 JSON 裸数组(dv1) → Room 库（各库 ensureMigrated）。 */
    CHAT_FILE_TO_ROOM,
    MEMORY_FILE_TO_ROOM,

    /** chat/memory/knowledge：dv1 裸数组 → dv2 信封（DataConversion.forward / wrapIntoEnvelope）。 */
    CHAT_ENVELOPE_V2,
    MEMORY_ENVELOPE_V2,
    KNOWLEDGE_ENVELOPE_V2,

    /** 知识库从无到有（v1.7.x/v1.8.0 无知识库）。 */
    KNOWLEDGE_CREATE,

    /** Room schema：knowledge 5→6、chat 1→6（Room Migration，观测登记）。 */
    KNOWLEDGE_SCHEMA_5_6,
    CHAT_SCHEMA_1_6,

    /** 1.7.x→1.8.0 的 TTS 旧残留清理 + 开关重置（LegacyMigration.steps，顺序：清理→清理→开关）。 */
    TTS_MODEL_CLEANUP,
    TTS_NATIVE_LIB_CLEANUP,
    TTS_SWITCH_RESET,

    /** 记忆系统废止：旧记忆按 createdAt 日期转日记（跨库迁移步）。 */
    MEMORY_TO_DIARY,

    /** DLC 装载轴退役（dlc-as-plain-import）：三条改名开关的在用值从旧名搬进新名。 */
    DLC_SWITCH_RENAME,

    /** 导入路径：按类别集合处理凭证/notes/avatar 等类别有无（不是升级步，导入专用）。 */
    IMPORT_CATEGORY_GATE,
    ;

    companion object {
        /** TTS 三步 → LegacyMigration.steps 的 id；非 TTS 步返回 null。 */
        fun legacyStepIdOf(step: ConversionStepId): String? = when (step) {
            TTS_MODEL_CLEANUP -> "tts-model-cleanup"
            TTS_NATIVE_LIB_CLEANUP -> "tts-native-lib-cleanup"
            TTS_SWITCH_RESET -> "tts-switch-reset"
            DLC_SWITCH_RENAME -> "dlc-switch-rename"
            else -> null
        }
    }
}
