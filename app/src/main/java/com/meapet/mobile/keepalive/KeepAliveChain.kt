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

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.SystemClock
import android.util.Log

/**
 * Background 在场的闹钟自续链（骨架；反证 2 的实测对象）。
 *
 * 形状：一拍醒来 → 心跳 log → 排下一拍。不引 WorkManager（`DiaryBackfill.kt:58` 立场维持，
 * 除非实测证明闹钟链不够）。Doze 下的真实漂移由反证 2 数出来——读数是**频率**结论不是
 * **有无**结论（第十九层：电池豁免非前提，低频即基线）。
 *
 * 唤醒落点是本包自己的 [KeepAliveBootReceiver]（BOOT 与 ALARM 共用一条入口，行为一致：
 * 无窗时把在场需求恢复到注册表并起 FGS 心跳）。间隔基准沿用周期识屏口径（145–155s 随机抖动），
 * 下限 15s——与 `FloatingLive2dService` 的 `x±U(0,P)` 同款，避免两系统各造一套节拍措辞。
 */
class KeepAliveChain(
    private val context: Context,
    /** 骨架默认 150s ± 5s（对齐周期识屏现值口径）；反证 2 后随读数调。 */
    private val periodMs: Long = 150_000L,
    private val jitterMs: Long = 5_000L,
) {
    private val alarmManager: AlarmManager =
        context.getSystemService(Context.ALARM_SERVICE) as AlarmManager

    /** 排下一拍（幂等：同 requestCode 覆盖旧闹钟，不存在叠拍）。 */
    fun scheduleNext() {
        val next = periodMs + jitterMs.let { (Math.random() * it).toLong() }
        val triggerAt = SystemClock.elapsedRealtime() + next
        val pending = alarmIntent()
        if (pending == null) return
        // setExactAndAllowWhileIdle：Doze 下最不被推迟的一档；推迟多少正是反证 2 要数的
        runCatching {
            alarmManager.setExactAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, triggerAt, pending)
        }.onFailure {
            // API 31+ 无 SCHEDULE_EXACT_ALARM 类权限时 setExact 抛异常——如实降级不崩，
            // inexact 是骨架兜底；它暴露「精确闹钟要不要权限」这一 K1b 事实。
            Log.w(TAG, "exact alarm 被拒（${it.message}），退回 inexact")
            alarmManager.set(AlarmManager.ELAPSED_REALTIME_WAKEUP, triggerAt, pending)
        }
        Log.d(TAG, "chain scheduled next=+${next}ms")
    }

    /** 撤链（注册集清空时调用）。 */
    fun cancel() {
        alarmIntent()?.let { alarmManager.cancel(it) }
        Log.d(TAG, "chain cancelled")
    }

    private fun alarmIntent(): PendingIntent? {
        val intent = Intent(context, KeepAliveBootReceiver::class.java).setAction(ACTION_BEAT)
        // 固定 requestCode 0：幂等覆盖。FLAG_MUTABLE 不需要——接收侧不修改 intent。
        return PendingIntent.getBroadcast(
            context,
            REQUEST_CODE,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    companion object {
        const val TAG = "KeepAliveChain"
        const val ACTION_BEAT = "com.meapet.mobile.keepalive.action.BEAT"
        private const val REQUEST_CODE = 7001

        /** 接收侧共用的起链判定：BootReceiver 收到 BOOT 或 BEAT 都走这里。 */
        fun handleWakeup(context: Context) {
            val app = context.applicationContext as? com.meapet.mobile.app.MeaPetApplication ?: return
            val registry = app.container.keepAliveRegistry
            if (!registry.hasAny()) {
                // 声明不残留（审阅点③）：进程新起时注册本是空的；boot 广播到达不代表有人要在场。
                // 骨架阶段无持久化需求——无窗在场的「需求恢复」归 self-initiative 接线时落
                // （它的 acquire 时机 = kernel.start()，见 M 阶段），这里只数到达性。
                Log.d(TAG, "wakeup: registry empty, no demand")
                return
            }
            KeepAliveService.startFromWakeup(context)
        }
    }
}
