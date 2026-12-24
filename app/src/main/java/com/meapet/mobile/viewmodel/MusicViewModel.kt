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

package com.meapet.mobile.viewmodel

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.meapet.mobile.app.MeaPetApplication
import com.meapet.mobile.music.MusicEntry
import com.meapet.mobile.music.MusicLibrary
import com.meapet.mobile.music.MusicNotice
import com.meapet.mobile.music.MusicPlaylist
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * 上区箭头循环的档位（人裁 2026-12-21 15:43:53 + 12-22 改名）。
 *
 * 循环：`「曲库」 → 自建盘（按盘表顺序）→ 「歌单管理」 → 回「曲库」`。
 * 「歌单管理」不是按钮、不是弹层、不是子页，它就是循环里的一个特殊盘（人裁 15:08:23）；
 * 切到它时中部换成歌单列表，盘的增删改排在那张列表里做。
 * 「曲库」不是数据层的一条记录（人裁 12-22 05:56:38：它就是私有目录的扫描结果），
 * 所以它不可重命名、不可删除——没有那个对象。
 */
sealed interface MusicSlot {
    /** 第一档：私有目录里全部导入的条目，不管有没有归盘。 */
    data object Library : MusicSlot

    /** 自建盘：对曲库实体的映射（引用式，一首可同时在多个盘，人裁 12-21 / 12-22 复核）。 */
    data class Playlist(val id: String) : MusicSlot

    /** 循环末尾的特殊盘：中部换成歌单列表，盘的增删改排在这里做。 */
    data object PlaylistManager : MusicSlot
}

/**
 * 重建档位表后按「档位身份」保住当前档，而不是按索引位置。
 *
 * 真机判红（2026-12-24）：在「歌单管理」档新建一张盘后，新盘插在管理档之前，
 * 管理档的索引从 N 被挤到 N+1；旧实现比较 `oldSlots[N] == newSlots[N]` 不等就回退到 0（曲库档），
 * 于是「新建歌单」后莫名其妙跳回曲库。按身份查 `newSlots.indexOf(current)` 则管理档仍在末尾。
 * 当前档被删（不在新表里）时回退曲库档 0。
 */
internal fun keptSlotIndex(
    oldSlots: List<MusicSlot>,
    oldIndex: Int,
    newSlots: List<MusicSlot>,
): Int {
    val current = oldSlots.getOrNull(oldIndex) ?: return 0
    val found = newSlots.indexOf(current)
    return if (found >= 0) found else 0
}

/** 音乐页状态：档位与中区那三种内容（当前档列表 / 歌单列表 / 搜索命中）。 */
data class MusicUiState(
    /** 可切的档位表（随盘表变化）。 */
    val slots: List<MusicSlot> = emptyList(),
    val slotIndex: Int = 0,
    /** 当前档的条目列表（搜索激活时不消费它，见 [searchQuery]）。 */
    val entries: List<MusicEntry> = emptyList(),
    val playlists: List<MusicPlaylist> = emptyList(),
    /** 管理档每行 meta 的曲目数（refresh 时一次算好，不在列表行里现查）。 */
    val playlistEntryCounts: Map<String, Int> = emptyMap(),
    /** 顶栏全库搜索：null = 未激活；激活时中区换成 [searchResults]，退出回到当前档（③ 是临时态）。 */
    val searchQuery: String? = null,
    val searchResults: List<MusicEntry> = emptyList(),
    /** 盘档那一格「添加音乐」＝映射已有条目：我方曲库索引列表的选择态（SAF browse 不到私有目录，取证见提案）。 */
    val mappingPickerOpen: Boolean = false,
    val mappingCandidates: List<MusicEntry> = emptyList(),
    /** 管理档重命名弹窗的当前盘（null = 没有弹窗）。 */
    val renamingPlaylist: MusicPlaylist? = null,
) {
    val currentSlot: MusicSlot? get() = slots.getOrNull(slotIndex)

    /** 顶栏搜索激活与否：中区/Toast 与「退出搜索」都读这一格。 */
    val searching: Boolean get() = searchQuery != null
}

/**
 * 音乐页 VM（music-player 提案「专门的音乐页」三段式的状态面）。
 *
 * 分工：播放态与模式只在内核 [com.meapet.mobile.music.MusicPlayback] 一份，页面经它的
 * `state` 投影消费（下区与最小组件同源）；本 VM 管的是档位、搜索、映射与盘的增删改排。
 * 「当前可播队列」按所在档位喂给内核：曲库档＝全部条目、盘档＝该盘映射、搜索档＝命中结果。
 */
class MusicViewModel(application: Application) : AndroidViewModel(application) {

