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

package com.meapet.mobile.settings

import android.content.Context
import com.meapet.mobile.knowledge.DiarySearchHistory

/**
 * 搜索历史的持久化载体（diary-recent-search）：独立 SharedPreferences 小文件，
 * 只存 query 词（经 [DiarySearchHistory] 编解码），不碰设置大键、不落搜索结果。
 *
 * 选 SharedPreferences 而非 DataStore/SettingsManager 的理由：搜索历史是搜索页自己的小状态，
 * 与 AI 配置/凭证无关；同步 load 让 Composable 进页即可读出气泡，无需等 DataStore 快照预热。
 */
class DiarySearchHistoryStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun load(): List<String> = DiarySearchHistory.decode(prefs.getString(KEY_HISTORY, null))

    fun save(items: List<String>) {
        prefs.edit().putString(KEY_HISTORY, DiarySearchHistory.encode(items)).apply()
    }

    /** 备份导出用：返回编码原文（null=从未搜过）。 */
    fun exportRaw(): String? = prefs.getString(KEY_HISTORY, null)

    /** 备份导入用：整值回灌（null=清成从未搜过）；返回旧值供撤销。 */
    fun importRaw(raw: String?): String? {
        val before = prefs.getString(KEY_HISTORY, null)
        prefs.edit().apply { if (raw == null) remove(KEY_HISTORY) else putString(KEY_HISTORY, raw) }.apply()
        return before
    }

    private companion object {
        const val PREFS_NAME = "diary_search_history"
        const val KEY_HISTORY = "queries"
    }
}
