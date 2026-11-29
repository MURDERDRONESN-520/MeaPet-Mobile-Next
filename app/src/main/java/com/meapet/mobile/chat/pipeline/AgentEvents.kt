package com.meapet.mobile.chat.pipeline

/**
 * live agent events（对齐 DSH `agent events` 事件与 `core/scope` 注册原语）。
 *
 * DSH 语义：turn/step 事件是 live 扩展点，携带进行中的 turn；listener 同步观察，
 * waterfall（agent/request 等）才需要 next() 委托。Scope 拥有注册集合，dispose 一次释放。
 *
 * 本仓是单 agent 手机端：scope key 用 turnId（per-turn 可见），也可为 null 表全局。
 */
enum class AgentEventKind {
    TURN_STARTED, TURN_ENDED,
    STEP_STARTED, STEP_ENDED,
    VISIBLE_FRAGMENT, CONTEXT_USAGE,
}

data class AgentEvent(
    val kind: AgentEventKind,
    val turnId: String?,
    val payload: Any? = null,
    val ts: Long = System.currentTimeMillis(),
)

/** 注册作用域：拥有它订阅的 listener，dispose 一次全释放（DSH Scope.dispose 语义）。 */
class AgentScope(val key: String?) {
    private val disposers = mutableListOf<() -> Unit>()

    fun subscribe(bus: AgentEventBus, listener: (AgentEvent) -> Unit) {
        disposers += bus.subscribe(key, listener)
    }

    fun dispose() {
        disposers.forEach { it() }
        disposers.clear()
    }
}

/** 同步事件总线：emit 按注册顺序分发；某 listener 抛错不影响其余（错误一等公民，不炸主链路）。 */
class AgentEventBus {
    private data class Subscription(val scopeKey: String?, val listener: (AgentEvent) -> Unit)
    private val subscriptions = mutableListOf<Subscription>()

    /** 返回退订函数；scope 用它管理生命周期。 */
    fun subscribe(scopeKey: String?, listener: (AgentEvent) -> Unit): () -> Unit {
        val sub = Subscription(scopeKey, listener)
        subscriptions += sub
        return { subscriptions.remove(sub) }
    }

    fun emit(event: AgentEvent) {
        subscriptions.toList().forEach { sub ->
            if (sub.scopeKey == null || sub.scopeKey == event.turnId) {
                runCatching { sub.listener(event) }
            }
        }
    }

    fun subscriberCount(): Int = subscriptions.size
}
