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

/**
 * 进度源实现：SharedPreferences 单一文件存已完成步骤。
 * 替代散落的各库 meta.migrated / 自建 MEMORY_TO_DIARY_MIGRATED 标记。
 */
class ConversionProgressStore(context: Context) : ConversionProgress {
    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    override suspend fun isDone(step: ConversionStepId): Boolean =
        prefs.getStringSet(KEY_DONE, emptySet())?.contains(step.name) == true

    override suspend fun markDone(step: ConversionStepId) {
        val current = prefs.getStringSet(KEY_DONE, emptySet()).orEmpty().toMutableSet()
        current += step.name
        prefs.edit().putStringSet(KEY_DONE, current).apply()
    }

    override suspend fun clear() {
        prefs.edit().remove(KEY_DONE).apply()
    }

    override suspend fun resetStep(step: ConversionStepId) {
        val current = prefs.getStringSet(KEY_DONE, emptySet()).orEmpty().toMutableSet()
        current -= step.name
        prefs.edit().putStringSet(KEY_DONE, current).apply()
    }

    private companion object {
        const val PREFS_NAME = "meapet_conversion_progress"
        const val KEY_DONE = "done_steps"
    }
}
