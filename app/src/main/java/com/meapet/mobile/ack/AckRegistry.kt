package com.meapet.mobile.ack

/**
 * 知情闸注册表（unified-ack-gates）：集中持有全部闸，算「本轮启动该展示的」=
 * 启动可见 && 功能已启用 && 告知没处理过。
 *
 * 老用户零打扰口径：notified 读既有 DataStore 键，处理过的闸不再进 pending；
 * 默认关闭的功能没启用就不出现（首开不 nag 一件用户没用的事）。
 * 每条闸一生只在统一页出现一次——不存在「下次打开再问」。
 */
class AckRegistry(private val gates: List<AckGate>) {

    fun pendingGates(): List<AckGate> =
        gates.filter { it.startupVisible && it.enabled() && !it.notified() }

    fun gate(id: String): AckGate? = gates.find { it.id == id }
}
