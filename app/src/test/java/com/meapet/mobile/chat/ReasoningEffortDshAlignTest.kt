package com.meapet.mobile.chat

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 推理档位的 DSH 对齐判定（reasoning-effort-dsh-align）。
 *
 * DSH `adapter.ts:432 resolveReasoningLevel`：按当前模型校验档位，不支持即不发（本地拒绝）。
 * 我方老三键存 wire 值，切模型可能残留非法 wire → 撞 400 `Unsupported parameter(s): 'reasoning'`。
 * [ChatService.resolveEffortWire] 是这段语义的纯函数，本测试逐条钉住。
 */
class ReasoningEffortDshAlignTest {

    @Test
    fun `合法wire原样发`() {
        // GLM-5.3 声明 max→max；用户选 max，wire 合法
        assertEquals("max", ChatService.resolveEffortWire("max", listOf("", "low", "medium", "max")))
    }

    @Test
    fun `非法wire归off不发`() {
        // 切模型残留旧 wire（如 "high"），新模型合法集合无此值 → DSH 口径不发
        assertEquals("", ChatService.resolveEffortWire("high", listOf("", "low", "medium", "max")))
    }

    @Test
    fun `空wire即off恒放行`() {
        // off→omit reasoning option，与 DSH profileOptions 同语义
        assertEquals("", ChatService.resolveEffortWire("", listOf("", "low", "medium")))
        assertEquals("", ChatService.resolveEffortWire("", emptyList()))
    }

    @Test
    fun `模型无档位表时任何wire归off`() {
        // effortsFor 返回空 → 任何非空 wire 都不合法（模型未声明 reasoning）
        assertEquals("", ChatService.resolveEffortWire("max", emptyList()))
    }
}
