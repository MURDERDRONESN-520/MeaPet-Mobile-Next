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

import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.meapet.mobile.settings.SettingsKeys
import com.meapet.mobile.settings.appDataStore
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * 六个音乐设置键的读写（music-player 实现设计节）。
 *
 * 钉两件事：
 * 1. **键名与类型通道和登记一致**——写进去的键必须正是 [SettingsKeys] 里那六个。
 *    备份白名单（`BackupExportKeys`）与设置侧读的是同一批名字，名字错位＝备份/导入看不见这一格；
 * 2. **出厂默认值**：自动关音乐（后台播放总闸）默认开、锁屏继续播默认关（这两格默认值是 AI 补，
 *    理由见 [MusicStore] 类注释）。这里断言的是「没写过时读到什么」。
 */
@RunWith(RobolectricTestRunner::class)
class MusicStoreTest {

    private lateinit var store: MusicStore

    @Before
    fun setUp() {
        val ctx = RuntimeEnvironment.getApplication()
        // appDataStore 是 classloader 级单例、跨用例共用同一份偏好文件（先例 LegacyDlcSwitchRenameTest）
        runBlocking { ctx.appDataStore.edit { it.clear() } }
        store = MusicStore(ctx)
    }

    @Test
    fun `出厂默认：总闸开、锁屏继续播关、没有当前曲目`() = runBlocking {
        assertTrue("自动关音乐默认开（不改变既有行为）", store.autoStopOnExitFlow.first())
        assertFalse("锁屏继续播默认关", store.keepPlayingWhenLockedFlow.first())
        val (entryId, position) = store.currentTrack()
        assertNull(entryId)
        assertEquals(0, position)
        assertEquals(MusicPlayMode.SEQUENTIAL, store.playMode())
        assertEquals(SettingsKeys.Defaults.MUSIC_VOLUME, store.volume(), 0.0001f)
    }

    @Test
    fun `两把开关各自独立可写、写后读到新值`() = runBlocking {
        store.setAutoStopOnExit(false)
        store.setKeepPlayingWhenLocked(true)

        assertFalse(store.autoStopOnExitFlow.first())
        assertTrue(store.keepPlayingWhenLockedFlow.first())
        // 互不牵连：写一把不动另一把
        store.setAutoStopOnExit(true)
        assertTrue(store.autoStopOnExitFlow.first())
        assertTrue(store.keepPlayingWhenLockedFlow.first())
    }

    @Test
    fun `写入的键名正是 SettingsKeys 那六个且类型通道一致`() = runBlocking {
        val ctx = RuntimeEnvironment.getApplication()
        store.setCurrentTrack("条目-id", 1_234)
        store.cyclePlayMode()
        store.setVolume(0.4f)
        store.setAutoStopOnExit(false)
        store.setKeepPlayingWhenLocked(true)

        val prefs = ctx.appDataStore.data.first()
        val names = prefs.asMap().keys.map { it.name }
        for (key in listOf(
            SettingsKeys.MUSIC_CURRENT_ENTRY, SettingsKeys.MUSIC_POSITION_MS,
            SettingsKeys.MUSIC_PLAY_MODE, SettingsKeys.MUSIC_VOLUME,
            SettingsKeys.MUSIC_AUTO_STOP_ON_EXIT, SettingsKeys.MUSIC_KEEP_PLAYING_WHEN_LOCKED,
        )) {
            assertTrue("$key 应落在同一份 DataStore 里（否则备份与导入读不到）", names.contains(key))
        }
        assertEquals("条目-id", prefs[stringPreferencesKey(SettingsKeys.MUSIC_CURRENT_ENTRY)])
        assertEquals(1_234, prefs[androidx.datastore.preferences.core.intPreferencesKey(SettingsKeys.MUSIC_POSITION_MS)])
        assertEquals(MusicPlayMode.LIST_LOOP.name, prefs[stringPreferencesKey(SettingsKeys.MUSIC_PLAY_MODE)])
        assertEquals(0.4f, prefs[androidx.datastore.preferences.core.floatPreferencesKey(SettingsKeys.MUSIC_VOLUME)])
        assertEquals(false, prefs[booleanPreferencesKey(SettingsKeys.MUSIC_AUTO_STOP_ON_EXIT)])
        assertEquals(true, prefs[booleanPreferencesKey(SettingsKeys.MUSIC_KEEP_PLAYING_WHEN_LOCKED)])
    }

    @Test
    fun `模式档位循环切态且坏存量回落顺序`() = runBlocking {
        assertEquals(MusicPlayMode.LIST_LOOP, store.cyclePlayMode())
        assertEquals(MusicPlayMode.SINGLE_LOOP, store.cyclePlayMode())
        assertEquals(MusicPlayMode.SHUFFLE, store.cyclePlayMode())
        assertEquals("随机之后回顺序", MusicPlayMode.SEQUENTIAL, store.cyclePlayMode())

        val ctx = RuntimeEnvironment.getApplication()
        ctx.appDataStore.edit { it[stringPreferencesKey(SettingsKeys.MUSIC_PLAY_MODE)] = "不是档位" }
        assertEquals("坏值不炸，回落顺序", MusicPlayMode.SEQUENTIAL, store.playMode())
    }

    @Test
    fun `位置与音量夹在合法区间`() = runBlocking {
        store.setPosition(-500)
        assertEquals(0, store.currentTrack().second)
        store.setVolume(2f)
        assertEquals(1f, store.volume(), 0.0001f)
        store.setVolume(-1f)
        assertEquals(0f, store.volume(), 0.0001f)
    }
}
