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

import android.content.Context
import com.meapet.mobile.legacy.LegacyMigration
import com.meapet.mobile.settings.SettingsManager
import com.meapet.mobile.tts.model.TtsModelManager

/**
 * 执行层适配器（Android 侧）：把 [ConversionStepId] 分派到现有执行器。
 *
 * 总线不重写执行逻辑——这里只做"按 ID 找到执行器并调用"。
 */
class ConversionExecutorImpl(
    private val context: Context,
    private val settingsManager: SettingsManager,
    private val ttsModelManager: TtsModelManager,
    private val migrateMemoryToDiary: suspend () -> Int,
    /** 导入包里的旧记忆文本 → 日记（走同一迁移器的 migrateFrom 路径）。 */
    private val migrateImportedMemory: suspend (String) -> Int = { 0 },
) : ConversionExecutor {

    override suspend fun execute(step: ConversionStepId, context: ConversionContext): Boolean = when (step) {
        // TTS 三步与 DLC 改名一步：LegacyMigration 扩展后按 id 执行
        ConversionStepId.TTS_MODEL_CLEANUP,
        ConversionStepId.TTS_NATIVE_LIB_CLEANUP,
        ConversionStepId.TTS_SWITCH_RESET,
        ConversionStepId.DLC_SWITCH_RENAME -> {
            val id = ConversionStepId.legacyStepIdOf(step)
                ?: return false
            LegacyMigration.executeById(id, settingsManager, ttsModelManager)
        }

        // 记忆系统废止：跨库迁移到日记。导入路径带包内文本时走 migrateFrom，覆盖升级走本机库。
        ConversionStepId.MEMORY_TO_DIARY -> {
            if (context.importedMemoryText != null) migrateImportedMemory(context.importedMemoryText!!)
            else migrateMemoryToDiary()
            true
        }

        // 以下由现有 store 在 loadFromDisk / 首访 / 开库时自动保障（ensureMigrated /
        // DataConversion.forward / Room Migration），总线只登记观测，不重复执行。
        ConversionStepId.CHAT_FILE_TO_ROOM,
        ConversionStepId.MEMORY_FILE_TO_ROOM,
        ConversionStepId.CHAT_ENVELOPE_V2,
        ConversionStepId.MEMORY_ENVELOPE_V2,
        ConversionStepId.KNOWLEDGE_ENVELOPE_V2,
        ConversionStepId.KNOWLEDGE_CREATE,
        ConversionStepId.KNOWLEDGE_SCHEMA_5_6,
        ConversionStepId.CHAT_SCHEMA_1_6,
        ConversionStepId.IMPORT_CATEGORY_GATE -> true
    }
}
