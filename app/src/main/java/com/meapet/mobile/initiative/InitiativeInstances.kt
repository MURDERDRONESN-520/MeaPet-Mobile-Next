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

package com.meapet.mobile.initiative

/**
 * M1 空实例（设计稿 M 阶段「kernel + pacer + 闸链 + 观测 + 一个空实例」的那一格）。
 *
 * 用途 = 把内核、闸链、节拍与观测行在真机立成读数（反证 1 的 `beat id=…` 行由它产出），
 * 不产出任何用户可见的东西：无素材、无生成、无呈现。
 *
 * 开关说明：I4（键名与默认开/opt-in）是**真裁格**，按第八层推迟令在 M2 接 talkNow 时裁——
 * M1 不预设设置键，这里恒放行，KDoc 记着这一格欠着。
 * 作息闸 = A4 第 2 位的 InteractiveGate（判据由内核实时提供），先落这一格以证明闸链在位。
 */
class NoopInstance(private val kernel: InitiativeKernel) : InitiativeInstance {
    override val id = NOOP_ID

    override fun beatSpec(): BeatSpec = BeatSpec(periodMs = 60_000L, jitterMaxMs = 10_000L)

    override fun isEnabled(): Boolean = true

    override fun gates(): List<InitiativeGate> = listOf(InteractiveGate(kernel::screenInteractive))

    override suspend fun onBeat() {
        // 空实例：什么都不做。这一拍的存在由内核观测行记录（beat … result=dispatched）。
    }

    companion object {
        val NOOP_ID = InitiativeId("noop")
    }
}
