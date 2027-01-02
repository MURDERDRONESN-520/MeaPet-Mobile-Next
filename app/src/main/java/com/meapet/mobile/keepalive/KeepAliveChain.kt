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
import android.os.SystemClock
import android.util.Log

/**
 * Background 在场的闹钟自续链（骨架；反证 2 的实测对象）。
 *
 * 形状：一拍醒来 → 计数 log → 排下一拍。不引 WorkManager（`DiaryBackfill.kt:58` 立场维持，
 * 除非实测证明闹钟链不够）。Doze 下的真实漂移由反证 2 数出来——读数是**频率**结论不是
 * **有无**结论（第十九层：电池豁免非前提，低频即基线）。
 *
 * 所有权在 `PetKeepAlive`（不是 Service）——反证 1 实测（12-25，HyperOS）：boot 路径
 * `startForeground()` 被系统连拒（bg restriction），MIUI SmartPower 按 idle 撤服
 * （Stopping service due to app idle，+78s）；链若随服务 onDestroy 撤销，低频基线随之死。
 * 在场基线挂在链上，FGS 只是可选增益：release（注册集清空）才撤链。
 *
 * 间隔基准沿用周期识屏口径（150s ± 5s），下限 15s——与 `FloatingLive2dService` 的
 * `x±U(0,P)` 同款，避免两系统各造一套节拍措辞。
 */
class KeepAliveChain(
    private val context: Context,
    /** 骨架默认 150s ± 5s（对齐周期识屏现值口径）；反证 2 后随读数调。 */
    private val periodMs: Long = 150_000L,
    private val jitterMs: Long = 5_000L,
) {
    private val alarmManager: AlarmManager =
        context.getSystemService(Context.ALARM_SERVICE) as AlarmManager

    /** 排下一拍（幂等：同 requestCode + FLAG_UPDATE_CURRENT，重复排 = 替换，不叠拍）。 */
    fun scheduleNext() {
        val next = periodMs + (Math.random() * jitterMs).toLong()
        val triggerAt = SystemClock.elapsedRealtime() + next
        val pending = alarmIntent() ?: return
        // setExactAndAllowWhileIdle：Doze 下最不被推迟的一档；推迟多少正是反证 2 要数的。
        // 实测（12-25，HyperOS/SDK35）：无 SCHEDULE_EXACT_ALARM/USE_EXACT_ALARM 时 setExact
        // 抛 SecurityException——如实退 inexact 不崩；inexact 的实得频率 = 反证 2 现值。
        runCatching {
            alarmManager.setExactAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, triggerAt, pending)
        }.onFailure {
            Log.w(TAG, "exact alarm 被拒（${it.message}），退回 inexact")
            alarmManager.set(AlarmManager.ELAPSED_REALTIME_WAKEUP, triggerAt, pending)
        }
        Log.d(TAG, "chain scheduled next=+${next}ms")
    }

    /** 撤链（注册集清空 = 最后一个 release 时调用；服务被系统 idle 撤服不撤链）。 */
    fun cancel() {
        alarmIntent()?.let { alarmManager.cancel(it) }
        Log.d(TAG, "chain cancelled")
    }

    private fun alarmIntent(): PendingIntent? {
        val intent = Intent(context, KeepAliveBootReceiver::class.java).setAction(ACTION_BEAT)
        // 固定 requestCode：幂等覆盖。接收侧不修改 intent，IMMUTABLE。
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
    }
}
