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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 辅助小模块独立验收：PromptAssembler / TurnGuard。 */
class HelperModulesTest {

    @Test
    fun `PromptAssembler装配人设+工具hint+记忆`() {
        val p = DefaultPromptAssembler().assemble("人设", "工具说明", "记忆段")
        assertTrue(p.contains("人设"))
        assertTrue(p.contains("工具说明"))
        assertTrue(p.contains("记忆段"))
    }

    @Test
    fun `PromptAssembler首次systemUpdates返回完整prompt`() {
        assertEquals(listOf("人设"), DefaultPromptAssembler().systemUpdates("人设", null))
        assertTrue(DefaultPromptAssembler().systemUpdates("人设", "人设").isEmpty())
    }

    @Test
    fun `TurnGuard以TurnInput为输入且turn边界互斥`() {
        val canceled = mutableListOf<String?>()
        val guard = DefaultTurnGuard(
            onClaim = { true },
            onRelease = {},
            onCancel = { canceled += it },
        )
        assertTrue(guard.claim(TurnInput("第一条")))
        assertTrue(guard.isActive)
        // 真排队（人裁 2026-11-30）：dispatcher 串行认领，turn 未释放时重复 claim 被拒，
        // 不取消在途、也不抢占——排队由 TurnInbox 负责，不在守卫里做。
        assertFalse(guard.claim(TurnInput("第二条", TurnInput.Source.INBOX, "claim-2")))
        assertTrue(canceled.isEmpty())
        guard.release()
        assertTrue(guard.claim(TurnInput("第二条", TurnInput.Source.INBOX, "claim-2")))
        guard.cancel("user clear")
        assertEquals(1, canceled.size)
        assertEquals("user clear", canceled[0])
    }

    @Test
    fun `TurnGuard释放后isActive为false`() {
        val guard = DefaultTurnGuard(onClaim = { true }, onRelease = {}, onCancel = {})
        guard.claim(TurnInput("x"))
        guard.release()
        assertFalse(guard.isActive)
    }
}
