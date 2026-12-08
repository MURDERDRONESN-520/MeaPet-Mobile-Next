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

import android.content.ComponentName
import android.content.Context
import android.provider.Settings
import android.text.TextUtils

/**
 * 识屏无障碍服务是否在系统层被启用，以及它到底**连上没有**。
 *
 * 读 `Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES`（分号分隔的组件列表）判断本服务
 * 在不在其中——这是"能不能拿到前台包名"的前提。App 无法自行开启无障碍服务（须用户去系统
 * 设置里手动打开），本页只提供状态读数与跳转入口，不代为翻转、不伪装已启用。
 *
 * **但"系统里开了"不等于"服务在场"**：`system_server` 绑定每个服务都要占一条 service
 * connection，而它自己有一个**每进程上限**；占满时新服务根本绑不上（实测日志
 * `W ActivityManager: bindService exceeded max service connection number per process,
 * callerApp:system intent:{cmp=com.meapet.mobile/.screen.ScreenRecognitionService}`），
 * 于是用户那一格是开着的、我们这边 `onServiceConnected` 却永远不会来。把这两种情况说成
 * 同一句「未连接，去系统无障碍里启用」是指责没做错的人（用户 2026-11-06 报：提示为假，
 * 实际已经启用），所以状态拆三档，文案各说各的。
 */
object ScreenRecognitionAccess {

    /** 前台检测服务的三态。 */
    enum class ServiceState {
        /** 系统授权串里没有本服务——用户还没启用（或卸载/换签把它清掉了）。 */
        ABSENT,

        /** 系统里已启用，但本进程没绑上——多半是系统侧服务连接数已满、或服务被强制停止。 */
        ENABLED_NOT_BOUND,

        /** 已启用且已连上——识屏这时才真能读。 */
        BOUND,
    }

    /**
     * 由两个独立事实合成三态。[attached]（服务真在场）优先：它成立时读取链路就是通的，
     * 授权串一时读不到（例如系统页刚改完还没落盘）不该反过来把结论降级。
     */
    fun stateOf(systemEnabled: Boolean, attached: Boolean): ServiceState = when {
        attached -> ServiceState.BOUND
        systemEnabled -> ServiceState.ENABLED_NOT_BOUND
        else -> ServiceState.ABSENT
    }

    /** 带 Context 的便捷版：自己读授权串，[attached] 由调用方从控制器取。 */
    fun stateOf(context: Context, attached: Boolean): ServiceState =
        stateOf(isServiceEnabled(context), attached)

    fun isServiceEnabled(context: Context): Boolean {
        val expected = ComponentName(context, ScreenRecognitionService::class.java).flattenToString()
        val enabled = Settings.Secure.getString(
            context.contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        ) ?: return false
        // ENABLED_ACCESSIBILITY_SERVICES 是「:」分隔的组件列表（不是「;」）——
        // 拆错分隔符会把整串当一个元素、永远匹配不到，卡片恒显「未启用」。
        val splitter = TextUtils.SimpleStringSplitter(':')
        splitter.setString(enabled)
        for (flattened in splitter) {
            if (flattened.equals(expected, ignoreCase = true)) return true
        }
        return false
    }
}
