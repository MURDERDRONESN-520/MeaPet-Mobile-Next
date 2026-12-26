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

package com.meapet.mobile.asr

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * 录音态 → 保活机器的桥（pet-keepalive M 迁移 12-26，推导稿「录音态入机器」段）。
 *
 * 形制 = `MusicNotificationBridge` 先例（中立 object + StateFlow）：机器的 FGS 类型仲裁要知道
 * 「现在有人在录音」才能给 startForeground 挂 microphone 类型（Android 12/13+ 非 microphone
 * 前台服务时 AudioRecord 静默喂全零帧——manifest 里的 fa-asr 坑注释），而常驻服务不能为此
 * lazy 拉 AsrController。发布方向只有 [AudioCapture] → 桥，机器只读。
 *
 * 现值假设录音会话单实例（AsrController 一次只挂一条 capture）；真出现并发录音时桥值按最后
 * 一次发布，机器类型是进程级的，不为此预造计数。
 */
object RecordingActiveBridge {

    private val _recording = MutableStateFlow(false)

    val recording: StateFlow<Boolean> = _recording.asStateFlow()

    /** [AudioCapture] 在采音真正起来时发布 true、采音线程收尾（finally）时发布 false。 */
    fun publish(active: Boolean) {
        _recording.value = active
    }
}
