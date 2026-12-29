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

import android.util.Log
import com.meapet.mobile.chat.ChatMessage
import com.meapet.mobile.chat.ChatRole
import com.meapet.mobile.chat.ConversationManager
import com.meapet.mobile.opening.OpeningSourceRegistry
import kotlinx.coroutines.launch
import java.time.Clock
import java.time.LocalDate

/**
 * 「主动说点什么」实例（self-initiative-system M2，A3 分槽形状的接线组装体）。
 *
 * 实例不发明机制，只组合模块（A0）：
 * - 开关 = `talk_now_enabled`（I4 已裁：出厂默认开，AckGate.TALK_NOW 知情）；
 * - 作息闸 = InteractiveGate（I6：熄屏整拍跳过、不补发）；
 * - 守卫 = DailyCapGuard（I5：`talk_now_daily_cap` 默认 3，供应者实时读，改设置即生效）
 *   + MinGapGuard（I5：10min 常量——不建可调键，人裁原话只对上限要求可调）；
 * - 触发 = 周期模块 schedule（I1：出厂 30min±5min，设置页可调）+ 叠 AppLaunch（I1：必须存在
 *   且可选，默认开）；
 * - 素材 = 开场白素材聚合 [OpeningSourceRegistry]（I2：注册制、就地升格——ChatRecencySource
 *   已注册，两消费者天然成立，聚合文件零改动）；
 * - 生成 = [TalkNowGenerator]（API 一段话；无本地兜底——没素材就不说）；
 * - 呈现 = [TalkNowPresenter]（I3 路由：窗开走气泡/TTS、App 前台走页内、其余走通知 private）；
 * - 落历史 = 无条件先落（I6：消息即普通消息，进历史、天然续聊）。
 *
 * AppLaunch 叠用与开场白的让位（I1「同刻撞车由 I5 守卫吸收」的装配裁决）：
 * 开场白启用时 AppLaunch 归开场白语义（热启动弹开场白），talkNow 让位——
 * talkNow 是开场白关着时 AppLaunch 的补位。周期拍与开场白同刻撞车由共享 BeatClock 的
 * MinGapGuard 吸收（开场白成功/兜底分支 mark）。
 *
 * 无实质输入（只剩日期时间格）不发 API——与开场白「无实质输入不发请求」同口径的派生默认，
 * 低打扰 + 不空烧 API。
 */
class TalkNowInstance(
    private val kernel: InitiativeKernel,
    private val scope: kotlinx.coroutines.CoroutineScope,
    private val registry: OpeningSourceRegistry,
    private val generator: TalkNowGenerator,
    private val conversationManager: ConversationManager,
    private val presenter: TalkNowPresenter,
    private val beatClock: InitiativeBeatClock,
    private val settings: TalkNowSettings,
    private val clock: Clock = Clock.systemDefaultZone(),
) : InitiativeInstance {

    /** talkNow 设置面的形状（装配侧注 SettingsManager 的现读函数，实例不认 SettingsManager 本体）。 */
    class TalkNowSettings(
        val enabled: () -> Boolean,
        val onLaunch: () -> Boolean,
        val dailyCap: () -> Int,
        /** 开场白是否启用——AppLaunch 让位判据（开场白开着时事件归开场白）。 */
        val openingEnabled: () -> Boolean,
        /** 周期节拍参数（I1：出厂 30min±5min，设置页可调；实例自带、现读即生效）。 */
        val intervalSec: () -> Int,
        val jitterSec: () -> Int,
    )

    private val dailyCapGuard = DailyCapGuard(cap = settings.dailyCap, clock = clock)
    private val minGapGuard = MinGapGuard(minGapMs = MIN_GAP_MS, lastBeatMs = beatClock::lastBeatMs)

    override val id = TALK_NOW_ID

    override fun beatSpec(): BeatSpec = BeatSpec(
        periodMs = settings.intervalSec() * 1000L,
        jitterMaxMs = settings.jitterSec() * 1000L,
    )

    override fun isEnabled(): Boolean = settings.enabled()

    override fun gates(): List<InitiativeGate> = listOf(InteractiveGate(kernel::screenInteractive))

    // 两条守卫都走「只判不记」闸（M2 收口审查的口径修正，决策日志登记）：
    // I5 的「每天主动说话次数上限」「最小间隔」都以**成功出声**为准——素材空 / 生成失败
    // 的拍没出声，不占额度、不缩短间隔。记账统一在 runBeat 成功分支：
    // dailyCapGuard.commit() + beatClock.mark()（共享槽即 MinGap 的外部记账）。
    override fun guards(): List<InitiativeGuard> =
        listOf(PeekDailyCapGuard(dailyCapGuard), PeekMinGapGuard(minGapGuard))

    override fun events(): List<InitiativeEvent> = listOf(InitiativeEvent.AppLaunch)

    override suspend fun onBeat() {
        runBeat(source = "cycle")
    }

    /**
     * AppLaunch 事件（I1：叠用且可选）。开场白启用时让位——同一次热启动不抢开场白的语义；
     * 收到后走与周期拍同一道闸链（tryDispatch），低打扰口径不因「事件触发」而豁免。
     */
    override fun onEvent(event: InitiativeEvent) {
        if (event.name != InitiativeEvent.AppLaunch.name) return
        if (!settings.enabled() || !settings.onLaunch()) return
        if (settings.openingEnabled()) {
            Log.d(InitiativeKernel.TAG, "beat id=${id.value} result=skipped:opening_takes_launch")
            return
        }
        scope.launch {
            if (kernel.tryDispatch(id) != null) return@launch
            runBeat(source = "launch")
        }
    }

    private suspend fun runBeat(source: String) {
        val material = registry.collect(LocalDate.now(clock))
        // 除日期时间格外是否有内容——与开场白 hasSubstantiveInput 同一判据的复制
        // （OpeningController.kt；M4 抽取时可合并进素材层，M2 不提前抽象）。
        val substantive = material.sections.any { section -> section.any { it.label != "日期时间" } }
        if (!substantive) {
            // 只剩日期时间格：不发 API、不硬凑（派生默认，见类 KDoc）。
            Log.d(InitiativeKernel.TAG, "beat id=${id.value} source=$source result=skipped:no_material")
            return
        }
        when (val generation = generator.generate(material)) {
            is TalkNowGeneration.Generated -> {
                val message = ChatMessage(role = ChatRole.assistant, content = generation.text)
                // I6：先落历史（无条件）——可见与否、走哪条通道是路由的事。
                conversationManager.addMessage(message)
                val channel = presenter.present(message)
                // 成功出声才记账：日上限一格 + 共享 BeatClock（MinGap 的外部记账槽）。
                dailyCapGuard.commit()
                beatClock.mark()
                Log.d(InitiativeKernel.TAG, "present id=${id.value} channel=$channel ok source=$source")
            }
            TalkNowGeneration.NeedsAck ->
                // 防御路径：闸（enabled && acked）未开 → 不发请求。统一知情页正常已挡在前面。
                Log.d(InitiativeKernel.TAG, "present id=${id.value} skipped:needs_ack")
            is TalkNowGeneration.Failed ->
                // 失败静默（约束）：talkNow 没有兜底问好可退（兜底是开场白的已裁语义）。
                Log.w(InitiativeKernel.TAG, "present id=${id.value} channel=generator fail", generation.error)
        }
    }

    companion object {
        val TALK_NOW_ID = InitiativeId("talk_now")
        /** I5 已裁：最小间隔 10min（常量，不建可调键）。 */
        const val MIN_GAP_MS = 10L * 60_000L
    }
}
