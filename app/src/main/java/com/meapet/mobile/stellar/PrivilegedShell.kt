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
import com.meapet.mobile.live2d.overlay.GeteventParser
import com.meapet.mobile.shizuku.ShizukuAuth
import com.meapet.mobile.shizuku.ShizukuShell
import com.meapet.mobile.shizuku.ShizukuTouchStream
import java.io.IOException

/**
 * 特权 shell 统一路由（用户指令 2027-01「权限共享」）：应用的 shell 类特权操作
 * （getevent 全局触摸流 / pm grant / appops / settings / dumpsys …）不写死某一条通道——
 * 由 [source] 决定：**Stellar 内嵌通道优先、Shizuku 兜底**。
 *
 * Stellar 通道 = 本应用内嵌的无线调试框架（[StellarLocal]，vendor 自
 * github.com/roro2239/Stellar）：配对一次后应用自己持有 ADB 会话直接跑 shell
 * （uid=2000），**不需要安装 Shizuku 或任何管理器 App**。Shizuku 是历史通道，
 * 保留给已激活 Shizuku 的用户与 Stellar 不可达时的回退。
 *
 * 判定口径：[StellarLocal.isPaired]（配对过就算 Stellar 用户；连接是按需的——
 * exec/stream 内部自动连端点、mDNS 重发现，连不上再回退 Shizuku）。
 * 两边都没有 = [Source.NONE]，调用方走各自的无特权回退（原 requestPermissions /
 * 设置页 / 提示气泡）。
 *
 * 注意：source() 是**时点读数**（读配对旗标 + pingBinder，无副作用、不联网）。
 * Stellar 配对过但无线调试关着时，exec 会先撞连接失败再静默回退 Shizuku——
 * 功能不中断，只是多几十毫秒。
 */
object PrivilegedShell {

    enum class Source { STELLAR, SHIZUKU, NONE }

    fun source(context: Context): Source = when {
        // 配对过或激活过 Root 都算 Stellar 用户（连接按需建立：ADB 优先，su 兜底）。
        StellarLocal.isPaired(context) || StellarLocal.isRootActivated(context) -> Source.STELLAR
        ShizukuAuth.state(context) == ShizukuAuth.State.GRANTED -> Source.SHIZUKU
        else -> Source.NONE
    }

    /** 跑一条命令（trim 后 stdout）；非零退出/超时/无通道抛 [IOException]。 */
    suspend fun exec(context: Context, cmd: Array<String>): String = when (source(context)) {
        Source.STELLAR -> stellarOrShizuku(context, cmd) { StellarLocal.exec(context, cmd) }
        Source.SHIZUKU -> shizukuExec(cmd)
        Source.NONE -> throw IOException("无可用特权通道（Stellar/Shizuku 均不可用）")
    }

    /** 失败/空输出回 null（settingsGet 语义）。 */
    suspend fun execOrNull(context: Context, cmd: Array<String>): String? =
        exec(context, cmd).takeUnless { it == "null" || it.isBlank() }

    /**
     * 全局触摸流（`getevent -l`，悬浮窗「跟随手指」数据源）：逐行喂 [onLine]，
     * 挂起直到流结束或取消。返回 false = 两条通道都没开起来。
     */
    suspend fun streamTouch(context: Context, onLine: suspend (String) -> Unit): Boolean =
        when (source(context)) {
            Source.STELLAR ->
                if (StellarLocal.streamTouch(context, onLine)) true
                else ShizukuTouchStream.stream(onLine)
            Source.SHIZUKU -> ShizukuTouchStream.stream(onLine)
            Source.NONE -> false
        }

    /** `getevent -i` 按设备分组的坐标 max（悬浮窗原始坐标→像素映射用）；读不到 null。 */
    suspend fun readDeviceMaxes(context: Context): GeteventParser.DeviceMaxes? =
        when (source(context)) {
            Source.STELLAR -> stellarMaxes(context) ?: ShizukuTouchStream.readDeviceMaxes()
            Source.SHIZUKU -> ShizukuTouchStream.readDeviceMaxes()
            Source.NONE -> null
        }

    private suspend fun stellarMaxes(context: Context): GeteventParser.DeviceMaxes? =
        runCatching {
            GeteventParser.parseDeviceMaxes(StellarLocal.exec(context, arrayOf("getevent", "-i")))
        }.getOrNull()?.takeUnless { it.x.isEmpty() && it.y.isEmpty() }

    /**
     * Stellar 优先、Shizuku 兜底：只有**连接层**失败（无线调试关着/端口变了）才回退；
     * [StellarLocal.CommandFailedException]（命令本身失败，如 pm 被拒）直接上抛——
     * 换条通道跑同一条命令也是白跑。
     */
    private suspend fun stellarOrShizuku(
        context: Context,
        cmd: Array<String>,
        stellar: suspend () -> String,
    ): String = runCatching { stellar() }.recoverCatching {
        if (it is StellarLocal.CommandFailedException) throw it
        shizukuExec(cmd)
    }.getOrThrow()

    private suspend fun shizukuExec(cmd: Array<String>): String {
        val svc = ShizukuShell.service() ?: throw IOException("拿不到 IShizukuService")
        return ShizukuShell.exec(svc, cmd)
    }
}