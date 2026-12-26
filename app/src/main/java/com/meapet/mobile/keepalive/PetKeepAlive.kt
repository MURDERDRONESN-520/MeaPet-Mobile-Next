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

import android.content.Context
import android.content.Intent
import android.util.Log

/**
 * 桌宠保活系统对外的边界（契约推导稿的全形落码；挂 `AppContainer`，与 initiativeKernel 平级装配
 * ——self-initiative A5：`chatService` 之后两兄弟）。
 *
     * 消费者只表达在场需求（[acquire]/[release]），机器起停由注册集仲裁：
     * 注册集从空变非空 → 起保活机器（FGS）+ arm 在场基线链；从非空变空 → [release] 才撤链与机器。
     * M 迁移（12-26）已落：窗侧 `start/stop` 三处改接为 acquire/release（`WINDOW_CONSUMER`），
     * 音乐内核起播/释放成对登记（`MUSIC_CONSUMER`）；窗降为纯渲染宿主，常驻前台只剩这台机器。
 *
 * 判红⑤（反证 1 实测 12-25，Redmi/HyperOS）定案的落码：**链的所有权在这里，不在 Service**。
 * boot 路径 `startForeground()` 被系统连拒（bg restriction），MIUI SmartPower 按 idle 撤服
 * （+78s）——若链随服务 `onDestroy` 撤销，低频在场基线一并死。在场基线挂在闹钟链上，
 * FGS 只是可选增益：服务起不起成、被不被撤，都不影响链的存活。
 */
class PetKeepAlive(private val context: Context) {

    /** 在场基线链（所有权在此——判红⑤）。lazy：只有注册集非空过才真正建链。 */
    private val chain: KeepAliveChain by lazy { KeepAliveChain(context) }

    val registry: KeepAliveRegistry = KeepAliveRegistry { active ->
        if (active.isEmpty()) {
            // 最后一个 release：撤链 + 撤机器。这是链被撤的唯一出口（声明不残留的镜像）。
            Log.d(TAG, "registry empty → chain cancelled, machine down")
            chain.cancel()
            context.stopService(Intent(context, KeepAliveService::class.java))
        } else {
            // 空→非空：先 arm 链（在场基线不等 FGS），再尝试起机器。
            Log.d(TAG, "registry has ${active.size} demand(s) → chain armed, machine start requested")
            chain.scheduleNext()
            KeepAliveService.startIfNeeded(context)
        }
    }

    fun acquire(consumerId: KeepAliveConsumerId, kind: KeepAliveKind, restart: RestartPolicy) {
        registry.acquire(consumerId, kind, restart)
    }

    fun release(consumerId: KeepAliveConsumerId) {
        registry.release(consumerId)
    }

    /**
     * BOOT 唤醒路径（反证 1）。boot 冷启后注册表必为空（声明不残留）：
     * DEBUG 构建在此**同步**恢复骨架需求——判红④修复保持「acquire 赶在 warmUp 异步之前、
     * 先起机器抬优先级」（voice 22:37:59 的 ROM 生存事实）；判红⑤修复：恢复需求只是恢复
     * 需求，链立即 arm，FGS 成败由系统裁定、不拖累链。
     * release 构建无真实消费者 → 不起机器（不留假在场），这一行 log 本身就是反证 1 的判定行。
     */
    fun onBootWakeup() {
        if (!com.meapet.mobile.BuildConfig.DEBUG) {
            Log.d(TAG, "boot wakeup: registry empty, no demand (非 DEBUG 构建不建骨架需求)")
            return
        }
        if (registry.hasAny()) {
            // warmUp 的异步 acquire 已抢跑（App 刚被拉起过），不重复。
            Log.d(TAG, "boot wakeup: demand already present, re-arming chain only")
            chain.scheduleNext()
            return
        }
        acquire(SKELETON_CONSUMER, KeepAliveKind.Background, RestartPolicy.Sticky)
    }

    /**
     * 闹钟链一拍（反证 2 的观测面）。判红⑤定案：拍只计数 + 重排，**不重试起服务**——
     * alarm 唤醒没有 FGS 豁免，起服务只招拒绝；链的存活不依赖服务。
     */
    fun onBeat() {
        chain.scheduleNext()
    }

    companion object {
        const val TAG = "PetKeepAlive"
        /** DEBUG 骨架验证用的临时消费者（warmUp 注册，无 release 出口；M1 真实 Background 消费者落地后退役）。 */
        val SKELETON_CONSUMER = KeepAliveConsumerId("skeleton")
        /** 悬浮窗消费者（M 迁移 12-26）：MainActivity 开/关窗、ChatScreen /quit 三处改接的 id。 */
        val WINDOW_CONSUMER = KeepAliveConsumerId("window")
        /** 音乐内核消费者（M 迁移 12-26）：起播 acquire、释放 release——租户 2 挂机器的登记面。 */
        val MUSIC_CONSUMER = KeepAliveConsumerId("music")
    }
}
