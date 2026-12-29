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
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Clock
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset

/**
 * 自发起内核闸链与守卫的纯 JVM 契约钉（M1）。
 *
 * 反证 8（让路规则）与反证 9（熄屏整拍跳过）的**编译期可判死部分**在这里钉：
 * 闸链次序、判据注入形、整拍跳过 = 返回原因且不执行。真机侧的实测读数另见状态根 evidence。
 */
class InitiativeKernelTest {

    private val id = InitiativeId("probe")

    private class Probe(
        private val enabled: () -> Boolean = { true },
        private val gateList: List<InitiativeGate> = emptyList(),
        private val guardList: List<InitiativeGuard> = emptyList(),
    ) : InitiativeInstance {
        override val id = InitiativeId("probe")
        var beats = 0
        override fun isEnabled(): Boolean = enabled()
        override fun gates(): List<InitiativeGate> = gateList
        override fun guards(): List<InitiativeGuard> = guardList
        override suspend fun onBeat() { beats++ }
    }

    private fun kernel(
        chatBusy: () -> Boolean = { false },
        interactive: () -> Boolean = { true },
        scope: CoroutineScope = CoroutineScope(UnconfinedTestDispatcher()),
    ) = InitiativeKernel(chatBusy, interactive, scope)

    @Test
    fun `未注册的 id 不发`() = runTest {
        val k = kernel()
        assertEquals("disabled", k.tryDispatch(InitiativeId("ghost")))
    }

    @Test
    fun `开关关先拦 - skipped disabled`() = runTest {
        val k = kernel()
        k.register(Probe(enabled = { false }))
        assertEquals("disabled", k.tryDispatch(id))
    }

    @Test
    fun `作息闸先于 chat-busy 判定`() = runTest {
        // 熄屏 + API 在途同时成立：观测行记的是**第一个**拦下的闸（闸链依序），即 screen_off。
        val k = kernel(chatBusy = { true })
        k.register(Probe(gateList = listOf(InteractiveGate { false })))
        assertEquals("screen_off", k.tryDispatch(id))
    }

    @Test
    fun `A4 判据 - API 在途让路，不在途不让`() = runTest {
        var busy = true
        val k = kernel(chatBusy = { busy })
        k.register(Probe())
        assertEquals("chat_busy", k.tryDispatch(id))
        busy = false
        // 哪怕聊天页开着（本测试不测 UI 态——判据里没有 UI 态这一格），API 不在途就不拦。
        assertNull(k.tryDispatch(id))
    }

    @Test
    fun `守卫拦下 - skipped quota`() = runTest {
        val k = kernel()
        k.register(Probe(guardList = listOf(FixedGuard("quota"))))
        assertEquals("quota", k.tryDispatch(id))
    }

    @Test
    fun `全放行 - 返回 null 且 pacer 才执行 onBeat`() = runTest {
        val k = kernel()
        val probe = Probe()
        k.register(probe)
        assertNull(k.tryDispatch(id))
        assertEquals(0, probe.beats) // tryDispatch 本身不执行 onBeat（执行权在 pacer）
    }

    @Test
    fun `事件派发只给声明了该事件的实例`() {
        val k = kernel()
        val received = mutableListOf<String>()
        val withEvent = object : InitiativeInstance {
            override val id = InitiativeId("with-event")
            override fun isEnabled() = true
            override fun events() = listOf(InitiativeEvent.AppLaunch)
            override suspend fun onBeat() {}
            override fun onEvent(event: InitiativeEvent) { received.add(event.name) }
        }
        k.register(withEvent)
        k.register(Probe())
        // M2 交付段：dispatch 必须把事件交到声明它的实例（M1 骨架只记日志，onEvent 空实现）。
        k.dispatch(InitiativeEvent.AppLaunch)
        assertEquals(listOf(InitiativeEvent.AppLaunch.name), received)
        // 无匹配实例时同样静默（不预造总线）。
        k.dispatch(InitiativeEvent("nobody-listens"))
        assertEquals(listOf(InitiativeEvent.AppLaunch.name), received)
    }

    private class FixedGuard(private val reason: String) : InitiativeGuard {
        override fun blockReason(): String? = reason
    }
}

/** 守卫语义钉：日上限 / 最小间隔 / 换日重置。 */
class InitiativeGuardsTest {

    private fun fixedClock(date: LocalDate): Clock =
        date.atStartOfDay(ZoneId.of("UTC")).toInstant().let { Clock.fixed(it, ZoneOffset.UTC) }

    @Test
    fun `DailyCapGuard - cap 内放行、满额拦、换日重置`() {
        var day = LocalDate.parse("2026-12-27")
        val guard = DailyCapGuard(cap = { 2 }, clock = Clock.systemDefaultZone())
        assertTrue(guard.attempt())
        assertTrue(guard.attempt())
        assertFalse(guard.attempt())
        // 换日：新守卫配新日 clock → 额度重置
        val nextDay = DailyCapGuard(cap = { 2 }, clock = fixedClock(day.plusDays(1)))
        assertTrue(nextDay.attempt())
    }

