package com.meapet.mobile.chat.pipeline

/**
 * TurnGuard 默认实现：把现有 turn 槽位包装为以 TurnInput 为唯一输入的守卫。
 *
 * 行为口径保持我方现状：新消息取消在途（不排队）——排队实现另案，但输入类型已是 TurnInput。
 * 通过回调注入实际 claim/release/cancel（由 ChatService 提供），便于独立验收。
 */
class DefaultTurnGuard(
    private val onClaim: (TurnInput) -> Boolean,
    private val onRelease: () -> Unit,
    private val onCancel: (String?) -> Unit,
) : TurnGuard {
    private var active = false

    override fun claim(input: TurnInput): Boolean {
        if (active) onCancel("new input preempts active turn")
        active = onClaim(input)
        return active
    }

    override fun release() {
        active = false
        onRelease()
    }

    override fun cancel(reason: String?) = onCancel(reason)

    override val isActive: Boolean get() = active
}
