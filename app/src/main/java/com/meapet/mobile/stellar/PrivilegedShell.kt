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
 * （getevent 全局触摸流 / pm grant / appops / settings / dumpsys …）不再写死
 * 「必须走 Shizuku」——由 [source] 决定通道：**Stellar 优先、Shizuku 兜底**。
 *
 * 动机：Stellar 是 Shizuku 的深度定制分支（同为 shell 身份的 newProcess 通道），
 * 只激活 Stellar 的用户不必再装 Shizuku；两个都装的用户功能一致，通道对业务透明。
 *
 * 判定口径：[StellarAuth.state] == GRANTED 才计 Stellar（管理器装了但没激活/没授权
 * 都不算）；Shizuku 照旧 [ShizukuAuth.state] == GRANTED。两边都没有 = [Source.NONE]，
 * 调用方走各自的无特权回退（原 requestPermissions / 设置页 / 提示气泡）。
 *
 * 注意：source() 是**时点读数**（pingBinder + checkSelfPermission，无副作用、不唤醒）。
 * 通道在 exec 中途失效属小概率，exec 会抛 IOException，调用方按失败处理即可。
 */
object PrivilegedShell {

    enum class Source { STELLAR, SHIZUKU, NONE }

    fun source(context: Context): Source = when {
        StellarAuth.state(context) == StellarAuth.State.GRANTED -> Source.STELLAR
        ShizukuAuth.state(context) == ShizukuAuth.State.GRANTED -> Source.SHIZUKU
        else -> Source.NONE
    }

    /** 跑一条命令（trim 后 stdout）；非零退出/超时/无通道抛 [IOException]。 */
    suspend fun exec(context: Context, cmd: Array<String>): String = when (source(context)) {
        Source.STELLAR -> StellarShell.exec(cmd)
        Source.SHIZUKU -> shizukuExec(cmd)
        Source.NONE -> throw IOException("无可用特权通道（Stellar/Shizuku 均未授权）")
    }

    /** 失败/空输出回 null（settingsGet 语义）。 */
    suspend fun execOrNull(context: Context, cmd: Array<String>): String? =
        runCatching { exec(context, cmd) }.getOrNull()

    /**
     * 全局触摸流（`getevent -l`，悬浮窗「跟随手指」数据源）：逐行喂 [onLine]，
     * 挂起直到流结束或取消。返回 false = 没开起来（无通道/服务拒）。
     */
    suspend fun streamTouch(context: Context, onLine: suspend (String) -> Unit): Boolean =
        when (source(context)) {
            Source.STELLAR -> StellarShell.stream(arrayOf("getevent", "-l"), onLine)
            Source.SHIZUKU -> ShizukuTouchStream.stream(onLine)
            Source.NONE -> false
        }

    /** `getevent -i` 按设备分组的坐标 max（悬浮窗原始坐标→像素映射用）；读不到 null。 */
    suspend fun readDeviceMaxes(context: Context): GeteventParser.DeviceMaxes? =
        when (source(context)) {
            Source.STELLAR -> runCatching {
                GeteventParser.parseDeviceMaxes(StellarShell.exec(arrayOf("getevent", "-i")))
            }.getOrNull()?.takeUnless { it.x.isEmpty() && it.y.isEmpty() }
            Source.SHIZUKU -> ShizukuTouchStream.readDeviceMaxes()
            Source.NONE -> null
        }

    private suspend fun shizukuExec(cmd: Array<String>): String {
        val svc = ShizukuShell.service() ?: throw IOException("拿不到 IShizukuService")
        return ShizukuShell.exec(svc, cmd)
    }
}