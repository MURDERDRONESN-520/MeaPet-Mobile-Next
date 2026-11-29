package com.meapet.mobile.chat.pipeline

import com.meapet.mobile.chat.ChatUiState
import com.meapet.mobile.chat.live
import com.meapet.mobile.chat.withLive
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** ResultProjector 的 durable/live 分层独立验收（对齐 DSH settle-then-commit）。 */
class ResultProjectorTest {

    @Test
    fun `Assistant先落durable再发live`() = runTest {
        val order = mutableListOf<String>()
        val projector = DefaultResultProjector(
            persist = { _, _ -> order += "persist" },
            live = { projection, _ -> order += "live:${projection.assistantText}" },
        )
        projector.project(HandledResult.Assistant("你好", promptTokens = 3), "t1")
        assertEquals(listOf("persist", "live:你好"), order)
    }

    @Test
    fun `错误不落durable只发live`() = runTest {
        var persistCalled = false
        var live: LiveProjection? = null
        val projector = DefaultResultProjector(
            persist = { _, _ -> persistCalled = true },
            live = { p, _ -> live = p },
        )
        projector.project(HandledResult.Error("401", com.meapet.mobile.chat.pipeline.FailureKind.HTTP_4XX), "t1")
        assertTrue(!persistCalled)
        assertEquals("401", live?.error)
        assertNull(live?.assistantText)
    }

    @Test
    fun `落库失败时live不收到成功投影`() = runTest {
        var liveCalled = false
        val projector = DefaultResultProjector(
            persist = { _, _ -> error("Room 写失败") },
            live = { _, _ -> liveCalled = true },
        )
        val thrown = runCatching { projector.project(HandledResult.Assistant("x"), "t1") }.exceptionOrNull()
        assertTrue(thrown != null)
        assertTrue(!liveCalled)
    }

    @Test
    fun `LiveUiState边界映射只碰瞬时字段`() {
        val durable = ChatUiState(
            messages = listOf(),
            isLoading = true,
            error = "boom",
            notice = "注意",
            isCompacting = true,
        )
        val live = durable.live()
        assertTrue(live.isLoading)
        assertEquals("boom", live.error)
        assertEquals("注意", live.notice)
        assertTrue(live.isCompacting)
        val restored = durable.withLive(live.copy(isLoading = false, error = null))
        assertTrue(!restored.isLoading)
        assertNull(restored.error)
        assertEquals("注意", restored.notice) // durable 之外的 live 字段保留
    }
}