    private val container = MeaPetApplication.from(application)
    private val library = container.musicLibrary
    private val store = container.musicStore
    val playback = container.musicPlayback

    private val _state = MutableStateFlow(MusicUiState())
    val state: StateFlow<MusicUiState> = _state.asStateFlow()

    /** 下区自带的那把开关（分区归属，人裁 2026-12-21 14:51:25：锁屏继续播归下部播放器）。 */
    val keepPlayingWhenLocked: StateFlow<Boolean> =
        store.keepPlayingWhenLockedFlow.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

    init {
        refresh()
    }

    /** 进页与每次写之后重读一遍（数据面是文件 + JSON，不是响应式源）。 */
    fun refresh() {
        val playlists = library.playlists()
        val slots: List<MusicSlot> = buildList {
            add(MusicSlot.Library)
            playlists.forEach { add(MusicSlot.Playlist(it.id)) }
            add(MusicSlot.PlaylistManager)
        }
        _state.update { s ->
            val kept = keptSlotIndex(s.slots, s.slotIndex, slots)
            s.copy(
                slots = slots,
                slotIndex = kept,
                entries = entriesOf(slots.getOrNull(kept)),
                playlists = playlists,
                playlistEntryCounts = playlists.associate { p -> p.id to library.entriesOf(p.id).size },
            )
        }
        pushQueue()
    }

    private fun entriesOf(slot: MusicSlot?): List<MusicEntry> = when (slot) {
        is MusicSlot.Playlist -> library.entriesOf(slot.id)
        MusicSlot.Library -> library.entries()
        else -> emptyList()
    }

    /** 左右箭头切档（循环）。 */
    fun selectSlot(delta: Int) {
        _state.update { s ->
            if (s.slots.isEmpty()) return@update s
            val next = ((s.slotIndex + delta) % s.slots.size + s.slots.size) % s.slots.size
            s.copy(
                slotIndex = next,
                entries = entriesOf(s.slots.getOrNull(next)),
            )
        }
        pushQueue()
    }

    // ── 顶栏全库搜索（人裁 14:14:05：全库搜索、入口在页顶栏图标，不是歌单内搜索）──

    fun openSearch() {
        _state.update { it.copy(searchQuery = "") }
    }

    fun closeSearch() {
        _state.update { it.copy(searchQuery = null, searchResults = emptyList()) }
        pushQueue()
    }

    fun updateSearch(query: String) {
        _state.update { it.copy(searchQuery = query, searchResults = library.search(query)) }
        pushQueue()
    }

    // ── 添加音乐那一格（两档同名同款、动作不同，人裁 12-22 05:56:38 + 12-23T00:29:38）──

    /** 曲库档那一格 = SAF。取消（uri=null）落 SAF_CANCELLED 那一档 Toast（载体：人裁 2026-12-22 20:41:15）。 */
    fun onImportPicked(uri: Uri?) {
        if (uri == null) {
            playback.publishNotice(MusicNotice.SAF_CANCELLED)
            return
        }
        viewModelScope.launch {
            when (val result = library.import(uri)) {
                is MusicLibrary.ImportResult.Accepted -> {
                    // 归入当前盘：只在曲库档是 SAF，所以这里的「当前盘」就是曲库档本身——
                    // 条目落进私有目录即出现在曲库列表（映射层不需要额外动作）。
                    refresh()
                    playback.play(result.entry)
                }
                is MusicLibrary.ImportResult.Unsupported ->
                    playback.publishNotice(MusicNotice.IMPORT_UNSUPPORTED)
                is MusicLibrary.ImportResult.TooLarge ->
                    playback.publishNotice(MusicNotice.IMPORT_FAILED)
                is MusicLibrary.ImportResult.Failed ->
                    playback.publishNotice(MusicNotice.IMPORT_FAILED)
            }
        }
    }

    /** 自建盘档那一格 = 映射已有条目：开我方曲库索引选择器。 */
    fun openMappingPicker() {
        val slot = _state.value.currentSlot as? MusicSlot.Playlist ?: return
        val owned = library.entriesOf(slot.id).map { it.id }.toSet()
        _state.update { it.copy(mappingPickerOpen = true, mappingCandidates = library.entries().filterNot { it.id in owned }) }
    }

    fun closeMappingPicker() {
        _state.update { it.copy(mappingPickerOpen = false, mappingCandidates = emptyList()) }
    }

    fun mapEntry(entryId: String) {
        val slot = _state.value.currentSlot as? MusicSlot.Playlist ?: return
        library.addMembership(entryId, slot.id)
        closeMappingPicker()
        refresh()
    }

    // ── 删除的两档语义（人裁 12-22 20:24:11 ＋ 12-21 16:49:48）──

