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
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 周期识屏实例收编（M3）的纯 JVM 契约钉。
 *
 * 钉住旧循环 `FloatingLive2dService.startAutoScreenLoop` 的四格语义在迁移后不丢：
 * 开关关整拍跳过、熄屏整拍跳过、API 在途让路、放行才执行呈现通道；
 * 参数现读、id 稳定、cancel 幂等（退场撤场时调用）。
 */
class CycleScreenInstanceTest {

    private fun fixture(
        enabled: () -> Boolean = { true },
        interactive: () -> Boolean = { true },
        chatBusy: () -> Boolean = { false },
        intervalSec: () -> Int = { 150 },
        jitterSec: () -> Int = { 5 },
        onBeat: suspend () -> Unit = {},
    ): Triple<InitiativeKernel, CycleScreenInstance, () -> Int> {
        var beats = 0
        val kernel = InitiativeKernel(chatBusy, interactive, CoroutineScope(UnconfinedTestDispatcher()))
        val inst = CycleScreenInstance(
            kernel = kernel,
            settings = CycleScreenInstance.CycleScreenSettings(enabled, intervalSec, jitterSec),
            onBeatAction = { beats++; onBeat() },
        ).also { kernel.register(it) }
        return Triple(kernel, inst, { beats })
    }

    @Test
    fun `开关关整拍跳过 disabled 且不执行呈现`() = runTest {
        val (kernel, inst, beats) = fixture(enabled = { false })
        assertEquals("disabled", kernel.tryDispatch(inst.id))
        assertEquals(0, beats())
    }

    @Test
    fun `熄屏整拍跳过 screen_off 且不执行呈现`() = runTest {
        val (kernel, inst, beats) = fixture(interactive = { false })
        assertEquals("screen_off", kernel.tryDispatch(inst.id))
        assertEquals(0, beats())
    }

    @Test
    fun `API 在途让路 chat_busy 且不执行呈现`() = runTest {
        val (kernel, inst, beats) = fixture(chatBusy = { true })
        assertEquals("chat_busy", kernel.tryDispatch(inst.id))
        assertEquals(0, beats())
    }

    @Test
    fun `放行才执行呈现通道 且开关与参数现读`() = runTest {
        var enabled = true
        var interval = 150
        var jitter = 5
        val (kernel, inst, beats) = fixture(
            enabled = { enabled },
            intervalSec = { interval },
            jitterSec = { jitter },
        )
        assertEquals(150, inst.settings.intervalSec())
        assertEquals(5, inst.settings.jitterSec())
        assertEquals(BeatSpec(150_000L, 5_000L), inst.beatSpec())
        assertNull(kernel.tryDispatch(inst.id))
        inst.onBeat() // 闸放行后由 pacer 驱动呈现通道（此处直接调用钉通道接线）
        assertEquals(1, beats())
        interval = 120
        jitter = 10
        assertEquals(120, inst.settings.intervalSec())
        assertEquals(10, inst.settings.jitterSec())
        assertEquals(BeatSpec(120_000L, 10_000L), inst.beatSpec())
        interval = 10
        jitter = -3
        assertEquals(BeatSpec(30_000L, 0L), inst.beatSpec()) // 下限沿用旧循环
        enabled = false
        assertEquals("disabled", kernel.tryDispatch(inst.id))
        assertEquals(1, beats())
    }

    @Test
    fun `周期模块随内核注册即排程 unregister 幂等`() = runTest {
        val (kernel, inst, _) = fixture()
        val pacer = kernel.pacer
        assertTrue(!pacer.isInFlight(inst.id))
        kernel.unregister(inst.id)
        kernel.unregister(inst.id) // /quit 与撤注册幂等重叠
        assertEquals("cycle_screen", inst.id.value)
    }
}
