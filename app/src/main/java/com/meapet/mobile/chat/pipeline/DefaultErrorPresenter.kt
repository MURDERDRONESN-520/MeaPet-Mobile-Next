package com.meapet.mobile.chat.pipeline

/** ErrorPresenter 默认实现：失败分类 → 用户可见文案（classifier 已生成友好文案，此处直通）。 */
class DefaultErrorPresenter : ErrorPresenter {
    override fun present(outcome: RequestOutcome.Failure): String = outcome.message
}
