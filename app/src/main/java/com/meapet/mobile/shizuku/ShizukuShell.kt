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

import android.os.ParcelFileDescriptor
import android.os.RemoteException
import android.util.Log
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.job
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.TimeoutCancellationException
import moe.shizuku.server.IRemoteProcess
import moe.shizuku.server.IShizukuService
import rikka.shizuku.Shizuku
import rikka.shizuku.ShizukuBinderWrapper

/**
 * Shizuku shell 公共通道：拿 [IShizukuService] + 跑一条 argv 命令。
 *
 * 从 [ShizukuA11y] 抽出，供无障碍急救与 [ShizukuAutoGrant] 的权限授予共用。
 *
 * ## 为什么并发读两流
 * [IShizukuService.newProcess] 的 stdout/stderr 是两条独立管道，缓冲区有限。
 * `dumpsys package <pkg>` 的输出轻易超 64KB——若像旧实现那样先读 stderr 再读 stdout，
 * 子进程写满 stdout 管道后阻塞、而父进程在等 stderr 的 EOF，双方互等死锁。
 * 必须用两个 [async] 并发读，再 `waitFor`。
 *
 * ## 超时如何真正生效
 * [withTimeout] 到点抛 [TimeoutCancellationException]（属 CancellationException），但阻塞在
 * binder transact / `waitFor()` 上的线程不会被协程取消直接打断。故 `invokeOnCompletion`
 * 注册 `proc.destroy()`——超时取消协程时它会被调用，让阻塞调用返回；`finally` 再兜一次。
 * 本对象把超时转成 [IOException]，让上层按"命令失败"处理而非当成协程取消吞掉。
 */
object ShizukuShell {

    const val MIN_SERVER_VERSION = 13
    private const val CMD_TIMEOUT_MS = 10_000L
    private const val TAG = "ShizukuShell"

    /** pingBinder + 版本≥13 + getBinder + IShizukuService.Stub.asInterface(ShizukuBinderWrapper)。 */
    fun service(): IShizukuService? {
        if (!Shizuku.pingBinder()) return null
        if (Shizuku.getVersion() < MIN_SERVER_VERSION) {
            Log.i(TAG, "Shizuku 服务端版本 ${Shizuku.getVersion()} 过老（需 ≥$MIN_SERVER_VERSION），本路不启用")
            return null
        }
        return try {
            val binder = Shizuku.getBinder() ?: return null
            IShizukuService.Stub.asInterface(ShizukuBinderWrapper(binder))
        } catch (e: RemoteException) {
            Log.w(TAG, "拿 IShizukuService 失败", e)
            null
        }
    }

    /**
     * 跑一条命令，返回 trim 后的 stdout（可能为空串——`pm grant` 成功即无输出，只信退出码）。
     * stderr 仅日志；非零退出/超时/IO 错误抛 [IOException]。
     */
    suspend fun exec(svc: IShizukuService, cmd: Array<String>): String = withContext(Dispatchers.IO) {
        try {
            withTimeout(CMD_TIMEOUT_MS) {
                Log.d(TAG, "exec: ${cmd.joinToString(" ")}")
                val proc: IRemoteProcess = svc.newProcess(cmd, null, null)
                // 超时/取消时 destroy 让阻塞的 waitFor/read 返回，withTimeout 才真正生效。
                currentCoroutineContext().job.invokeOnCompletion { runCatching { proc.destroy() } }
                try {
                    val out = async { readAll(proc.inputStream) }
                    val err = async { readAll(proc.errorStream) }
                    val code = proc.waitFor()
                    val stdout = out.await()
                    val stderr = err.await()
                    if (stderr.isNotBlank()) Log.w(TAG, "exec stderr: ${stderr.trim()}")
                    if (code != 0) throw IOException("${cmd.first()} 退出码 $code")
                    stdout.trim()
                } finally {
                    runCatching { proc.destroy() }
                }
            }
        } catch (e: TimeoutCancellationException) {
            throw IOException("exec 超时 ${cmd.first()}")
        }
    }

    /** stdout 为 "null" 或空白时返回 null —— ShizukuA11y 的 settingsGet 语义。 */
    suspend fun execOrNull(svc: IShizukuService, cmd: Array<String>): String? =
        exec(svc, cmd).takeUnless { it == "null" || it.isBlank() }

    /** [ParcelFileDescriptor] 没有 readText；按 EOF 边界读到文件尾。 */
    fun readAll(fd: ParcelFileDescriptor): String =
        ParcelFileDescriptor.AutoCloseInputStream(fd).use { input ->
            input.bufferedReader().readText()
        }
}
