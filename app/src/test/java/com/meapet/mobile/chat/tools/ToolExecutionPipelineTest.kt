package com.meapet.mobile.chat.tools

import com.meapet.mobile.chat.pipeline.SessionEventKind
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 受保护工具执行（DSH core/tools）：一条输入一条 outcome、abort skipped、错误归一化。 */
class ToolExecutionPipelineTest {
    private fun call(id: String) = ToolCall(id, "web_search", "{}")

    @Test
    fun `成功批次每输入一条outcome且事件按序`() = runTest {
        val events = mutableListOf<Pair<SessionEventKind, String>>()
        val result = DefaultToolExecutionPipeline().executeBatch(
            calls = listOf(call("a"), call("b")),
            dispatch = { "result-${it.id}" },
            onEvent = { kind, _, content -> events += kind to content },
        )
        assertEquals(listOf("result-a", "result-b"), result.outcomes.map { it.content })
        assertTrue(result.concluded)
        assertEquals(
            listOf(SessionEventKind.TOOL_CALL, SessionEventKind.TOOL_RESULT,
                SessionEventKind.TOOL_CALL, SessionEventKind.TOOL_RESULT),
            events.map { it.first },
        )
    }

    @Test
    fun `abort后剩余调用全部skipped且码为ABORTED_BEFORE_DISPATCH`() = runTest {
        var dispatched = 0
        val result = DefaultToolExecutionPipeline().executeBatch(
            calls = listOf(call("a"), call("b"), call("c")),
            dispatch = { dispatched++; "ok" },
            isAborted = { dispatched >= 1 },
        )
        assertEquals(3, result.outcomes.size) // 一条输入一条 outcome（含 skipped）
        assertEquals(ToolOutcomeStatus.SUCCESS, result.outcomes[0].status)
        assertEquals(listOf(ToolOutcomeStatus.SKIPPED, ToolOutcomeStatus.SKIPPED),
            result.outcomes.drop(1).map { it.status })
        assertEquals(ToolErrorCodes.ABORTED_BEFORE_DISPATCH, result.outcomes[1].errorCode)
        assertEquals(1, dispatched) // skipped 的没有执行
        assertFalse(result.concluded)
    }

    @Test
    fun `工具抛异常归一化为ERROR且不中断批次`() = runTest {
        val result = DefaultToolExecutionPipeline().executeBatch(
            calls = listOf(call("a"), call("b")),
            dispatch = { if (it.id == "a") error("boom") else "ok" },
        )
        assertEquals(ToolOutcomeStatus.ERROR, result.outcomes[0].status)
        assertEquals(ToolErrorCodes.TOOL_OUTCOME_UNKNOWN, result.outcomes[0].errorCode)
        assertTrue(result.outcomes[0].content.contains("boom"))
        assertEquals(ToolOutcomeStatus.SUCCESS, result.outcomes[1].status) // 后续仍执行
        assertFalse(result.concluded)
    }
}
