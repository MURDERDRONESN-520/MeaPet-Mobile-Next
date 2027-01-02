/*
 * Copyright (c) 2026 MURDERDRONESN-520
 *
 * SPDX-License-Identifier: MIT
 *
 * Permission is hereby granted, free of charge, to any person obtaining a copy
 * of this software and associated documentation files (the "Software"), to deal
 * in the Software without restriction, including without limitation the rights
 * to use, copy, modify, merge, distribute, sublicense, and/or sell copies of the
 * Software, and to permit persons to whom the Software is furnished to do so,
 * subject to the following conditions:
 *
 * The above copyright notice and this permission notice shall be included in all
 * copies or substantial portions of the Software.
 *
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
 * IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
 * FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
 * AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
 * LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
 * OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
 * SOFTWARE.
 */

package com.meapet.mobile.stellar

import android.content.Context
import android.content.pm.PackageManager
import roro.stellar.Stellar

/**
 * Stellar 授权面（权限页「Stellar」大卡片，用户指令 2027-01）：四态按依赖链排，
 * 口径与 [com.meapet.mobile.shizuku.ShizukuAuth] 对齐——没装管理器 → 装了没激活 →
 * 激活了没授权 → 授权。
 *
 * Stellar 是 Shizuku 的深度定制分支（github.com/roro2239/Stellar）：服务经 ADB
 * 无线调试或 Root 激活后，通过本应用的 StellarProvider（authority =
 * `${applicationId}.stellar`，Manifest 已声明）**推送** binder 过来；此后
 * [Stellar.newProcess] 即特权进程通道（shell 身份），应用不必再装 Shizuku。
 *
 * 与 ShizukuAuth 的两点差异：
 * - 安装判定严格认 `roro.stellar.manager`（官方 StellarHelper.isManagerInstalled
 *   把 Shizuku 也算「已安装」——那是迁移兼容语义，本应用四态显示要从严）；
 * - binder 只有服务端推送、没有应用侧主动拉取路径：激活服务后若本应用状态没刷新，
 *   重进页面即可（ON_RESUME 重读）；UI 的实时刷新靠 StellarSettings 里的监听桥。
 *
 * 所有读数都包 runCatching：Stellar 的 requireService() 在未连接时抛的是
 * IllegalStateException（不是 RemoteException），裸调会炸。
 */
object StellarAuth {

    const val MANAGER_PACKAGE = "roro.stellar.manager"

    /** requestPermission 的回调 code（与 ShizukuAuth.REQUEST_CODE 区分）。 */
    const val REQUEST_CODE = 42002

    enum class State { NOT_INSTALLED, NOT_RUNNING, NO_PERMISSION, GRANTED }

    fun isManagerInstalled(context: Context): Boolean =
        try {
            context.packageManager.getPackageInfo(MANAGER_PACKAGE, 0)
            true
        } catch (e: PackageManager.NameNotFoundException) {
            false
        }

    /**
     * 当前态。pingBinder 只探本机是否已有 Stellar 服务端 binder，不唤醒、无副作用；
     * checkSelfPermission 未连接时抛 IllegalStateException——runCatching 兜成 false。
     */
    fun state(context: Context): State = when {
        !isManagerInstalled(context) -> State.NOT_INSTALLED
        !Stellar.pingBinder() -> State.NOT_RUNNING
        runCatching { Stellar.checkSelfPermission() }.getOrDefault(false) -> State.GRANTED
        else -> State.NO_PERMISSION
    }

    /**
     * 发起授权请求。返回 false = 服务未连接（发不出）；true = 请求已排队，结果走
     * Stellar.OnRequestPermissionResultListener（Stellar 另有一次性授权概念：onetime）。
     */
    fun requestPermission(): Boolean {
        if (!Stellar.pingBinder()) return false
        return runCatching {
            Stellar.requestPermission(requestCode = REQUEST_CODE)
            true
        }.getOrDefault(false)
    }

    /** 打开 Stellar 管理器（激活引导 / 下载页都送它）。返回 false = 拉不起。 */
    fun openManager(context: Context): Boolean = runCatching {
        val intent = context.packageManager.getLaunchIntentForPackage(MANAGER_PACKAGE)
        if (intent == null) false
        else {
            context.startActivity(intent)
            true
        }
    }.getOrDefault(false)

    /** 服务运行模式：0=Root、2000=ADB(shell)、-1=未连接/未知。 */
    fun serviceUid(): Int = runCatching {
        if (Stellar.pingBinder()) Stellar.uid else -1
    }.getOrDefault(-1)

    /** 管理器版本名（状态卡显示用；未连接 null）。 */
    fun versionName(): String? = runCatching {
        if (Stellar.pingBinder()) Stellar.versionName else null
    }.getOrDefault(null)

    /** SELinux 上下文（自诊断用；未连接 null）。 */
    fun seLinuxContext(): String? = runCatching {
        if (Stellar.pingBinder()) Stellar.sELinuxContext else null
    }.getOrDefault(null)
}