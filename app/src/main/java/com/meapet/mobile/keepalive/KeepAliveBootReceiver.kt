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

package com.meapet.mobile.keepalive

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log

/**
 * 在场唤醒的统一入口：BOOT（开机自续，反证 1 的实测对象）与 ALARM（闹钟链一拍，反证 2）共用。
 *
 * 行为一致：到达即记一行观测 log，再按注册表决定要不要起机器。骨架阶段注册表在
 * boot 后必为空（声明不残留），所以 boot 一拍的真实读数预期是
 * `wakeup: registry empty, no demand`——**它本身就是反证 1 的判定行**：
 * vivo ROM 放不放行 boot 广播、App 进程起没起，都从这一行数出来。
 */
class KeepAliveBootReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        Log.d(TAG, "wakeup received action=${intent.action}")
        KeepAliveChain.handleWakeup(context)
    }

    companion object {
        const val TAG = "KeepAliveBootReceiver"
    }
}
