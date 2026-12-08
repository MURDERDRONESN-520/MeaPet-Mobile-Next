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

package com.meapet.mobile.chat.pipeline

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** live agent events + scope（对齐 DSH agent events firehose 与 Scope.dispose）。 */
class AgentEventsTest {
    @Test
    fun `scope过滤turnId且dispose后不再收到`() {
        val bus = AgentEventBus()
        val seen = mutableListOf<String>()
        val scope = AgentScope("turn-1")
        scope.subscribe(bus) { seen += "${it.kind}:${it.turnId}" }
        val globalSeen = mutableListOf<String>()
        bus.subscribe(null) { globalSeen += it.kind.name }

        bus.emit(AgentEvent(AgentEventKind.TURN_STARTED, "turn-1"))
        bus.emit(AgentEvent(AgentEventKind.TURN_STARTED, "turn-2")) // 不同 scope 不收
        assertEquals(listOf("TURN_STARTED:turn-1"), seen)
        assertEquals(2, globalSeen.size) // 全局订阅收到全部

        scope.dispose()
        bus.emit(AgentEvent(AgentEventKind.TURN_ENDED, "turn-1"))
        assertEquals(1, seen.size) // dispose 后不再收到
        assertEquals(1, bus.subscriberCount())
    }

    @Test
    fun `单个listener抛错不影响其余`() {
        val bus = AgentEventBus()
        val reached = mutableListOf<String>()
        bus.subscribe(null) { error("listener boom") }
        bus.subscribe(null) { reached += it.kind.name }
        bus.emit(AgentEvent(AgentEventKind.VISIBLE_FRAGMENT, "t"))
        assertEquals(listOf("VISIBLE_FRAGMENT"), reached)
    }
}
