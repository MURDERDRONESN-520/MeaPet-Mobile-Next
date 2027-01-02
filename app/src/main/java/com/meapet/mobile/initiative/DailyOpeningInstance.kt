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

import com.meapet.mobile.opening.OpeningController
import com.meapet.mobile.opening.OpeningOutcome
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.launch

/**
 * 每日开场白实例（M4 收编迁移，A3 事件型实例 + A2 素材/生成模块第二消费者）。
 *
 * 触发从 `MainActivity` 直调改为内核 `InitiativeEvent.AppLaunch` 事件派发；
 * [beatSpec] 返回 null = 纯事件型，不排周期拍。与 `TalkNowInstance` 同次接收 AppLaunch，
 * 同走 [InitiativeKernel.tryDispatch] 闸链（开关 / 作息 / chat-busy / 守卫），
 * 观测行 `beat id=daily_opening result=dispatched|skipped:...`。
 *
 * [awaitReady] 是启动期前置门（日记补记 settle + 统一页/升级页门控全过），不是第二判据：
 * 人裁 2026-12-02「日记先生成落库，开场白后生成并把刚落库的日记作为『昨天的回归』」，
 * 该门归 Activity 拥有、由它在门控完成后 signal，实例只等待；这样内核与实例都不认识 UI 状态。
 * 一天一条守卫仍留 [OpeningController] 私有（[com.meapet.mobile.opening.DailyOpeningRunGuard]），
 * NeedsAck 与 Generated/Fallback 两分支语义、共享 [InitiativeBeatClock] 记账一并留实例私有。
 *
 * 结局经 [onOutcome] 单向投递给 UI（openingStory / reloadHistory / showAckPage），
 * 实例不反向指挥 Activity，符合「模块独立、实例自治」。
 */
class DailyOpeningInstance(
    private val kernel: InitiativeKernel,
    private val controller: OpeningController,
    private val enabled: () -> Boolean,
    private val awaitReady: () -> Deferred<Unit>,
    private val beatClock: InitiativeBeatClock,
    private val scope: CoroutineScope,
    private val onOutcome: (OpeningOutcome) -> Unit,
) : InitiativeInstance {
    override val id = DAILY_OPENING_ID

    override fun beatSpec(): BeatSpec? = null

    override fun isEnabled(): Boolean = enabled()

    override fun events(): List<InitiativeEvent> = listOf(InitiativeEvent.AppLaunch)

    override suspend fun onBeat() = Unit

    override fun onEvent(event: InitiativeEvent) {
        if (event.name != InitiativeEvent.AppLaunch.name) return
        scope.launch {
            awaitReady().await()
            if (kernel.tryDispatch(id) != null) return@launch
            val outcome = controller.runIfNeeded() ?: return@launch
            // 与旧 MainActivity 直调口径一致：Generated 与 Fallback 都算「出声」，
            // 共享 BeatClock 记一笔，talkNow 的 10min 间隔不在开场白刚落地时抢拍。
            if (outcome is OpeningOutcome.Generated || outcome is OpeningOutcome.Fallback) {
                beatClock.mark()
            }
            onOutcome(outcome)
        }
    }

    companion object {
        val DAILY_OPENING_ID = InitiativeId("daily_opening")
    }
}
