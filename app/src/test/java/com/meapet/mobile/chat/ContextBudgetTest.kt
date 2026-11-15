package com.meapet.mobile.chat

import com.meapet.mobile.chat.ContextBudget.Reason
import com.meapet.mobile.chat.ContextBudget.Verdict
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/**
 * 预算公式（照 DeepSeek Harness 的 `threshold = min(W×0.8, W−O−headroom)`）。
 *
 * 钉的是两件事：**两个上界谁在起作用**，以及**装不下时报错而不是悄悄给一个能用的数**——
 * 静默缩水的预算，症状是"它突然什么都不记得了"，没人会往设置那格想。
 */
class ContextBudgetTest {

    private fun threshold(w: Int, o: Int): Int =
        (ContextBudget.thresholdTokens(w, o) as? Verdict.Ok)?.thresholdTokens
            ?: throw AssertionError("被判非法：W=$w O=$o")

    @Test
    fun bigWindowIsCappedByRatio() {
        // W=1_000_000、O=4096：0.8 那条更紧
        assertEquals(800_000, threshold(1_000_000, 4_096))
    }

    @Test
    fun smallWindowIsCappedByOutputReserve() {
        // W=8192、O=6000：W−O−headroom 比 0.8W 更紧
        val t = threshold(8_192, 6_000)
        assertEquals(8_192 - 6_000 - (8_192 * 0.1f).toInt().coerceAtLeast(512), t)
    }

    /** 预留吃掉窗口时判非法，而不是给一个刚好能跑的数。 */
    @Test
    fun reserveEatingTheWindowIsRejected() {
        val reason = ContextBudget.validate(4_096, 4_000)
        assertEquals(Reason.TooSmallForOutputReserve, reason)
        assertNotNull(ContextBudget.thresholdTokens(4_096, 4_000) as? Verdict.Rejected)
    }

    @Test
    fun unsetWindowIsRejectedRatherThanGuessed() {
        assertEquals(Reason.WindowUnset, ContextBudget.validate(0, 4_096))
        assertEquals(Reason.WindowUnset, ContextBudget.validate(-1, 4_096))
    }

    @Test
    fun defaultsPassValidation() {
        assertNull(ContextBudget.validate(32_768, 4_096), "出厂默认值必须自己过得去")
        // 32k 窗口上是**预留那条**更紧：min(0.8W=26214, W−O−headroom=25396)
        assertEquals(25_396, threshold(32_768, 4_096))
    }
}
