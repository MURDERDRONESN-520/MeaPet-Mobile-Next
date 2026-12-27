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

import android.util.Log
import java.util.concurrent.ConcurrentHashMap

/**
 * 桌宠自发起系统内核（self-initiative-system A0）。
 *
 * 薄内核 = 调度器 + 注册表 + 仲裁闸链 + 观测。无实例参数、不知具体实例（A0）；
 * 被闸拍 = 整拍跳过、无队列（I6 的「不攒不补发」在调度面的落点——这里连队列都不设）。
 * 依赖单向：内核 → 保活系统（消费者接线见 AppContainer.warmUp，本文件不引用 keepalive）。
 */

/** 发起实例标识。值须稳定可日志聚合（观测行按它数拍）。 */
@JvmInline
value class InitiativeId(val value: String)

/**
 * 分槽接口的实例形状（A3 已裁：分槽、统一实例——依据 DSH「能力边界清晰」）。
 * 实例不发明机制，只组合模块（A0）；M2 的 talkNow 按 A3 形状扩槽。
 */
interface InitiativeInstance {
    val id: InitiativeId

    /** 实例自带开关（第七层：每实例自带，无系统总闸）。 */
    fun isEnabled(): Boolean

    /**
     * 实例声明的作息闸（A4 第 2 位）。返回 null = 放行；非 null = 拦截原因（进观测行）。
     * chat-busy 让路闸与守卫在内核/守卫层，不在这里——实例只声明自己的作息。
     */
    fun gates(): List<InitiativeGate> = emptyList()

    /** 守卫（A4 第 4 位）：日上限 / 最小间隔。返回 null = 放行。 */
    fun guards(): List<InitiativeGuard> = emptyList()

    /** 一拍：过闸后执行（素材→生成→呈现的组装体；M1 空实例 = 只留观测行）。 */
    suspend fun onBeat()

    /** 事件型触发（A3：kernel.subscribe；现需两种、不预造总线——现落 AppLaunch）。 */
    fun events(): List<InitiativeEvent> = emptyList()

    /**
     * 事件到达（M2 补全的交付段：M1 骨架只记派发日志、没有把事件交到实例，
     * 决策日志登记「补 M1 骨架而非为实例改契约」）。事件执行与否由实例自决——
     * 派发 ≠ 调度（A3）；实例若要低打扰，自己在回调里过 [tryDispatch] 闸链。
     */
    fun onEvent(event: InitiativeEvent) {}
}

/**
 * 内核。注册表内存态、随进程生死（声明不残留——同保活注册表的形）。
 * start 只起内核侧登记与事件派发骨架；节拍由实例经 [pacer] 自己 schedule（A1）。
 */
class InitiativeKernel(
    private val chatBusy: () -> Boolean,
    private val isScreenInteractive: () -> Boolean,
) {
    private val instances = ConcurrentHashMap<InitiativeId, InitiativeInstance>()
    private var started = false

    fun start() {
        if (started) return
        started = true
        Log.d(TAG, "kernel started: ${instances.size} instance(s) registered")
    }

    fun register(instance: InitiativeInstance) {
        instances[instance.id] = instance
        Log.d(TAG, "registered id=${instance.id.value}")
    }

    /** 事件派发（A3）：派给声明了该事件的实例。派发 ≠ 调度——事件型实例自己决定收到后做什么。 */
    fun dispatch(event: InitiativeEvent) {
        instances.values.forEach { inst ->
            if (inst.events().any { it.name == event.name }) {
                Log.d(TAG, "dispatch event=${event.name} id=${inst.id.value}")
                inst.onEvent(event)
            }
        }
    }

    /**
     * 拍入口（观测口径 = 设计稿「观测」节，每拍一行）：
     * `beat id=… result=dispatched|skipped:<disabled|screen_off|chat_busy|quota|min_gap|inflight>`。
     * 闸链依序 = 开关 → 实例作息闸（含 InteractiveGate）→ chat-busy → 守卫；任一拦截 = 整拍跳过。
     * 返回 null = 放行，[InitiativePacer] 据此调用 [InitiativeInstance.onBeat]。
     */
    suspend fun tryDispatch(id: InitiativeId): String? {
        val inst = instances[id] ?: return logSkip(id, "disabled") // 未注册 = 不发
        if (!inst.isEnabled()) return logSkip(id, "disabled")
        inst.gates().forEach { gate ->
            gate.blockReason()?.let { return logSkip(id, it) }
        }
        if (chatBusy()) return logSkip(id, "chat_busy")
        inst.guards().forEach { guard ->
            guard.blockReason()?.let { return logSkip(id, it) }
        }
        Log.d(TAG, "beat id=${id.value} result=dispatched")
        return null
    }

    /** 节拍密度联动的内核闸（A4 第 2 位先例形 InteractiveGate）：熄屏整拍跳过、不排队列（I6）。 */
    fun screenInteractive(): Boolean = isScreenInteractive()

    private fun logSkip(id: InitiativeId, reason: String): String {
        Log.d(TAG, "beat id=${id.value} result=skipped:$reason")
        return reason
    }

    companion object {
        const val TAG = "InitiativeKernel"
    }
}
