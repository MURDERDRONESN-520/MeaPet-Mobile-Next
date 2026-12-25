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

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 注册表纯逻辑单测（pet-keepalive-system 骨架）。
 * 钉的是审阅点③「最后一个在场需求撤回后机器才下线，且声明不得残留」在内存态的语义：
 * 状态声明式记账（非计数）——同 consumerId 重复 acquire = 更新；release 幂等；
 * 空集 = 下线判据。
 */
class KeepAliveRegistryTest {

    @Test
    fun `acquire 更新不计数 同 consumerId 覆盖 kind 与 restart`() {
        val registry = KeepAliveRegistry()
        registry.acquire(KeepAliveConsumerId("overlay"), KeepAliveKind.WithWindow, RestartPolicy.NotSticky)
        registry.acquire(KeepAliveConsumerId("overlay"), KeepAliveKind.WithWindow, RestartPolicy.NotSticky)
        val snapshot = registry.demandsSnapshot()
        assertEquals(1, snapshot.size)
        assertEquals(RestartPolicy.NotSticky, snapshot.getValue(KeepAliveConsumerId("overlay")).restart)

        registry.acquire(KeepAliveConsumerId("overlay"), KeepAliveKind.Background, RestartPolicy.Sticky)
        assertEquals(1, registry.demandsSnapshot().size)
        assertEquals(KeepAliveKind.Background, registry.demandsSnapshot().getValue(KeepAliveConsumerId("overlay")).kind)
    }

    @Test
    fun `多消费者共存 各自独立 release`() {
        val registry = KeepAliveRegistry()
        val overlay = KeepAliveConsumerId("overlay")
        val initiative = KeepAliveConsumerId("initiative")
        registry.acquire(overlay, KeepAliveKind.WithWindow, RestartPolicy.NotSticky)
        registry.acquire(initiative, KeepAliveKind.Background, RestartPolicy.Sticky)
        assertTrue(registry.hasAny())
        assertEquals(setOf(overlay, initiative), registry.activeConsumers())

        registry.release(overlay)
        assertTrue(registry.hasAny())
        assertEquals(setOf(initiative), registry.activeConsumers())

        registry.release(initiative)
        assertFalse(registry.hasAny())
    }

    @Test
    fun `release 幂等 未知 id 不抛不出变更回调`() {
        var changes = 0
        val registry = KeepAliveRegistry { changes++ }
        registry.release(KeepAliveConsumerId("ghost"))
        assertEquals(0, changes)
        registry.acquire(KeepAliveConsumerId("a"), KeepAliveKind.Background, RestartPolicy.Sticky)
        assertEquals(1, changes)
        registry.release(KeepAliveConsumerId("a"))
        assertEquals(2, changes)
        registry.release(KeepAliveConsumerId("a"))
        // 第二次 release 无实际移除 → 不触发回调
        assertEquals(2, changes)
    }

    @Test
    fun `需求变更回调收到的是变更后的活动集`() {
        val seen = mutableListOf<Set<KeepAliveConsumerId>>()
        val registry = KeepAliveRegistry { active -> seen.add(active) }
        val a = KeepAliveConsumerId("a")
        val b = KeepAliveConsumerId("b")
        registry.acquire(a, KeepAliveKind.WithWindow, RestartPolicy.NotSticky)
        registry.acquire(b, KeepAliveKind.Background, RestartPolicy.Sticky)
        registry.release(a)
        assertEquals(listOf(setOf(a), setOf(a, b), setOf(b)), seen)
    }
}
