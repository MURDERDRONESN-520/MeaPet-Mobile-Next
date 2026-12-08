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
