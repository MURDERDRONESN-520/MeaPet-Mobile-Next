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

import android.util.Log
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.job
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.TimeoutCancellationException
import roro.stellar.Stellar
import roro.stellar.StellarRemoteProcess

/**
 * Stellar shell 公共通道：经 [Stellar.newProcess] 跑一条 argv 命令。
 *
 * 语义与 [com.meapet.mobile.shizuku.ShizukuShell] 完全对齐（那边踩过的坑这边照防）：
 * - **并发读两流**：stdout/stderr 是两条独立管道，缓冲有限；先读一条再读另一条会
 *   在输出量大时互等死锁——必须两个 [async] 并发读再 waitFor。
 * - **超时真生效**：withTimeout 取消协程时阻塞在 binder/waitFor 的线程不会被打断，
 *   靠 invokeOnCompletion 注册 destroy() 让阻塞调用返回；超时转 [IOException]。
 * - **非零退出抛 IOException**：`pm grant` 成功即无输出，只信退出码。
 *
 * 与 ShizukuShell 的类型差异：[StellarRemoteProcess] 的 getInputStream()/getErrorStream()
 * 已经是 [java.io.InputStream]（库内包好了 AutoClose 流），不用再经 ParcelFileDescriptor。
 * newProcess 收 `Array<String?>`（Kotlin 不变性：Array<String> 不能直接传），经 [argv] 转换。
 *
 * 前置：调用方先判 [StellarAuth.state] == GRANTED（未授权时服务端会拒，binder 调用
 * 抛 RemoteException → 库包成 RuntimeException——这里不吞，让上层按失败处理）。
 */
object StellarShell {

    private const val CMD_TIMEOUT_MS = 10_000L
    private const val TAG = "StellarShell"

    /** 跑一条命令，返回 trim 后的 stdout（可能为空串）；非零退出/超时/IO 错误抛 [IOException]。 */
    suspend fun exec(cmd: Array<String>): String = withContext(Dispatchers.IO) {
        try {
            withTimeout(CMD_TIMEOUT_MS) {
                Log.d(TAG, "exec: ${cmd.joinToString(" ")}")
                val proc: StellarRemoteProcess = Stellar.newProcess(argv(cmd), null, null)
                // 超时/取消时 destroy 让阻塞的 waitFor/read 返回，withTimeout 才真正生效。
                currentCoroutineContext().job.invokeOnCompletion { runCatching { proc.destroy() } }
                try {
                    val out = async { proc.inputStream.bufferedReader().readText() }
                    val err = async { proc.errorStream.bufferedReader().readText() }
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

    /** stdout 为 "null" 或空白时返回 null —— settingsGet 语义（与 ShizukuShell.execOrNull 同）。 */
    suspend fun execOrNull(cmd: Array<String>): String? =
        exec(cmd).takeUnless { it == "null" || it.isBlank() }

    /**
     * 开一条常驻命令流（`getevent -l` 这类永不结束的命令），逐行喂给 [onLine]，
     * 挂起直到流结束或被取消。语义与 ShizukuTouchStream.stream 相同：
     * false = 没开起来；true = 读到了 EOF（或中途断开——按「流结束」处理，不反复重开）。
     */
    suspend fun stream(cmd: Array<String>, onLine: suspend (String) -> Unit): Boolean =
        withContext(Dispatchers.IO) {
            val proc = try {
                Stellar.newProcess(argv(cmd), null, null)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "newProcess 失败: ${e.javaClass.simpleName}: ${e.message}")
                return@withContext false
            }
            // 协程取消时让阻塞的 readLine 松开：destroy 关管道 → read 返回 EOF。
            val job = coroutineContext[kotlinx.coroutines.Job]
            job?.invokeOnCompletion { runCatching { proc.destroy() } }
            try {
                proc.inputStream.bufferedReader().use { reader ->
                    var line = reader.readLine()
                    while (line != null) {
                        if (job?.isActive == false) break
                        onLine(line)
                        line = reader.readLine()
                    }
                }
                true
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "流读中断: ${e.javaClass.simpleName}: ${e.message}")
                true
            } finally {
                runCatching { proc.destroy() }
            }
        }

    /** Stellar.newProcess 收 Array<String?>；Kotlin 数组不变性，逐位拷一份。 */
    private fun argv(cmd: Array<String>): Array<String?> =
        arrayOfNulls<String?>(cmd.size).also { cmd.copyInto(it) }
}