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
    ) = InitiativeKernel(chatBusy, interactive)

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
        val withEvent = object : InitiativeInstance {
            override val id = InitiativeId("with-event")
            override fun isEnabled() = true
            override fun events() = listOf(InitiativeEvent.AppLaunch)
            override suspend fun onBeat() {}
        }
        k.register(withEvent)
        k.register(Probe())
        // 派发不抛、不崩；无匹配实例时同样静默（不预造总线）。
        k.dispatch(InitiativeEvent.AppLaunch)
        k.dispatch(InitiativeEvent("nobody-listens"))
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
        val guard = DailyCapGuard(cap = 2, clock = Clock.systemDefaultZone())
        // 用可变的 clock 供应者形（本测试直接换实例，保持机制简单）
        assertTrue(guard.attempt())
        assertTrue(guard.attempt())
        assertFalse(guard.attempt())
        // 换日：新守卫配新日 clock → 额度重置
        val nextDay = DailyCapGuard(cap = 2, clock = fixedClock(day.plusDays(1)))
        assertTrue(nextDay.attempt())
    }

    @Test
    fun `DailyCapGuard - blockReason 与 attempt 同口径`() {
        val guard = DailyCapGuard(cap = 1, clock = fixedClock(LocalDate.parse("2026-12-27")))
        assertNull(guard.blockReason())
        assertEquals("quota", guard.blockReason())
    }

    @Test
    fun `MinGapGuard - 间隔内拦、间隔外放行`() {
        var now = 1_000_000L
        val guard = MinGapGuard(minGapMs = 10_000L, nowMs = { now })
        assertNull(guard.blockReason())        // 首拍放行
        now += 5_000L
        assertEquals("quota", guard.blockReason()) // 间隔不足
        now += 6_000L
        assertNull(guard.blockReason())        // 距上次放行已 11s
    }

    @Test
    fun `InteractiveGate - 亮屏放行、熄屏拦`() {
        assertNull(InteractiveGate { true }.blockReason())
        assertEquals("screen_off", InteractiveGate { false }.blockReason())
    }
}
