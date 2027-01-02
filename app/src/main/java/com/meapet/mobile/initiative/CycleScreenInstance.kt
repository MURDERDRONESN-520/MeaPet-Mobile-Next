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

/**
 * 周期识屏实例（self-initiative M3 收编迁移；A3 分槽形状）。
 *
 * 旧宿主 `FloatingLive2dService.startAutoScreenLoop` 退役：节拍由 [InitiativePacer] 统一供拍，
 * 熄屏由内核 [InteractiveGate] 拦（A4 第 2 位 `skipped:screen_off`），在途由 pacer 单拍在途
 * 吸收（`skipped:inflight`），失败静默沿用。开关 = 既有 `screen_auto_trigger_enabled`（A4 第 1 位
 * `skipped:disabled`）；节拍参数 = 既有 `screen_recognition_interval_sec` / `_jitter_sec`
 * （下限 30s / 拍间隔下限 15s 由 pacer `minPeriodMs` 兜住），参数在实例、改设置即重排。
 *
 * 呈现通道仍走 `FloatingLive2dService`（气泡/TTS 不动对外行为），故本实例只持一个函数槽，
 * 不持有 Service 引用；宿主退化为呈现通道，实例生命周期归自发起系统。
 */
class CycleScreenInstance(
    private val kernel: InitiativeKernel,
    val settings: CycleScreenSettings,
    private val onBeatAction: suspend () -> Unit,
) : InitiativeInstance {
    override val id = CYCLE_SCREEN_ID

    override fun beatSpec(): BeatSpec = BeatSpec(
        periodMs = settings.intervalSec().coerceAtLeast(30) * 1000L,
        jitterMaxMs = settings.jitterSec().coerceAtLeast(0) * 1000L,
    )

    override fun isEnabled(): Boolean = settings.enabled()

    override fun gates(): List<InitiativeGate> = listOf(InteractiveGate(kernel::screenInteractive))

    override suspend fun onBeat() = onBeatAction()

    /** 参数与开关全在实例（A0/第七层），由装配侧现读。 */
    data class CycleScreenSettings(
        val enabled: () -> Boolean,
        val intervalSec: () -> Int,
        val jitterSec: () -> Int,
    )

    companion object {
        val CYCLE_SCREEN_ID = InitiativeId("cycle_screen")
    }
}
