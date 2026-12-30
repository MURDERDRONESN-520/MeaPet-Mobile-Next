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
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.times
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever

/** M4 开场白实例纯 JVM 契约：事件触发、就绪门、闸链、BeatClock 记账、结局单向投递。 */
class DailyOpeningInstanceTest {

    private fun fixture(
        enabled: () -> Boolean = { true },
        chatBusy: () -> Boolean = { false },
        ready: CompletableDeferred<Unit> = CompletableDeferred<Unit>().also { it.complete(Unit) },
        scope: CoroutineScope = CoroutineScope(UnconfinedTestDispatcher()),
    ): Fixture {
        val kernel = InitiativeKernel(chatBusy, { true }, scope)
        val controller = mock<OpeningController>()
        val clock = InitiativeBeatClock { 42L }
        val outcomes = mutableListOf<OpeningOutcome>()
        val inst = DailyOpeningInstance(
            kernel = kernel,
            controller = controller,
            enabled = enabled,
            awaitReady = { ready },
            beatClock = clock,
            scope = scope,
            onOutcome = { outcomes.add(it) },
        )
        kernel.register(inst)
        return Fixture(kernel, controller, clock, outcomes, inst, ready)
    }

    private class Fixture(
        val kernel: InitiativeKernel,
        val controller: OpeningController,
        val clock: InitiativeBeatClock,
        val outcomes: MutableList<OpeningOutcome>,
        val inst: DailyOpeningInstance,
        val ready: CompletableDeferred<Unit>,
    )

    @Test
    fun `纯事件型：不排周期拍、AppLaunch 触发并投递结局`() = runTest {
        val f = fixture()
        assertNull(f.inst.beatSpec())
        assertEquals(listOf(InitiativeEvent.AppLaunch), f.inst.events())
        whenever(f.controller.runIfNeeded()).thenReturn(OpeningOutcome.Generated("早上好"))
        f.kernel.dispatch(InitiativeEvent.AppLaunch)
        assertEquals(listOf(OpeningOutcome.Generated("早上好")), f.outcomes)
        assertEquals(42L, f.clock.lastBeatMs())
    }

    @Test
    fun `就绪门前不跑，signal 后跑（日记先 settle）`() = runTest {
        val ready = CompletableDeferred<Unit>()
        val f = fixture(ready = ready)
        whenever(f.controller.runIfNeeded()).thenReturn(OpeningOutcome.Generated("晚上好"))
        f.kernel.dispatch(InitiativeEvent.AppLaunch)
        verify(f.controller, never()).runIfNeeded()
        assertTrue(f.outcomes.isEmpty())
        ready.complete(Unit)
        assertEquals(listOf(OpeningOutcome.Generated("晚上好")), f.outcomes)
    }

    @Test
    fun `闸链拦截：开关关与 chat_busy 均不跑、不记账`() = runTest {
        val disabled = fixture(enabled = { false })
        disabled.kernel.dispatch(InitiativeEvent.AppLaunch)
        verify(disabled.controller, never()).runIfNeeded()
        assertNull(disabled.clock.lastBeatMs())

        val busy = fixture(chatBusy = { true })
        busy.kernel.dispatch(InitiativeEvent.AppLaunch)
        verify(busy.controller, never()).runIfNeeded()
        assertNull(busy.clock.lastBeatMs())
        assertTrue(busy.outcomes.isEmpty())
    }

    @Test
    fun `Generated 与 Fallback 记 BeatClock，NeedsAck 不记`() = runTest {
        for (outcome in listOf(OpeningOutcome.Generated("a"), OpeningOutcome.Fallback("b"))) {
            val f = fixture()
            whenever(f.controller.runIfNeeded()).thenReturn(outcome)
            f.kernel.dispatch(InitiativeEvent.AppLaunch)
            assertEquals(listOf(outcome), f.outcomes)
            assertEquals(42L, f.clock.lastBeatMs())
        }
        val ack = fixture()
        whenever(ack.controller.runIfNeeded()).thenReturn(OpeningOutcome.NeedsAck)
        ack.kernel.dispatch(InitiativeEvent.AppLaunch)
        assertEquals(listOf(OpeningOutcome.NeedsAck), ack.outcomes)
        assertNull(ack.clock.lastBeatMs())
    }

    @Test
    fun `撤回注册后不再接 AppLaunch；同日已跑返回 null 不投递`() = runTest {
        val f = fixture()
        whenever(f.controller.runIfNeeded()).thenReturn(null)
        f.kernel.dispatch(InitiativeEvent.AppLaunch)
        assertTrue(f.outcomes.isEmpty())
        assertNull(f.clock.lastBeatMs())

        f.kernel.unregister(DailyOpeningInstance.DAILY_OPENING_ID)
        whenever(f.controller.runIfNeeded()).thenReturn(OpeningOutcome.Generated("不会投递"))
        f.kernel.dispatch(InitiativeEvent.AppLaunch)
        // 注册前那一拍算 1 次；撤注册后 dispatch 不再触达 controller。
        verify(f.controller, times(1)).runIfNeeded()
        assertTrue(f.outcomes.isEmpty())
    }
}
