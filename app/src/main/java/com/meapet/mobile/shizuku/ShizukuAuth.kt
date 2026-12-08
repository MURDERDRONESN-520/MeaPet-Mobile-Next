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

package com.meapet.mobile.shizuku

import android.content.Context
import android.content.pm.PackageManager
import rikka.shizuku.Shizuku

/**
 * Shizuku 授权面（shizuku-support 第一步：只做「可以在 Shizuku 授权」）。
 *
 * 四态读数按依赖链排：没装 → 装了没激活 → 激活了没授权 → 授权。
 * 本案**不**在这里做任何特权操作——自动拉起无障碍/替代通道的可行性在池项文档论证，
 * 代码接入留待拍板后的下一步。
 */
object ShizukuAuth {

    const val PROVIDER_PACKAGE = "moe.shizuku.privileged.api"

    /** requestPermission 的回调 code，仅本对象内部使用。 */
    const val REQUEST_CODE = 42001

    enum class State { NOT_INSTALLED, NOT_RUNNING, NO_PERMISSION, GRANTED }

    fun isInstalled(context: Context): Boolean =
        try {
            context.packageManager.getPackageInfo(PROVIDER_PACKAGE, 0)
            true
        } catch (e: PackageManager.NameNotFoundException) {
            false
        }

    /**
     * 当前态。pingBinder 只探本机是否已有 Shizuku 服务端 binder，不唤醒、无副作用；
     * checkSelfPermission 走 rikka API（内部经 provider 握手），未激活时安全返回 DENIED。
     */
    fun state(context: Context): State = when {
        !isInstalled(context) -> State.NOT_INSTALLED
        !Shizuku.pingBinder() -> State.NOT_RUNNING
        Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED -> State.GRANTED
        else -> State.NO_PERMISSION
    }

    /**
     * 发起授权请求。返回 false = 此刻发不出（被永久拒绝过，须去 Shizuku 应用里手动放行），
     * 调用方按返回值选文案；true = 系统弹窗已排队，结果走 OnRequestPermissionResultListener。
     */
    fun requestPermission(): Boolean {
        if (!Shizuku.pingBinder()) return false
        // 13.x：用户拒过一次后 shouldShowRequestPermissionRationale=true，此时再 request 无效
        if (Shizuku.shouldShowRequestPermissionRationale()) return false
        Shizuku.requestPermission(REQUEST_CODE)
        return true
    }

    fun version(): Int = if (Shizuku.pingBinder()) Shizuku.getVersion() else 0
}
