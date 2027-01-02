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
 * 闸与守卫的形状（A4 闸链：任一拦截 = 整拍跳过 + log，被闸拍不排入队列——I6）。
 */

/** 作息闸：实例声明（A4 第 2 位）。blockReason = 进观测行的 skipped 原因（如 screen_off）。 */
interface InitiativeGate {
    /** null = 放行；非 null = 拦截（原因进观测行 skipped:<reason>）。 */
    fun blockReason(): String?
}

/**
 * 熄屏闸（A4：`PowerManager.isInteractive`，复用 `ScreenCaptureGuard` 先例）。
 * 判据函数注入（内核提供实时读数），不在闸里持 Context——闸可单测。
 */
class InteractiveGate(private val isInteractive: () -> Boolean) : InitiativeGate {
    override fun blockReason(): String? = if (!isInteractive()) "screen_off" else null
}

/** 守卫（A4 第 4 位）：日上限 / 最小间隔。 */
interface InitiativeGuard {
    /** null = 放行。 */
    fun blockReason(): String?
}

/** 事件型触发的形状（A3：现需两种、按现需再加，不预造通用事件总线）。 */
data class InitiativeEvent(val name: String) {
    companion object {
        /** 开场白「热启动」语义保真用（M4 迁移点：MainActivity 直调改 kernel 派发）。 */
        val AppLaunch = InitiativeEvent("app_launch")
    }
}
