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

package com.meapet.mobile.keepalive

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.ConcurrentHashMap

/**
 * pet-keepalive-system（2026-12-25 裁定链，状态根 working/pet-keepalive-system.md）。
 *
 * 契约推导稿（第十七层）的落码：`acquire/release` 是第十二层注册制（「谁要用就注册下」）的字面展开；
 * 输入是「在场需求」不是机制指令（第十三层：保活按「桌宠在不在」决策、不知道有哪些发起实例）；
 * `kind` 恰两值（消费者清单现值：窗 = 桌宠的脸；无窗在场）；`restart` 槽 per-consumer
 * （窗侧 NotSticky 的 Ayagami 理由在册，不能系统一刀切）。
 */

/** 在场需求的两形态：携窗（桌宠的脸）或无窗。新 kind 须出现新的真实存在面才加——不预造。 */
enum class KeepAliveKind { WithWindow, Background }

/** 该消费者被系统杀后的重启语义声明（窗侧维持 NotSticky；保活服务自身取值随 K1b 读数落）。 */
enum class RestartPolicy { NotSticky, Sticky }

/** 消费者标识。值须稳定可日志聚合（观测行按它数拍）。 */
@JvmInline
value class KeepAliveConsumerId(val value: String)

/** 一条在场需求：形态 + 重启语义。 */
data class KeepAliveDemand(val kind: KeepAliveKind, val restart: RestartPolicy)

/**
 * 在场需求注册表（纯逻辑，可单测）。
 *
 * 记账形 = **状态声明式**（审阅点③钉的需求：「最后一个在场需求撤回后机器才下线，且声明不得在
 * 消费者已死时残留」）：声明只活在内存、随进程生死——进程被杀即清零，不存在残留；boot 后由
 * 各消费者重新 acquire，机器按当时的注册集决策。引用计数式被此需求直接排除（计数可残留）。
 *
 * 同 consumerId 重复 [acquire] 视为更新（覆盖 kind/restart），不计数——更新语义让
 * 「窗开着、形态变了」这类场景无需先 release。
 */
class KeepAliveRegistry(
    private val onDemandChange: (active: Set<KeepAliveConsumerId>) -> Unit = {},
) {
    private val demands = ConcurrentHashMap<KeepAliveConsumerId, KeepAliveDemand>()

    /**
     * 活动集的 StateFlow 投影（M 迁移 12-26：音乐侧 `onBackgroundPlaybackCheck` 的在场输入源）。
     * 判据要订阅「桌宠在不在」这个状态而不是各入口接线（16:21:59 口径），StateFlow 是唯一
     * 可 collect 的形；只在活动集真变化时发新值，重复 acquire（更新）不重发。
     */
    private val _active = MutableStateFlow<Set<KeepAliveConsumerId>>(emptySet())
    val active: StateFlow<Set<KeepAliveConsumerId>> = _active.asStateFlow()

    private fun publishActive() {
        val snapshot = activeConsumers()
        if (snapshot != _active.value) _active.value = snapshot
    }

    fun acquire(consumerId: KeepAliveConsumerId, kind: KeepAliveKind, restart: RestartPolicy) {
        demands[consumerId] = KeepAliveDemand(kind, restart)
        publishActive()
        onDemandChange(activeConsumers())
    }

    fun release(consumerId: KeepAliveConsumerId) {
        if (demands.remove(consumerId) != null) {
            publishActive()
            onDemandChange(activeConsumers())
        }
    }

    fun activeConsumers(): Set<KeepAliveConsumerId> = demands.keys.toSet()

    fun demandsSnapshot(): Map<KeepAliveConsumerId, KeepAliveDemand> = demands.toMap()

    /** 机器下线判据：注册集空 = 无人在场需求。 */
    fun hasAny(): Boolean = !demands.isEmpty()
}
