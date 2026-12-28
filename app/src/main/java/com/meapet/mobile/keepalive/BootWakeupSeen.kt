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

/**
 * 本进程是否经历过 BOOT 唤醒（I7 复活门控的起算判据，人裁 2026-12-28）。
 *
 * 为什么需要它：复活档只管「BOOT 复活」这一条路径——用户自己点开 App 不是复活，照常在场，
 * 否则「不复活」档会把用户亲手打开的桌宠也拦在门外。区分「BOOT 被动起算」与「用户起算」
 * 得有进程级读数；接收器与 warmUp 都问它。
 *
 * 与 [KeepAliveRegistry] 同理是**内存态**：随进程生死清零，不持久、不残留。
 * 由 [KeepAliveBootReceiver] 在 BOOT 分支同步置位——判红④（boot 冷启 cached 态 adj 905、
 * LMK 在 onReceive 后 ~28ms 下刀）要求这段不排到任何异步之后。
 */
object BootWakeupSeen {

    @Volatile
    var seen: Boolean = false
        private set

    fun mark() {
        seen = true
    }
}
