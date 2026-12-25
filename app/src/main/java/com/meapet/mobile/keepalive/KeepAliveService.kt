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

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import android.util.Log

/**
 * 桌宠保活机器本体（pet-keepalive-system 骨架；状态根 working/pet-keepalive-system.md）。
 *
 * 第十五层定案「搬出即独立行为本身」的落码方向：这台机器（FGS 及其通知、boot/闹钟链）归
 * 保活系统，不长在悬浮窗上。**骨架阶段悬浮窗一行不动**——本服务先独立跑通在场机器
 * （boot 心跳 + 闹钟链 + 常驻通知），窗侧 `startForeground` 退役属 M 后迁移（反证 4/5 之后）。
 *
 * 通知的必要性是保活（第十六层）：FGS 必有常驻通知，它是机器的组成部分，不是呈现设计——
 * 所以这里不做「呈现细则」，通知文本就是机器的自述。
 *
 * 判红⑤（反证 1 实测 12-25，Redmi/HyperOS）定案的落码：**本服务不持有闹钟链**。
 * 实测 boot 路径 `startForeground()` 被 ActivityManager 连拒（bg restriction）——旧版 log
 * 自称 `fg=true` 是假象；服务实际只是 service 优先级，MIUI SmartPower 按 idle 撤服（+78s），
 * 旧 `onDestroy` 顺手撤链把低频基线一并杀死。现语义：
 * - 在场基线 = [PetKeepAlive] 手里的闹钟链；本服务起不成、被撤，都不影响链；
 * - `onDestroy` 只收尾服务自身，**不撤链**（撤链的唯一出口是 release 把注册集清空）；
 * - log 如实：startForeground 被拒就记被拒，不自称前台。
 *
 * START_NOT_STICKY（机器自身）：与窗侧同款理由——被硬拉起只会留下没有消费者的空壳；
 * 在场的恢复走 boot/闹钟链，不走 sticky。RestartPolicy 的 per-consumer 语义在 registry，
 * 不在此。
 */
class KeepAliveService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        startForegroundCompat()
        Log.d(TAG, "service up（前台性见上一行 log；链在 PetKeepAlive，不随本服务）")
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val registry = (applicationContext as? com.meapet.mobile.app.MeaPetApplication)?.container?.keepAliveRegistry
        if (registry == null || !registry.hasAny()) {
            // 无需求的起服务 = 空壳，立刻停；不留假在场
            Log.w(TAG, "start requested with empty registry, stopping")
            stopSelf()
            return START_NOT_STICKY
        }
        startForegroundCompat()
        registry.demandsSnapshot().forEach { (id, demand) ->
            Log.d(TAG, "demand id=${id.value} kind=${demand.kind} restart=${demand.restart}")
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        // 撤服 ≠ 撤链（判红⑤）：系统 idle 撤服不动在场基线；链只在 release 清空注册集时撤。
        Log.d(TAG, "service down（链未撤：在场基线仍由闹钟链承载）")
        super.onDestroy()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(com.meapet.mobile.R.string.keepalive_channel_name),
                NotificationManager.IMPORTANCE_LOW,
            ).apply { description = getString(com.meapet.mobile.R.string.keepalive_channel_desc) }
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    /**
     * 如实尝试转前台。boot 路径被拒是实测常态（HyperOS bg restriction），被拒不崩、不重试
     * ——服务照常活到被 idle 撤服为止，读数（成/败 + 拒因）就是反证 3/5 的观测面。
     */
    private fun startForegroundCompat() {
        val notification: Notification = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID)
                .setContentTitle(getString(com.meapet.mobile.R.string.keepalive_notification_title))
                .setContentText(getString(com.meapet.mobile.R.string.keepalive_notification_text))
                .setSmallIcon(android.R.drawable.ic_menu_compass)
                .setOngoing(true)
                .build()
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
                .setContentTitle(getString(com.meapet.mobile.R.string.keepalive_notification_title))
                .setContentText(getString(com.meapet.mobile.R.string.keepalive_notification_text))
                .setSmallIcon(android.R.drawable.ic_menu_compass)
                .setOngoing(true)
                .build()
        }
        // 实测（v28 反证 1 轮，12-25 23:17）：AOSP14+/HyperOS 上 startForeground 调用**不抛**
        // 但 ActivityManager 侧照样拒（logcat 可见 "Service.startForeground() not allowed due to
        // bg restriction" ×3）——API 层 onSuccess ≠ 前台成立。措辞如实：只记调用未抛；
        // 前台性判定以系统侧 ActivityManager log 为准（反证 3/5 的观测面在系统侧）。
        runCatching { startForeground(NOTIFICATION_ID, notification) }
            .onSuccess { Log.d(TAG, "startForeground 调用未抛（前台性以 ActivityManager 侧 log 为准）") }
            .onFailure { Log.w(TAG, "startForeground 调用抛错: ${it::class.simpleName} ${it.message}") }
    }

    companion object {
        const val TAG = "KeepAliveService"
        /** 与悬浮窗通知（1001）分开：骨架阶段两条并存是常态（窗未迁移）；迁移后窗侧退役。 */
        private const val NOTIFICATION_ID = 1002
        private const val CHANNEL_ID = "pet_keepalive"

        /** 注册集非空时由 [PetKeepAlive] 调用（起机器的唯一入口）。被拒如实 log 不崩。 */
        fun startIfNeeded(context: Context) {
            runCatching {
                context.startForegroundService(Intent(context, KeepAliveService::class.java))
            }.onFailure { Log.w(TAG, "startIfNeeded 被拒：${it::class.simpleName} ${it.message}") }
        }
    }
}