    /**
     * 曲库档左滑 = 删本体（连带清它的全部归属）；不二次确认、不做撤销条（人裁 20:33:50）。
     * 删文件 + 写元数据是磁盘活，离开 UI 线程（滑动手势的回调在组合线程上）。
     */
    fun deleteEntry(entryId: String) {
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            library.deleteEntry(entryId)
            playback.onEntryDeleted(entryId)
            launch(kotlinx.coroutines.Dispatchers.Main) { refresh() }
        }
    }

    /** 自建盘档左滑 = 只去这一条归属，文件与条目都不动（手势同删除：人裁 20:41:15）。 */
    fun removeFromPlaylist(entryId: String) {
        val slot = _state.value.currentSlot as? MusicSlot.Playlist ?: return
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            library.removeMembership(entryId, slot.id)
            launch(kotlinx.coroutines.Dispatchers.Main) { refresh() }
        }
    }

    // ── 盘的增删改排（管理档那张列表里做，人裁 15:03:18 + 15:08:23）──

    fun createPlaylist(name: String) {
        if (name.isBlank()) return
        library.createPlaylist(name)
        refresh()
    }

    fun beginRename(playlist: MusicPlaylist) {
        _state.update { it.copy(renamingPlaylist = playlist) }
    }

    fun commitRename(name: String) {
        val playlist = _state.value.renamingPlaylist ?: return
        library.renamePlaylist(playlist.id, name)
        _state.update { it.copy(renamingPlaylist = null) }
        refresh()
    }

    fun cancelRename() {
        _state.update { it.copy(renamingPlaylist = null) }
    }

    /** 解散：只去这张盘与它的归属，文件不删（人裁 12-21 16:49:48；回到「曲库」档就能看到那些歌）。 */
    fun deletePlaylist(playlistId: String) {
        library.deletePlaylist(playlistId)
        _state.update { s ->
            // 当前档正是被解散的盘时退回第一档，否则档位索引要跟着表缩短挪一格
            val slot = s.currentSlot
            val index = if (slot is MusicSlot.Playlist && slot.id == playlistId) 0
            else s.slotIndex.coerceIn(0, (s.slots.size - 2).coerceAtLeast(0))
            s.copy(slotIndex = index)
        }
        refresh()
    }

    fun movePlaylist(playlistId: String, delta: Int) {
        library.movePlaylist(playlistId, delta)
        refresh()
    }

    /**
     * 长按乐曲后挪位置（人裁 2026-12-24T04:03:18 ③）。两档各改各的那份序（乙档）：
     * 曲库档改曲库那份、盘档只改这张盘那份，别的盘与曲库都不动。
     * 写元数据是磁盘活，离开 UI 线程；挪完重推队列，内核那边按 id 重新定位，正在播的曲不断。
     */
    fun moveEntry(entryId: String, delta: Int) {
        val slot = _state.value.currentSlot
        val isLibrary = slot is MusicSlot.Library
        val playlistId = (slot as? MusicSlot.Playlist)?.id
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            if (isLibrary) library.moveLibraryEntry(entryId, delta) else if (playlistId != null) library.movePlaylistEntry(playlistId, entryId, delta)
            launch(kotlinx.coroutines.Dispatchers.Main) { refresh() }
        }
    }

    /** 点一首即播放；队列＝当前可见的那份列表（提案「当前可播队列由 UI 按所在档位喂进来」）。 */
    fun play(entry: MusicEntry) {
        pushQueue()
        playback.play(entry)
    }

    /** 把当前档/搜索态对应的可播队列喂内核。 */
    private fun pushQueue() {
        val s = _state.value
        val queue = when {
            s.searching -> s.searchResults
            s.currentSlot is MusicSlot.PlaylistManager -> emptyList()
            else -> s.entries
        }
        playback.setQueue(queue)
    }

    // ── 下区自带件（人裁 14:51:25：播放模式、当前播放状态、锁屏继续播开关随下部复述自带）──

    /** 这次「添加音乐」该弹内置选择器还是 SAF（与仓内各入口同一判据，点击处现读）。 */
    fun useBuiltinFilePicker(): Boolean =
        com.meapet.mobile.storage.FilePickerGate.useBuiltin(container.settingsManager.isBuiltinFilePickerEnabled())

    fun cycleMode() {
        viewModelScope.launch { playback.cycleMode() }
    }

    fun setVolume(volume: Float) {
        viewModelScope.launch { playback.setVolume(volume) }
    }

    fun setKeepPlayingWhenLocked(on: Boolean) {
        viewModelScope.launch { store.setKeepPlayingWhenLocked(on) }
    }
}
