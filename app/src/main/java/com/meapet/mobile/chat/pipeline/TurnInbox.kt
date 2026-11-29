package com.meapet.mobile.chat.pipeline

import kotlinx.coroutines.channels.Channel
import java.util.concurrent.atomic.AtomicInteger

/**
 * inbox 排队（对齐 DSH `core/inbox.ts` 的 `next-turn` 列表）。
 *
 * 语义：enqueue 入队尾，claim 是**纯取出**（不带 canceled outcome），clear 丢弃尚未认领的项。
 * 内存实现——进程死亡不恢复（DSH 从 append-only event log 恢复，见提案差异注明）。
 */
interface TurnInbox<T> {
    fun enqueue(item: T)
    /** 认领队首；队列空时挂起等待，enqueue 唤醒。 */
    suspend fun claim(): T
    /** 取出并丢弃所有未认领项（调用方负责给它们的等待方一个终态，避免永久挂起）。 */
    fun drainCleared(): List<T>
    fun clear() { drainCleared() }
    val pendingCount: Int
}

/** FIFO 内存 inbox；Channel 保证串行与 FIFO，AtomicInteger 仅用于 UI 的 pendingCount 观察。 */
class InMemoryTurnInbox<T> : TurnInbox<T> {
    private val channel = Channel<T>(Channel.UNLIMITED)
    private val pending = AtomicInteger(0)

    override fun enqueue(item: T) {
        if (channel.trySend(item).isSuccess) pending.incrementAndGet()
    }

    override suspend fun claim(): T = channel.receive().also { pending.decrementAndGet() }

    override fun drainCleared(): List<T> {
        // 只丢未认领项；已被 dispatcher 认领的当前 turn 由调用方 cancelActiveTurn 处理。
        val dropped = mutableListOf<T>()
        while (true) {
            val item = channel.tryReceive().getOrNull() ?: break
            pending.decrementAndGet()
            dropped += item
        }
        return dropped
    }

    override val pendingCount: Int get() = pending.get().coerceAtLeast(0)
}
