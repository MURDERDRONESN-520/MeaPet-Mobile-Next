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

package com.meapet.mobile.screen

import com.meapet.mobile.settings.SettingsManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** 识屏读/不读闸的判定结果。 */
enum class GateDecision {
    /** 总开关开 且 前台不在黑名单 ⇒ 可以读（真正的取帧/读节点在片 2 接入）。 */
    ALLOWED,

    /** 识屏总开关关 ⇒ 一律不读。 */
    MASTER_OFF,

    /** 黑名单绝对不看——任何触发路径都不例外。 */
    BLACKLISTED,

    /** 没有有效前台包名（系统过渡窗口、包名为空）。 */
    NO_PACKAGE,
}

/** 闸的对外可见快照：最近一次前台包名与判定，仅供设置页展示链路是否通。 */
data class ForegroundState(
    val packageName: String?,
    val decision: GateDecision,
)

/**
 * 识屏「读 / 不读」闸——进程内单一真值。
 *
 * 判据只有一条来自用户的显式排除：**黑名单绝对不看**；总开关关着一律不读。
 * 白名单不进这道闸（它只决定走哪条通道、不决定能不能读），故这里不查白名单。
 *
 * 无障碍服务在窗口状态事件里调 [evaluate] 并发布快照；设置页只观察 [state]、
 * 不驱动它。所有判据同步读 [SettingsManager] 的内存快照——无障碍回调在主线程，
 * 不能挂起。
 */
class ScreenRecognitionGate(private val settingsManager: SettingsManager) {

    private val _state = MutableStateFlow(ForegroundState(packageName = null, decision = GateDecision.NO_PACKAGE))
    val state: StateFlow<ForegroundState> = _state.asStateFlow()

    /** 判定并把结果发布到 [state]；返回判定供调用方（无障碍服务）决定是否继续。 */
    fun evaluate(packageName: String?): GateDecision =
        decide(packageName).also { _state.value = ForegroundState(packageName, it) }

    /** 纯判据（无副作用），便于单测。 */
    fun decide(packageName: String?): GateDecision = when {
        !settingsManager.isScreenRecognitionEnabled() -> GateDecision.MASTER_OFF
        packageName.isNullOrBlank() -> GateDecision.NO_PACKAGE
        packageName in settingsManager.getScreenRecognitionBlacklist() -> GateDecision.BLACKLISTED
        else -> GateDecision.ALLOWED
    }

    /** 服务解绑时清空快照，避免设置页停在上一位前台 App 的放行态。 */
    fun clear() {
        _state.value = ForegroundState(packageName = null, decision = GateDecision.NO_PACKAGE)
    }
}
