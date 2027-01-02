/*
 * Copyright (c) 2026 MURDERDRONESN-520
 *
 * SPDX-License-Identifier: MIT
 *
 * Permission is hereby granted, free of charge, to any person obtaining a copy
 * of this software and associated documentation files (the "Software"), to deal
 * in the Software without restriction, including without limitation the rights
 * to use, copy, modify, merge, distribute, sublicense, and/or sell copies of the
 * Software, and to permit persons to whom the Software is furnished to do so,
 * subject to the following conditions:
 *
 * The above copyright notice and this permission notice shall be included in all
 * copies or substantial portions of the Software.
 *
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
 * IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
 * FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
 * AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
 * LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
 * OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
 * SOFTWARE.
 */

package com.meapet.mobile.stellar

import android.app.RemoteInput
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * 通知向导「输入配对码」动作的接收器（exported=false，只被自家 PendingIntent 触发）。
 *
 * 用户在通知中心输入配对码点提交 → RemoteInput 结果随广播回到这里 →
 * [StellarLocal.completeWizardPairing] 接手配对 + 结果通知。清单注册：进程被杀后
 * 系统会用本接收器唤醒进程，配对照样能跑完（原版走前台服务保活，这里靠广播唤醒，
 * 配对只有几秒，够用）。
 */
class StellarPairReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != StellarLocal.ACTION_PAIR_REPLY) return
        val code = RemoteInput.getResultsFromIntent(intent)
            ?.getCharSequence(StellarLocal.KEY_PAIR_CODE)
            ?.toString()
            ?.trim()
            .orEmpty()
        val port = intent.getIntExtra(StellarLocal.KEY_PAIR_PORT, -1)
        if (code.isEmpty() || port <= 0) return
        StellarLocal.completeWizardPairing(context.applicationContext, port, code)
    }
}