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
 * 注册集从空变非空 → 起保活机器（FGS）；从非空变空 → 撤机器与链。
 * 骨架阶段悬浮窗未迁移（仍自持 FGS）；M 后 `start/stop` 三处改接为 acquire/release。
 */
class PetKeepAlive(private val context: Context) {

    val registry: KeepAliveRegistry = KeepAliveRegistry { active ->
        if (active.isEmpty()) {
            Log.d(TAG, "registry empty → machine down")
            context.stopService(Intent(context, KeepAliveService::class.java))
        } else {
            Log.d(TAG, "registry has ${active.size} demand(s) → machine up")
            KeepAliveService.startFromWakeup(context)
        }
    }

    fun acquire(consumerId: KeepAliveConsumerId, kind: KeepAliveKind, restart: RestartPolicy) {
        registry.acquire(consumerId, kind, restart)
    }

    fun release(consumerId: KeepAliveConsumerId) {
        registry.release(consumerId)
    }

    companion object {
        const val TAG = "PetKeepAlive"
        /** 骨架验证用的临时消费者（dev 开关下才注册，见 AppContainer）。 */
        val SKELETON_CONSUMER = KeepAliveConsumerId("skeleton")
    }
}