    @Test
    fun `DailyCapGuard - cap 是供应者，改设置即生效（I5 契约扩展钉）`() {
        // I5 人裁「日上限要可由用户设置」：cap 走供应者，守卫现读现判。
        var cap = 1
        val guard = DailyCapGuard(cap = { cap }, clock = fixedClock(LocalDate.parse("2026-12-27")))
        assertNull(guard.blockReason())      // 用掉 1/1
        assertEquals("quota", guard.blockReason())
        cap = 2 // 用户在设置页把上限改成 2：同一守卫立刻放行，不需要重建
        assertNull(guard.blockReason())
        assertEquals("quota", guard.blockReason())
    }

    @Test
    fun `DailyCapGuard - blockReason 与 attempt 同口径`() {
        val guard = DailyCapGuard(cap = { 1 }, clock = fixedClock(LocalDate.parse("2026-12-27")))
        assertNull(guard.blockReason())
        assertEquals("quota", guard.blockReason())
    }

    @Test
    fun `MinGapGuard - 间隔内拦、间隔外放行`() {
        var now = 1_000_000L
        val guard = MinGapGuard(minGapMs = 10_000L, nowMs = { now })
        assertNull(guard.blockReason())        // 首拍放行
        now += 5_000L
        assertEquals("min_gap", guard.blockReason()) // 间隔不足（分类与 quota 分开：真机 04:02/04:05 两拍记 skipped:min_gap，daily_cap 键缺席默认 3 而只成功 1 次）
        now += 6_000L
        assertNull(guard.blockReason())        // 距上次放行已 11s
    }

    @Test
    fun `MinGapGuard - 共享槽优先：外部 last 覆盖自有记账（I5 BeatClock 落点钉）`() {
        // talkNow 的 MinGapGuard 读共享 InitiativeBeatClock：开场白刚 mark 过，
        // talkNow 自己的 ownLastBeat 是更早的——判间隔必须看外部那一格。
        var now = 1_000_000L
        var external: Long? = null
        val guard = MinGapGuard(minGapMs = 10_000L, lastBeatMs = { external }, nowMs = { now })
        assertNull(guard.blockReason())        // 首拍放行，own 记为 1_000_000
        now = 1_030_000L                       // 距 own 30s：本应放行
        external = 1_025_000L                  // 但开场白 5s 前刚出声
        assertEquals("min_gap", guard.blockReason()) // 共享槽更近 → 拦
        now = 1_036_000L                       // 距共享槽 11s
        assertNull(guard.blockReason())        // 放行
        external = null                        // 外部清空后回落自有记账
        now = 1_040_000L                       // 距 own(1_036_000) 4s
        assertEquals("min_gap", guard.blockReason())
    }

    @Test
    fun `Peek 闸 - 只判不记，commit 才占格（出声口径守卫钉）`() {
        // I5 用户口径：上限/间隔以「成功出声」为准。dispatch 通过但没出声的拍不占格。
        val cap = DailyCapGuard(cap = { 2 }, clock = fixedClock(LocalDate.parse("2026-12-27")))
        val peek = PeekDailyCapGuard(cap)
        assertNull(peek.blockReason())
        assertNull(peek.blockReason()) // 只判不记：连判多次不变满
        cap.commit()
        cap.commit()
        assertEquals("quota", peek.blockReason()) // 出声两次才满
        val gap = MinGapGuard(minGapMs = 10_000L, nowMs = { 1_000_000L })
        val gapPeek = PeekMinGapGuard(gap)
        assertNull(gapPeek.blockReason())
        assertNull(gapPeek.blockReason()) // 没 commit 就没有「上次」
        gap.commit()
        assertEquals("min_gap", gapPeek.blockReason()) // 与日上限的 quota 分类分开
    }

    @Test
    fun `InteractiveGate - 亮屏放行、熄屏拦`() {
        assertNull(InteractiveGate { true }.blockReason())
        assertEquals("screen_off", InteractiveGate { false }.blockReason())
    }

    @Test
    fun `实例自治 - 注册即上线 撤注册即下线 重排现读 beatSpec`() = runTest {
        val k = InitiativeKernel({ false }, { true }, CoroutineScope(coroutineContext))
        var periodMs = 15_000L
        val auto = object : InitiativeInstance {
            override val id = InitiativeId("auto")
            override fun beatSpec(): BeatSpec = BeatSpec(periodMs, 0L)
            override fun isEnabled(): Boolean = true
            var beats = 0
            override suspend fun onBeat() { beats++ }
        }
        k.register(auto)
        advanceTimeBy(15_001L)
        assertEquals(1, auto.beats)

        // 实例参数变化 → 内核按现读 beatSpec 重排（不认设置键）
        periodMs = 20_000L
        k.reschedule(auto.id)
        advanceTimeBy(15_000L)
        assertEquals(1, auto.beats)
        advanceTimeBy(5_001L)
        assertEquals(2, auto.beats)

        k.unregister(auto.id)
        advanceTimeBy(60_000L)
        assertEquals(2, auto.beats)
        assertEquals("disabled", k.tryDispatch(auto.id))
    }
}
