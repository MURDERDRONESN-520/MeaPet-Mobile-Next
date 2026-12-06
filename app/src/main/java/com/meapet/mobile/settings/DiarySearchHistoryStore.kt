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

    private companion object {
        const val PREFS_NAME = "diary_search_history"
        const val KEY_HISTORY = "queries"
    }
}
