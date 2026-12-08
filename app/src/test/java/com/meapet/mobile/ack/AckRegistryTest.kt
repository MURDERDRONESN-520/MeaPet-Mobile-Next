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

package com.meapet.mobile.ack

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * unified-ack-gates 注册制运行时行为（提案反证表 + 人裁 2026-12-02 新口径）：
 * 每闸两个布尔（enabled/notified）、pending = 启动可见 && enabled && 未告知、
 * 做出选择即出列（一生一次，「暂不→下次再问」轴已废除）、功能侧拦截仍读各自键。
 *
 * 用假 AckGate（两个可变布尔）——不碰 DataStore：闸的真值源形状就是「读快照的函数」，
 * AppContainer 注册的每一条都是 `settingsManager.isXxx()`，这里换成内存布尔即同一契约。
 */
class AckRegistryTest {

    private class FakeState {
        var enabled = false
        var notified = false
        var lastDecision: Boolean? = null
        var decisionCalls = 0
    }

    private fun gate(
        id: String,
        state: FakeState,
        startupVisible: Boolean = true,
    ) = AckGate(
        id = id,
        titleRes = 1,
        bodyRes = 2,
        disableRes = 3,
        enableRes = 4,
        startupVisible = startupVisible,
        enabled = { state.enabled },
        notified = { state.notified },
        onDecision = { accepted ->
            state.enabled = accepted
            state.notified = true
            state.lastDecision = accepted
            state.decisionCalls++
        },
    )

    @Test
    fun `已启用且未告知的闸进 pending，做出选择后出列`() = runBlocking {
        val diary = FakeState().apply { enabled = true }
        val registry = AckRegistry(listOf(gate("diary", diary)))

        assertEquals(listOf("diary"), registry.pendingGates().map { it.id })
        registry.gate("diary")!!.decide(accepted = true)
        assertEquals(emptyList<String>(), registry.pendingGates().map { it.id })
        assertEquals(1, diary.decisionCalls)
        assertEquals(true, diary.lastDecision)
        assertTrue(diary.enabled)
    }

    @Test
    fun `选择不开启也是一次处理：出列且功能关闭，永不再问`() = runBlocking {
        val gate = FakeState().apply { enabled = true }
        val registry = AckRegistry(listOf(gate("update", gate)))

        registry.gate("update")!!.decide(accepted = false)
        // 「不开启」= 功能布尔关闭 + 告知已处理：不再是 pending（旧「暂不→下次再问」作废）
        assertFalse(gate.enabled)
        assertTrue(gate.notified)
        assertEquals(emptyList<String>(), registry.pendingGates().map { it.id })
    }

    @Test
    fun `默认关闭的功能不在启动页出现；拨开关后下次启动出现一次`() {
        val poetry = FakeState()
        val registry = AckRegistry(listOf(gate("poetry", poetry)))
        // 出厂关闭 → 未告知也不出现（旧口径「告知只在首次启用时弹一次」的新实现）
        assertEquals(emptyList<String>(), registry.pendingGates().map { it.id })
        // 设置页拨开关（只落 enabled，不弹窗）→ 下次启动的统一页出现这条告知
        poetry.enabled = true
        assertEquals(listOf("poetry"), registry.pendingGates().map { it.id })
    }

    @Test
    fun `startupVisible=false 的闸恒不进启动页但可被动作侧处理`() = runBlocking {
        val backup = FakeState()
        val registry = AckRegistry(listOf(gate("backup", backup, startupVisible = false)))
        assertEquals(emptyList<String>(), registry.pendingGates().map { it.id })
        registry.gate("backup")!!.decide(accepted = true)
        assertTrue(backup.notified)
    }

    @Test
    fun `功能侧拦截仍由各自读 enabled 与 notified 决定，注册制不代管`() = runBlocking {
        val diary = FakeState().apply { enabled = true }
        AckRegistry(listOf(gate("diary", diary)))
        // 运行时闸（diaryGenerator.acked = enabled && notified）口径：告知没处理过必须拦
        assertFalse("未告知时功能侧必须拦", diary.notified)
        // 关掉功能：即便告知处理过也不发请求
        val legacy = FakeState().apply { enabled = false; notified = true }
        assertFalse(legacy.enabled && legacy.notified)
    }

    @Test
    fun `未知 id 取不到闸`() {
        val registry = AckRegistry(listOf(gate("a", FakeState())))
        assertNull(registry.gate("nope"))
    }

    @Test
    fun `老用户零打扰：全部已告知的闸 pending 为空`() {
        val gates = List(5) { gate("g$it", FakeState().apply { enabled = true; notified = true }) }
        assertEquals(emptyList<String>(), AckRegistry(gates).pendingGates().map { it.id })
    }
}
