/*
 * Copyright 2026 FlexiAtom
 *
 * SPDX-License-Identifier: Apache-2.0
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
*/

package com.meapet.mobile.chat.pipeline

/**
 * TurnGuard 默认实现（DSH `turnBoundaryOf(session)` / `agent.ts:332 turn/start` 的边界守卫）。
 *
 * 职责：把"认领一个输入 → 占用 turn 槽位 → 释放/取消"三段语义收在一处，
 * 由 ChatService 的 inbox dispatcher 驱动。排队本身在 TurnInbox；本守卫只管
 * **当前 turn 边界**，故 dispatcher 串行认领时 active 恒为单实例。
 *
 * 通过回调注入实际动作（ChatService 提供），便于 Fake 独立验收。
 */
class DefaultTurnGuard(
    private val onClaim: (TurnInput) -> Boolean = { true },
    private val onRelease: () -> Unit = {},
    private val onCancel: (String?) -> Unit = {},
) : TurnGuard {
    private var active = false

    override fun claim(input: TurnInput): Boolean {
        if (active) return false // 同一时刻只一个 turn（dispatcher 串行，正常不发生）
        active = onClaim(input)
        return active
    }

    override fun release() {
        active = false
        onRelease()
    }

    override fun cancel(reason: String?) {
        onCancel(reason)
        // 取消只结束当前 turn；队列保留（DSH keepInbox 语义）。
        active = false
    }

    override val isActive: Boolean get() = active
}
