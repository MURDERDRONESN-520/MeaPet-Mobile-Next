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

package com.meapet.mobile.ui

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.util.Log
import android.widget.Toast
import com.meapet.mobile.R

/**
 * 系统文本气泡「和 MeaPet 说说」入口（ACTION_PROCESS_TEXT）。
 *
 * 在任何支持 ACTION_PROCESS_TEXT 的 App 里选中文字后，系统菜单出现该项；
 * 点击后本 Activity 以透明无界面形态被拉起，取出选中文字，转交 MainActivity
 * （onCreate / onNewIntent 两路读 extra 后注入输入框），随即 finish()。
 *
 * 本 Activity 只做搬运：不自动发送、不碰聊天状态；草稿冲突由 MainActivity 判定。
 */
class TalkToMeaActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val text = intent?.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT)?.toString().orEmpty()
        if (text.isBlank()) {
            Log.w(TAG, "ACTION_PROCESS_TEXT 无文本，跳过")
            Toast.makeText(this, R.string.talk_to_mea_empty, Toast.LENGTH_SHORT).show()
            finish()
            return
        }

        // 悬浮窗存在时，文字改送悬浮窗输入框（用户视线所在窗口）；否则维持原行为拉主界面档2。
        // 判据用 Live2dRenderState.isRunning（Service 存活）——同进程共享、不新造跨组件通道。
        if (com.meapet.mobile.live2d.Live2dRenderState.isRunning.value) {
            com.meapet.mobile.live2d.Live2dRenderState.requestOverlayTalk(text)
            Log.d(TAG, "悬浮窗在跑，文字转交悬浮窗输入框")
            finish()
            return
        }
        val launch = Intent(this, MainActivity::class.java).apply {
            action = ACTION_TALK_TO_MEA
            putExtra(EXTRA_TALK_TEXT, text)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        startActivity(launch)
        finish()
    }

    companion object {
        const val ACTION_TALK_TO_MEA = "com.meapet.mobile.action.TALK_TO_MEA"
        const val EXTRA_TALK_TEXT = "com.meapet.mobile.extra.TALK_TEXT"
        private const val TAG = "TalkToMeaActivity"
    }
}
