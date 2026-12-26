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

package com.meapet.mobile.core

import android.app.Activity
import android.app.Application
import android.os.Bundle
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * App 是否在前台（有无任一 Activity 处于 started 态）的进程级读数。
 *
 * 由 `MeaPetApplication` 注册为全局 `ActivityLifecycleCallbacks` 维护——它数的是**所有** Activity，
 * 所以透明无界面的 `ReadAloudActivity` / `TalkToMeaActivity` 在前台时也算「App 在前台」，
 * 不会因为主界面 onStop 就被误读成后台。
 *
 * 消费方是后台播放真值表（music-player）：App 切到后台那一刻与服务 `onDestroy` 都要读它，
 * 两处都不是协程，所以用 StateFlow 现值而不是现场查系统。
 * 与 `Live2dRenderState.overlayActive` 是同形制的两条状态读数，组合起来就是
 * 「桌宠在后台 ∧ 没有悬浮窗」那条状态判据（人裁 2026-12-22 16:21:59）。
 */
object AppForegroundState : Application.ActivityLifecycleCallbacks {

    private val _inForeground = MutableStateFlow(true)

    /** 冷启动即在启动流程里，初值 true；首个 onActivityStopped 会按计数纠正。 */
    val inForeground: StateFlow<Boolean> = _inForeground.asStateFlow()

    private var startedActivities = 0

    override fun onActivityStarted(activity: Activity) {
        synchronized(this) {
            startedActivities++
            if (startedActivities == 1) _inForeground.value = true
        }
    }

    override fun onActivityStopped(activity: Activity) {
        synchronized(this) {
            startedActivities = (startedActivities - 1).coerceAtLeast(0)
            if (startedActivities == 0) _inForeground.value = false
        }
    }

    override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
    override fun onActivityResumed(activity: Activity) = Unit
    override fun onActivityPaused(activity: Activity) = Unit
    override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
    override fun onActivityDestroyed(activity: Activity) = Unit
}
