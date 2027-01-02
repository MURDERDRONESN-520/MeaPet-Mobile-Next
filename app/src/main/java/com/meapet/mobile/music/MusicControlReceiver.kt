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

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.meapet.mobile.app.MeaPetApplication

/**
 * 通知栏/锁屏播控按钮的落点（music-player，12-04 裁「并入现有前台服务、不另起 MediaSessionService」）。
 *
 * 为什么要自己发 PendingIntent 而不用 media3 的 `DefaultActionFactory`：那个工厂只认
 * `MediaSessionService`，而本案的媒体会话按裁定挂在保活机器 `keepalive.KeepAliveService` 的
 * 1002 通知上（M 迁移 12-26 后宿主由窗换成机器）。
 * 于是按钮走本仓现成的 BroadcastReceiver 形制（先例 `.screen.ScreenRecognitionService` 那条 exported receiver 的写法），
 * 收到就转给播放内核——内核的所有命令本来就 post 进主线程 Handler，`onReceive` 也在主线程，
 * 不与 app-thread 契约相冲。
 *
 * exported=false：这些 intent 只由本应用自己发出（挂在通知按钮上），不对外开放。
 */
class MusicControlReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val playback = (context.applicationContext as? MeaPetApplication)?.container?.musicPlayback ?: return
        when (intent.action) {
            ACTION_PLAY_PAUSE -> playback.togglePlay()
            ACTION_PREVIOUS -> playback.previous()
            ACTION_NEXT -> playback.next()
        }
    }

    companion object {
        const val ACTION_PLAY_PAUSE = "com.meapet.mobile.music.action.PLAY_PAUSE"
        const val ACTION_PREVIOUS = "com.meapet.mobile.music.action.PREVIOUS"
        const val ACTION_NEXT = "com.meapet.mobile.music.action.NEXT"
    }
}
