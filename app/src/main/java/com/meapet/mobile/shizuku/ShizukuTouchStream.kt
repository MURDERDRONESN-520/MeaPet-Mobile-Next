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
import android.util.Log
import com.meapet.mobile.live2d.overlay.GeteventParser
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import moe.shizuku.server.IRemoteProcess
import kotlin.coroutines.coroutineContext

/**
 * 经 Shizuku（shell 身份）持续读 `getevent` 输出流——悬浮窗「跟随手指」的数据源。
 *
 * ## 为什么不让 [ShizukuShell.exec] 来做
 * `exec` 等的是「命令结束 + 读完 stdout」：`getevent` 是**常驻**命令，永远不会结束，
 * 用它会把协程卡到 10s 超时。这里要的是「开一条流、逐行读、活多久读多久」，
 * 所以直接用 [IShizukuService.newProcess] 拿 [IRemoteProcess]，自己读
 * `inputStream`（一个 [ParcelFileDescriptor]）。
 *
 * ## 设备坐标最大值
 * `getevent -l` 的 ABS_MT 坐标是设备原始值（0..max），不是屏幕像素。最大值靠
 * `getevent -i` 的 `ABS_MT_POSITION_X : ... max N` 读（[GeteventParser.parseMaxFromInfo]），
 * 读不到时由 [com.meapet.mobile.live2d.overlay.TouchMapping] 兜底。
 *
 * ## 生命周期
 * [stream] 是挂起函数：在调用方的协程里一直读到流结束（`getevent` 被杀 / 进程死亡）。
 * 调用方取消协程 → 这里在 finally 里 [IRemoteProcess.destroy] 杀掉子进程 → 流自然结束。
 * 返回 null 表示「没开起来」（Shizuku 不可用 / 拿不到服务 / 设备没有 input 节点）。
 */
object ShizukuTouchStream {

    private const val TAG = "ShizukuTouchStream"

    /** 读流时每多久检查一次协程活性（`readLine` 阻塞时用不了 isActive，故不单靠它）。 */
    private const val POLL_MS = 1000L

    /** 读 `getevent -i` 拿坐标最大值时的超时。 */
    private const val INFO_TIMEOUT_MS = 5000L

    /**
     * 开一条 `getevent -l` 流，逐行喂给 [onLine]。挂起直到流结束或被取消。
     *
     * @param onLine 每读一行回调一次（在 IO 线程，调用方自己切主线程）。声明成 suspend 是因为
     *   调用方（FloatingLive2dService）要在回调里 `withContext(Dispatchers.Main) { ... }`
     * @return 流是否「正常结束」（true = 读到了 EOF；false = 没启动起来）
     */
    suspend fun stream(onLine: suspend (String) -> Unit): Boolean = withContext(Dispatchers.IO) {
        val svc = ShizukuShell.service() ?: return@withContext false
        val proc: IRemoteProcess = try {
            svc.newProcess(arrayOf("getevent", "-l"), null, null)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "newProcess 失败: ${e.javaClass.simpleName}: ${e.message}")
            return@withContext false
        }
        // 协程取消时让阻塞的 readLine 松开：destroy 会关掉管道 → read 返回 EOF。
        val job = coroutineContext[kotlinx.coroutines.Job]
        job?.invokeOnCompletion { runCatching { proc.destroy() } }
        try {
            val fd: ParcelFileDescriptor = proc.inputStream
            // AutoCloseInputStream.close() 会连 fd 一起关；用 BufferedReader 逐行读。
            ParcelFileDescriptor.AutoCloseInputStream(fd).bufferedReader().use { reader ->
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
            Log.w(TAG, "getevent 读流中断: ${e.javaClass.simpleName}: ${e.message}")
            true // 流已经开起来了，只是中途断了 → 让调用方按「流结束」处理（不反复重开）
        } finally {
            runCatching { proc.destroy() }
        }
    }

    /**
     * 读 `getevent -i` 输出，取 `ABS_MT_POSITION_X` 的 max（设备原始坐标最大值）。
     * 拿不到（无 Shizuku / 没输出 / 解析不出）返回 null。
     */
    suspend fun readMaxCoordinate(): Int? {
        val svc = ShizukuShell.service() ?: return null
        val out = withTimeoutOrNull(INFO_TIMEOUT_MS) {
            runCatching { ShizukuShell.exec(svc, arrayOf("getevent", "-i")) }.getOrNull()
        } ?: return null
        return GeteventParser.parseMaxFromInfo(out)
    }

    /** 同 [readMaxCoordinate]，X/Y 一起取（各自 max 可能不同；拿不到返回 null）。 */
    data class MaxXY(val x: Int?, val y: Int?)

    suspend fun readMaxXY(): MaxXY {
        val svc = ShizukuShell.service() ?: return MaxXY(null, null)
        val out = withTimeoutOrNull(INFO_TIMEOUT_MS) {
            runCatching { ShizukuShell.exec(svc, arrayOf("getevent", "-i")) }.getOrNull()
        } ?: return MaxXY(null, null)
        return MaxXY(GeteventParser.parseMaxFromInfo(out), GeteventParser.parseMaxYFromInfo(out))
    }
}
