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
    fun `TurnGuard以TurnInput为输入且新输入取消在途`() {
        val canceled = mutableListOf<String?>()
        val guard = DefaultTurnGuard(
            onClaim = { true },
            onRelease = {},
            onCancel = { canceled += it },
        )
        assertTrue(guard.claim(TurnInput("第一条")))
        assertTrue(guard.isActive)
        // 我方口径：新消息取消在途（不排队）
        guard.claim(TurnInput("第二条", TurnInput.Source.INBOX, "claim-2"))
        assertEquals(1, canceled.size)
        assertTrue(canceled[0]!!.contains("preempts"))
    }

    @Test
    fun `TurnGuard释放后isActive为false`() {
        val guard = DefaultTurnGuard(onClaim = { true }, onRelease = {}, onCancel = {})
        guard.claim(TurnInput("x"))
        guard.release()
        assertFalse(guard.isActive)
    }
}
