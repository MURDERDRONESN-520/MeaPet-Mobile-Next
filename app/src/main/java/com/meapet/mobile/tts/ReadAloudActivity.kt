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

package com.meapet.mobile.tts

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.util.Log
import android.widget.Toast
import com.meapet.mobile.R
import com.meapet.mobile.app.MeaPetApplication
import com.meapet.mobile.tts.model.TtsModelState

/**
 * 系统文本气泡「朗读」入口（ACTION_PROCESS_TEXT）。
 *
 * 在任何支持 ACTION_PROCESS_TEXT 的 App 里选中文字后，系统菜单会出现「朗读」项，
 * 点击后本 Activity 以透明无界面形态被拉起，取出选中文本交给 [TtsManager.speakLongText]
 * 走分段链播，随即 finish()。朗读跑在 AppContainer 的 applicationScope，Activity 回收不影响发声。
 *
 * 未导入语音包 / 文本为空时给出 Toast 提示后 finish，不静默失败。
 */
class ReadAloudActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val text = intent?.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT)?.toString().orEmpty()
        if (text.isBlank()) {
            Log.w(TAG, "ACTION_PROCESS_TEXT 无文本，跳过")
            showToastAndFinish(R.string.read_aloud_empty)
            return
        }

        val app = application as? MeaPetApplication
        if (app == null) {
            Log.w(TAG, "MeaPetApplication 不可用，跳过朗读")
            showToastAndFinish(R.string.read_aloud_unavailable)
            return
        }

        val tts = app.container.ttsManager
        val state = app.container.ttsModelManager.state.value
        if (state !is TtsModelState.Ready) {
            Log.w(TAG, "语音包未就绪（state=$state），提示后退出")
            showToastAndFinish(R.string.read_aloud_model_not_ready)
            return
        }

        Log.i(TAG, "ACTION_PROCESS_TEXT 朗读 ${text.trim().length} 字")
        tts.speakLongText(text)
        showToastAndFinish(R.string.read_aloud_started)
    }

    private fun showToastAndFinish(messageRes: Int) {
        Toast.makeText(this, messageRes, Toast.LENGTH_SHORT).show()
        finish()
    }

    private companion object {
        const val TAG = "ReadAloudActivity"
    }
}
