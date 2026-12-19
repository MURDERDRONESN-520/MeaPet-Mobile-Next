/*
 * Copyright (c) 2026 FlexiAtom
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

import android.app.Application
import android.content.Context
import android.content.Intent
import android.util.Log
import com.meapet.mobile.ui.CrashReportActivity
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 崩溃捕获（crash-stack-trace-activity，人裁 2026-12-17）：未捕获异常时把 Java 堆栈写进
 * [LogExporter] 既有的 `cache/logs` 留存链路，并当场拉起 [CrashReportActivity] 只读显示。
 * 常开（所有用户）、不自动重启、不绑定操作，用户看完按返回退出。
 *
 * ## 递归防护（经典做法）
 * 保存系统旧 handler；本 handler 一进入就**先把默认 handler 复位为旧的**，再做落盘/拉起。
 * 这样：① 本 handler 自己再崩 → 走系统默认、不会二次进入 → 不循环崩；② 落盘失败抛异常 →
 * 同样交还系统默认，崩溃现场不丢（堆栈仍可在 logcat 看到）。拉起 Activity 也不在 handler 的
 * 保护伞下反复重入。
 *
 * ## 覆盖范围（失效边界，如实登记）
 * - **只捕获 Java 层未捕获异常**（主线程 + 其它 Java 线程）。Kotlin 协程未捕获子异常默认经
 *   `Thread` 的 uncaught handler 冒泡，故同样会被这里兜住（真机反证格验证）。
 * - **native 崩溃（SIGSEGV 等，如 sherpa-onnx JNI）不经过 Java handler**——由 [LogExporter]
 *   的 `ApplicationExitInfo` tombstone 链路补位（见该类 KDoc），不属本 handler 能力。
 * - 进程被系统直接 kill（ANR / OOM / LMK）时 handler 不执行，同样由 tombstone 补位。
 *
 * ## 为什么常开而非仅开发者选项
 * 人裁 2026-12-17：本 Activity 是崩溃后才拉起的独立页、只读、不绑定操作，只是崩溃现场多一页，
 * 不构成对用户正常操作的打扰；隐私面与 [LogExporter] 导出（本就打包版本/设备/tombstone）一致。
 */
object CrashHandler {

    private const val TAG = "CrashHandler"
    const val LOG_DIR = "logs"          // 与 LogExporter.LOG_DIR 同目录（后者 private，这里照抄同值）
    const val EXTRA_STACKTRACE = "com.meapet.mobile.extra.STACKTRACE"

    /** 落盘崩溃日志的文件名前缀——LogExporter.pruneLogs 按 .log 收，自动纳入最近 5 份与 zip 导出。 */
    const val CRASH_FILE_PREFIX = "meapet-crash-"

    /**
     * 在 Application.onCreate 尽早安装。保存旧 handler 并设为本处理器。
     * 重复安装幂等（只记第一次的旧 handler）。
     */
    @Volatile
    private var previousHandler: Thread.UncaughtExceptionHandler? = null
    @Volatile
    private var installed = false

    fun install(app: Application) {
        if (installed) return
        synchronized(this) {
            if (installed) return
            previousHandler = Thread.getDefaultUncaughtExceptionHandler()
            Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
                onUncaught(app, thread, throwable)
            }
            installed = true
            Log.i(TAG, "崩溃 handler 已安装（旧 handler=${previousHandler?.javaClass?.name}）")
        }
    }

    /** 仅供测试复位安装态（真机生命周期内不调用）。 */
    internal fun resetForTest() {
        synchronized(this) {
            installed = false
            previousHandler = null
        }
    }

    /**
     * 处理一次未捕获异常。第一件事就是把默认 handler 复位为旧的（递归防护），
     * 之后任何一步抛异常都会落到系统默认，不再进入本处理器。
     */
    private fun onUncaught(app: Application, thread: Thread, throwable: Throwable) {
        // 1) 复位：递归防护 + 落盘失败的天然兜底
        Thread.setDefaultUncaughtExceptionHandler(previousHandler)
        val stack = formatStack(thread, throwable)

        // 2) 落盘到 cache/logs（纳入既有留存/导出链路）。失败不外抛——下一步仍要拉起 Activity
        val saved = try {
            saveCrashLog(app, stack)
        } catch (e: Throwable) {
            Log.w(TAG, "崩溃日志落盘失败（交还系统默认）", e)
            null
        }

        // 3) 拉起只读崩溃页（NEW_TASK 必需：从 Application context 启动）
        try {
            val intent = Intent(app, CrashReportActivity::class.java).apply {
                putExtra(EXTRA_STACKTRACE, stack)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
            }
            app.startActivity(intent)
            Log.i(TAG, "已拉起崩溃页，日志落盘=${saved?.name}")
        } catch (e: Throwable) {
            Log.w(TAG, "拉起崩溃页失败", e)
        }

        // 4) 结束进程：交还系统默认 handler 会再弹一次系统崩溃框、盖掉我们的页面，
        //    故此路主动结束。native 退出原因仍由 ApplicationExitInfo/tombstone 补位。
        //    不调 System.exit 走 try 之外——即使上面任一步失败也必须让进程终止，避免半死状态。
        try {
            android.os.Process.killProcess(android.os.Process.myPid())
        } finally {
            System.exit(10)
        }
    }

    /**
     * 格式化堆栈为可读文本。纯函数、无 Android 依赖，供 JVM 单测钉形状。
     * 头部带线程名/异常类型/时间，随后是完整 [Throwable.stackTrace]。
     */
    fun formatStack(thread: Thread, throwable: Throwable): String = buildString {
        appendLine("MeaPet 崩溃堆栈")
        appendLine("时间: ${SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())}")
        appendLine("线程: ${thread.name}")
        appendLine("异常: ${throwable.javaClass.name}: ${throwable.message ?: ""}")
        appendLine("═".repeat(50))
        append(throwable.stackTraceToString())
    }

    /** 写一份崩溃日志到 cache/logs，返回文件；名字与 LogExporter 的 meapet-*.log 区分前缀。 */
    private fun saveCrashLog(context: Context, stack: String): File {
        val dir = File(context.cacheDir, LOG_DIR).apply { mkdirs() }
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
        var file = File(dir, "$CRASH_FILE_PREFIX$stamp.log")
        var suffix = 2
        while (file.exists()) {
            file = File(dir, "$CRASH_FILE_PREFIX$stamp-$suffix.log")
            suffix++
        }
        file.writeText(stack)
        return file
    }
}
