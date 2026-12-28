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
 * 判红④修复保持：BOOT 到达即**同步**走 [PetKeepAlive.onBootWakeup]——boot 冷启进程处于
 * cached 态（实测 adj 905），lowmemorykiller 在 onReceive 后 ~28ms 就下刀，异步恢复需求
 * （等 warmUp/awaitLoaded）输竞态。同步入口经已建好的 container（`MeaPetApplication.onCreate`
 * 里 `container = AppContainer(this)` 是同步的，`petKeepAlive` lazy 构建无网络/无 IO）。
 *
 * BEAT 一拍只重排链、不起服务（判红⑤：alarm 唤醒无 FGS 豁免）。
 *
 * BOOT 分支的复活门控（I7，人裁 2026-12-28「先抢生存、后 reconcile」形制）：这里只落
 * [BootWakeupSeen] 旗标 + 保持无条件快 acquire（判红④：cached 态 adj 905、LMK 在 onReceive
 * 后 ~28ms 下刀，复活决策要读 DataStore 快照，等不起）。按复活档撤除抢跑需求、以及连窗重开，
 * 都在 warmUp 的快照就绪处做——见 `AppContainer.warmUp` 的 reconcile 段。
 */
class KeepAliveBootReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        Log.d(TAG, "wakeup received action=${intent.action}")
        // container 尚未初始化完成就到达（理论上 onCreate 同步段之后才会分发广播）：
        // 如实放弃这一拍，不崩、不硬造需求。
        val app = context.applicationContext as? com.meapet.mobile.app.MeaPetApplication
        val keepAlive = runCatching { app?.container?.petKeepAlive }.getOrNull()
        if (keepAlive == null) {
            Log.w(TAG, "wakeup dropped: container/petKeepAlive 未就绪")
            return
        }
        when (intent.action) {
            KeepAliveChain.ACTION_BEAT -> keepAlive.onBeat()
            else -> {
                // 同步置位「本进程经历过 BOOT 起算」——warmUp 与补仲裁都靠它区分
                // BOOT 被动起算与用户起算；绝不排到任何异步之后（判红④）。
                BootWakeupSeen.mark()
                keepAlive.onBootWakeup()
                // BOOT 可能比 warmUp 的快照就绪更晚到（那时 warmUp 已按「无 BOOT」立起在场）。
                // 补仲裁入口在容器侧内部 launch，不占这条同步段。
                runCatching { app?.container?.scheduleBootRevivalArbitration() }
            }
        }
    }

    companion object {
        const val TAG = "KeepAliveBootReceiver"
    }
}
