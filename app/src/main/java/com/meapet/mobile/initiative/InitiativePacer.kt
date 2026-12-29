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

package com.meapet.mobile.initiative

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap
import kotlin.random.Random

/**
 * 周期模块（触发侧模范，A1）。节拍算法 = 现值基准进模块：
 * `next = periodMs + U(-jitterMax, +jitterMax)`，读法与现 `FloatingLive2dService.startAutoScreenLoop`
 * 一致（`Random.nextLong(-p, p+1)`，即 `x±U(0,P)`，下限 coerce 保留）。
 *
 * 契约保证（A1「待认可」项，推导稿已签字）：
 * - **per-instance 单拍在途**：上一拍 onBeat 未返回则本拍跳过并记 skipped:inflight——
 *   在途归模块、不归消费者（模块契约含「不并发」保证）。
 * - **失败静默**：onBeat 异常 = catch + log，不断拍链。
 * - **不管**：开关（实例）、作息（内核闸链）、日上限（守卫）、进程存活（保活系统）。
 */
class InitiativePacer(
    private val scope: CoroutineScope,
    private val tryDispatch: suspend (InitiativeId) -> String?,
    private val minPeriodMs: Long = 15_000L,
) {
    private val loops = ConcurrentHashMap<InitiativeId, Job>()
    private val inFlight = ConcurrentHashMap<InitiativeId, Boolean>()

    /**
     * 起一条节拍；重复 schedule(id) 视为替换。起停即时生效。
     * 闸链由内核 [InitiativeKernel.tryDispatch] 以函数槽注入——本模块不认识内核与具体实例，
     * 只管节拍与在途（签名 = A1 钉死的契约形 `schedule(id, periodMs, jitterMaxMs, onBeat)`，不私改）。
     */
    fun schedule(id: InitiativeId, periodMs: Long, jitterMaxMs: Long, onBeat: suspend () -> Unit) {
        cancel(id)
        loops[id] = scope.launch {
            while (isActive) {
                val jitter = if (jitterMaxMs > 0) Random.nextLong(-jitterMaxMs, jitterMaxMs + 1) else 0L
                delay((periodMs + jitter).coerceAtLeast(minPeriodMs))
                val reason = tryDispatch(id)
                if (reason != null) continue // 整拍跳过：不排队、不补发（I6）
                if (inFlight.putIfAbsent(id, true) != null) {
                    // 与内核闸链同口径的模块级兜底：正常情况下 onBeat 串行于本循环，
                    // 此格防御的是 schedule 替换竞态等异常形（skipped:inflight 观测行）。
                    logSkip(id, "inflight")
                    continue
                }
                try {
                    onBeat()
                } catch (t: Throwable) {
                    // 失败静默（约束）：只留一行 log，不断拍链。
                    android.util.Log.w(InitiativeKernel.TAG, "beat id=${id.value} onBeat failed (silent)", t)
                } finally {
                    inFlight.remove(id)
                }
            }
        }
    }

    fun cancel(id: InitiativeId) {
        loops.remove(id)?.cancel()
        inFlight.remove(id)
    }

    /** 在途判据（单测面）：onBeat 执行中为真。 */
    fun isInFlight(id: InitiativeId): Boolean = inFlight.containsKey(id)

    private fun logSkip(id: InitiativeId, reason: String) {
        android.util.Log.d(InitiativeKernel.TAG, "beat id=${id.value} result=skipped:$reason")
    }
}
