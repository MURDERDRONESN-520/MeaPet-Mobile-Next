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

import androidx.media3.session.MediaSession
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** 保活机器那条常驻通知（1002）要呈现的三格：挂哪份媒体会话、当前曲目展示名、是否在播（按钮图标随它）。 */
data class MusicMediaUi(
    val session: MediaSession?,
    val trackTitle: String?,
    val isPlaying: Boolean,
)

/**
 * 播放内核 → `keepalive.KeepAliveService` 那条常驻前台通知的桥（1002/pet_keepalive；
 * 12-04 裁「MediaSession 挂同一条通知」，M 迁移 12-26 后宿主由窗换成机器）。
 *
 * 为什么要有这一格而不是让服务直接读 `container.musicPlayback`：那个 lazy 一读就会把播放内核
 * 建起来——从来不用音乐的用户也白建一条 DataStore 订阅。服务常驻，它订阅的只能是这个
 * 中立 object 的 StateFlow；内核真被用到（有人导入/播放）时才会往这里发布。
 *
 * 发布方向只有内核 → 桥，服务只读；`null` 表示「现在没有媒体可挂」，服务据此换回普通通知。
 */
object MusicNotificationBridge {

    private val _media = MutableStateFlow<MusicMediaUi?>(null)

    val media: StateFlow<MusicMediaUi?> = _media.asStateFlow()

    /** 内核在「player 建起 / 三格变化 / player 释放」时发布；内核与订阅都不在 UI 线程也无妨（StateFlow 线程安全）。 */
    fun publish(ui: MusicMediaUi?) {
        _media.value = ui
    }
}
