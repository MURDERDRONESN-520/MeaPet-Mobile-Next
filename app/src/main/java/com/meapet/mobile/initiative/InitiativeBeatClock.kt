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
 * 共享「上次主动出声」时间戳（I5 人裁 2026-12-27 的装配落点）。
 *
 * talkNow 与开场白共用这一格吸收「同刻撞车」（I1 已裁句）：
 * - 任一方实际出声时 [mark]（开场白 M4 才迁进 kernel——M4 之前由 MainActivity 开场白
 *   成功/兜底分支直接 mark，装配层记账，提案决策日志在册）；
 * - talkNow 的 MinGapGuard 读 [lastBeatMs]——开场白刚说过话，10 分钟内周期拍被拦。
 *
 * 进程内存态、随进程生死（同内核注册表的声明不残留形）；间隔是「这几天之内」的语义，
 * 不需要跨启动持久化。
 */
class InitiativeBeatClock(private val nowMs: () -> Long = { System.currentTimeMillis() }) {
    @Volatile
    private var last: Long? = null

    fun lastBeatMs(): Long? = last

    /** 记一次主动出声（dispatched 且实际产出后调用）。 */
    fun mark() {
        last = nowMs()
    }
}
