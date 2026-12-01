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
