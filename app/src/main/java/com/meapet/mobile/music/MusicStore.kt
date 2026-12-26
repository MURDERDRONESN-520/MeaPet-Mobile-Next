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

package com.meapet.mobile.music

import android.content.Context
import com.meapet.mobile.settings.SettingsKeys
import com.meapet.mobile.settings.appDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey

/** 播放模式：单个按钮循环切态的四档（人裁 2026-12-21 15:25:21），顺序照裁定。 */
enum class MusicPlayMode {
    SEQUENTIAL, LIST_LOOP, SINGLE_LOOP, SHUFFLE;

    /** 循环切态：随机之后回到顺序。 */
    fun next(): MusicPlayMode = values()[(ordinal + 1) % values().size]

    companion object {
        fun of(name: String?): MusicPlayMode =
            values().firstOrNull { it.name == name } ?: SEQUENTIAL
    }
}

/** 播放态的一格快照（重启后照它回到上次的位置与档位）。 */
data class MusicPlaybackPrefs(
    val currentEntryId: String = "",
    val positionMs: Int = 0,
    val mode: MusicPlayMode = MusicPlayMode.SEQUENTIAL,
    /** App 内独立音量（人裁 2026-12-21：不只跟系统媒体音量），0..1。 */
    val volume: Float = SettingsKeys.Defaults.MUSIC_VOLUME,
)

/**
 * 音乐侧的六个设置键（music-player 提案实现设计节）。
 *
 * 键名真值在 [SettingsKeys]、是否进备份包在 `BackupExportKeys`——这两处是仓内既有链路的唯一真值，
 * 本类只负责读写。按人裁 2026-12-23T00:30:15「纯加、后兼容代价不存在」：本案对设置键只做新增，
 * 不删不改名，也不为「新包拿到旧版本上导入失败」那一向写兼容代码。
 *
 * 两个布尔的出厂默认值是 **AI 补**（提案未裁）：
 * - [SettingsKeys.MUSIC_AUTO_STOP_ON_EXIT] 默认开——此前正文把「退出桌宠就停音乐」当固有行为写，
 *   17:28:40 才把它做成开关，出厂保持开等于不改变既有行为；
 * - [SettingsKeys.MUSIC_KEEP_PLAYING_WHEN_LOCKED] 默认关——后台播是用户在设置里点名才要的事。
 */
class MusicStore(context: Context) {

    private val dataStore = context.applicationContext.appDataStore

    val playbackPrefs: Flow<MusicPlaybackPrefs> = dataStore.data.map { p -> snapshot(p) }

    val autoStopOnExitFlow: Flow<Boolean> = dataStore.data.map {
        it[KEY_AUTO_STOP_ON_EXIT] ?: SettingsKeys.Defaults.MUSIC_AUTO_STOP_ON_EXIT
    }

    val keepPlayingWhenLockedFlow: Flow<Boolean> = dataStore.data.map {
        it[KEY_KEEP_PLAYING_WHEN_LOCKED] ?: SettingsKeys.Defaults.MUSIC_KEEP_PLAYING_WHEN_LOCKED
    }

    suspend fun currentTrack(): Pair<String?, Int> {
        val p = dataStore.data.first()
        val id = p[KEY_CURRENT_ENTRY] ?: ""
        return (if (id.isEmpty()) null else id) to (p[KEY_POSITION_MS] ?: 0)
    }

    suspend fun playMode(): MusicPlayMode = MusicPlayMode.of(dataStore.data.first()[KEY_PLAY_MODE])

    suspend fun volume(): Float =
        dataStore.data.first()[KEY_VOLUME] ?: SettingsKeys.Defaults.MUSIC_VOLUME

    suspend fun setCurrentTrack(entryId: String?, positionMs: Int) {
        dataStore.edit { prefs ->
            prefs[KEY_CURRENT_ENTRY] = entryId ?: ""
            prefs[KEY_POSITION_MS] = positionMs.coerceAtLeast(0)
        }
    }

    suspend fun setPosition(positionMs: Int) {
        dataStore.edit { prefs -> prefs[KEY_POSITION_MS] = positionMs.coerceAtLeast(0) }
    }

    /** 单按钮循环切态：读当前档、写下一档，返回新档。 */
    suspend fun cyclePlayMode(): MusicPlayMode {
        val next = MusicPlayMode.of(dataStore.data.first()[KEY_PLAY_MODE]).next()
        dataStore.edit { prefs -> prefs[KEY_PLAY_MODE] = next.name }
        return next
    }

    suspend fun setVolume(volume: Float) {
        dataStore.edit { prefs -> prefs[KEY_VOLUME] = volume.coerceIn(0f, 1f) }
    }

    suspend fun setAutoStopOnExit(on: Boolean) {
        dataStore.edit { prefs -> prefs[KEY_AUTO_STOP_ON_EXIT] = on }
    }

    suspend fun setKeepPlayingWhenLocked(on: Boolean) {
        dataStore.edit { prefs -> prefs[KEY_KEEP_PLAYING_WHEN_LOCKED] = on }
    }

    private fun snapshot(p: Preferences) = MusicPlaybackPrefs(
        currentEntryId = p[KEY_CURRENT_ENTRY] ?: "",
        positionMs = p[KEY_POSITION_MS] ?: 0,
        mode = MusicPlayMode.of(p[KEY_PLAY_MODE]),
        volume = p[KEY_VOLUME] ?: SettingsKeys.Defaults.MUSIC_VOLUME,
    )

    private companion object {
        // 键名取自 SettingsKeys（唯一真值），类型通道与 BackupExportKeys 的登记必须一致。
        val KEY_CURRENT_ENTRY = stringPreferencesKey(SettingsKeys.MUSIC_CURRENT_ENTRY)
        val KEY_POSITION_MS = intPreferencesKey(SettingsKeys.MUSIC_POSITION_MS)
        val KEY_PLAY_MODE = stringPreferencesKey(SettingsKeys.MUSIC_PLAY_MODE)
        val KEY_VOLUME = floatPreferencesKey(SettingsKeys.MUSIC_VOLUME)
        val KEY_AUTO_STOP_ON_EXIT = booleanPreferencesKey(SettingsKeys.MUSIC_AUTO_STOP_ON_EXIT)
        val KEY_KEEP_PLAYING_WHEN_LOCKED = booleanPreferencesKey(SettingsKeys.MUSIC_KEEP_PLAYING_WHEN_LOCKED)
    }
}
