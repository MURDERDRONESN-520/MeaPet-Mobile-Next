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

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 档位保持的语义（真机判红 2026-12-24：在「歌单管理」档新建一张盘后跳回了曲库档）。
 *
 * 钉的是「按档位身份保档，而不是按索引位置」：新盘插在管理档之前，管理档索引整体后移一格，
 * 旧实现比较 oldSlots[N] == newSlots[N] 不等就回落曲库档 0。
 */
class MusicViewModelSlotTest {

    @Test
    fun `管理档新建一张盘后仍留在管理档，不跳回曲库`() {
        val old = listOf(MusicSlot.Library, MusicSlot.Playlist("p1"), MusicSlot.PlaylistManager)
        val new = listOf(MusicSlot.Library, MusicSlot.Playlist("p1"), MusicSlot.Playlist("p2"), MusicSlot.PlaylistManager)
        assertEquals(3, keptSlotIndex(old, old.lastIndex, new))
        assertEquals(MusicSlot.PlaylistManager, new[keptSlotIndex(old, old.lastIndex, new)])
    }

    @Test
    fun `曲库档与各盘档身份不变，索引随前面插盘后移仍保住档位`() {
        val old = listOf(MusicSlot.Library, MusicSlot.Playlist("p1"), MusicSlot.PlaylistManager)
        val new = listOf(MusicSlot.Library, MusicSlot.Playlist("p2"), MusicSlot.Playlist("p1"), MusicSlot.PlaylistManager)
        assertEquals(0, keptSlotIndex(old, 0, new))
        assertEquals(2, keptSlotIndex(old, 1, new))
        assertEquals(MusicSlot.Playlist("p1"), new[keptSlotIndex(old, 1, new)])
    }

    @Test
    fun `当前档被删或旧索引越界时回落曲库档`() {
        val old = listOf(MusicSlot.Library, MusicSlot.Playlist("p1"), MusicSlot.Playlist("p2"), MusicSlot.PlaylistManager)
        val new = listOf(MusicSlot.Library, MusicSlot.Playlist("p2"), MusicSlot.PlaylistManager)
        assertEquals(0, keptSlotIndex(old, 1, new)) // p1 被解散
        assertEquals(0, keptSlotIndex(old, 99, new)) // 旧索引越界
        assertEquals(0, keptSlotIndex(emptyList(), 0, new)) // 首次装载
    }

    /** 判红⑧：deletePlaylist 不手工挪 slotIndex，全交给 keptSlotIndex 按身份保档。 */
    @Test
    fun `在管理档删盘后仍留管理档，看得见剩下的盘`() {
        val old = listOf(MusicSlot.Library, MusicSlot.Playlist("p1"), MusicSlot.Playlist("p2"), MusicSlot.PlaylistManager)
        val new = old.filterNot { it is MusicSlot.Playlist && it.id == "p1" }
        val kept = keptSlotIndex(old, old.lastIndex, new)
        assertEquals(MusicSlot.PlaylistManager, new[kept])
        assertEquals("只剩 p2 一张盘", 1, new.count { it is MusicSlot.Playlist })
    }

    @Test
    fun `在某张盘删别张盘留原盘，删当前盘回落曲库`() {
        val old = listOf(MusicSlot.Library, MusicSlot.Playlist("p1"), MusicSlot.Playlist("p2"), MusicSlot.PlaylistManager)
        val withoutP2 = old.filterNot { it is MusicSlot.Playlist && it.id == "p2" }
        assertEquals(MusicSlot.Playlist("p1"), withoutP2[keptSlotIndex(old, 1, withoutP2)])
        val withoutP1 = old.filterNot { it is MusicSlot.Playlist && it.id == "p1" }
        assertEquals(MusicSlot.Library, withoutP1[keptSlotIndex(old, 1, withoutP1)])
    }
}
