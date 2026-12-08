/*
 * Copyright (c) 2026 llz121517
 * Copyright (c) 2026 FlexiAtom
 * Copyright (c) 2026 furina315
 *
 * SPDX-License-Identifier: MIT
 *
 * Permission is hereby granted, free of charge, to any person obtaining a copy
 * of this software and associated documentation files (the "Software"), to deal
 * in the Software without restriction, including without limitation the rights
 * to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
 * copies of the Software, and to permit persons to whom the Software is
 * furnished to do so, subject to the following conditions:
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

package com.meapet.mobile.core

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import androidx.core.content.FileProvider
import com.meapet.mobile.BuildConfig
import com.meapet.mobile.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * 日志导出：抓取 logcat + 本进程 native crash tombstone，写入 cache，拉起系统分享菜单。
 *
 * 用户可经分享把 .log 发给开发者排查问题。
 *
 * ## 内容
 * - 设备 / 版本头信息；
 * - **tombstone**：本进程历史 native 崩溃（段错误等）的退出原因与堆栈，
 *   经 [ActivityManager.getHistoricalProcessExitReasons] 读取（API 30+；低版本跳过），
 *   堆栈为 debuggerd 的 protobuf 二进制，按原始字节写入（可用 android.os.tombstone 解码）；
 * - **logcat**：全量缓冲区的应用日志（不限定 PID——TTS 等服务可能跑在独立进程，
 *   且便于看到崩溃前的完整上下文）。
 *
 * ## 隐私
 * 项目日志不打对话正文；tombstone 仅含本包名进程的崩溃记录。文件经 FileProvider 临时授权分享。
 */
object LogExporter {

    private const val TAG = "LogExporter"
    private const val LOG_DIR = "logs"

    /** 最近保留的日志份数（人裁 2026-12-04：启动+导出多次后 zip 里最多 5 份）。 */
    private const val KEEP_RECENT_LOGS = 5

    /** 等 logcat 子进程退出的上限（秒）：正常瞬间返回，超时即强杀，不允许无上限阻塞。 */
    private const val LOGCAT_WAIT_TIMEOUT_SECONDS = 5L

    /**
     * 导出日志并拉起系统分享菜单。
     *
     * 原版直接分享 collect() 生成的单个 .log；现改为把 cache/logs 内**全部**运行日志
     * （collect 刚生成的最新一份 + 历史保留的，main 原样 dropLast(5) 只留最近 5 份）
     * 打进**一个无密码 zip** 后分享——"最近几次运行日志"一次打包带走，无需口令。
     *
     * @return 是否成功（失败时调用方可提示用户）
     */
    suspend fun exportAndShare(context: Context): Boolean = withContext(Dispatchers.IO) {
        val file = try {
            val latest = collect(context)
            zipLogs(context, latest)
        } catch (e: Exception) {
            Log.e(TAG, "日志抓取失败", e)
            return@withContext false
        }
        withContext(Dispatchers.Main) { share(context, file) }
        true
    }

    /**
     * 启动时抓一份日志**只落盘、不分享**（人裁 2026-12-04）。
     *
     * 为什么启动时抓：logcat 是系统级滚动缓冲，进程崩溃后那份 FATAL/tombstone 只留在
     * 缓冲区里，等用户事后点导出时可能已被冲掉；每次冷启动先把当前缓冲固化成一份，
     * 下次导出就能拿到跨多次启动的日志，崩溃现场不丢。
     *
     * 失败静默——日志捕获绝不能拖垮启动。调用方在 IO 作用域里跑，本函数自带兜底。
     */
    suspend fun captureStartupLog(context: Context) = withContext(Dispatchers.IO) {
        runCatching { collect(context) }
            .onFailure { Log.w(TAG, "启动日志捕获失败（静默）", it) }
    }

    /**
     * 把 cache/logs 里的 .log 打进一个无密码 zip（条目用原始字节,
     * tombstone protobuf 不能被字符流中转）。[latest] 是本次 collect 生成的最新一份，
     * 放进 zip 首位；其余按时间升序。zip 落在 cache/logs 外（避免被下次 collect 当日志清掉）。
     */
    private fun zipLogs(context: Context, latest: File): File {
        val dir = File(context.cacheDir, LOG_DIR)
        val logs = dir.listFiles()
            ?.filter { it.name.endsWith(".log", ignoreCase = true) && it.isFile }
            ?.sortedBy { it.lastModified() }
            .orEmpty()
            .let { all -> if (latest in all) listOf(latest) + (all - latest) else all }

        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
        // zip 必须落在 FileProvider 已授权的 cache/logs/ 内（file_paths.xml: <cache-path path="logs/">），
        // 否则 getUriForFile 抛 "Failed to find configured root" 闪退。
        val zip = File(dir, "meapet-logs-$stamp.zip")
        zip.outputStream().buffered().use { out ->
            ZipOutputStream(out).use { z ->
                logs.forEach { log ->
                    z.putNextEntry(ZipEntry(log.name))
                    log.inputStream().use { it.copyTo(z) }
                    z.closeEntry()
                }
            }
        }
        return zip
    }

    /** 抓取日志 + tombstone，写入 cache/logs，返回文件。 */
    private fun collect(context: Context): File {
        val dir = File(context.cacheDir, LOG_DIR).apply { mkdirs() }
        // 上次导出遗留的 zip 只是分享产物，不该永久留存——先清掉。
        dir.listFiles()?.filter { it.name.endsWith(".zip", ignoreCase = true) }?.forEach { it.delete() }

        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
        // 启动捕获与导出捕获可能落在同一秒：同秒第二次不能覆盖第一份（否则 zip 里还是一份）。
        // 加 -2/-3… 序号，直到找到不存在的名字。
        var file = File(dir, "meapet-$stamp.log")
        var suffix = 2
        while (file.exists()) {
            file = File(dir, "meapet-$stamp-$suffix.log")
            suffix++
        }

        // 二进制流直写：tombstone 是 protobuf 原始字节，经字符流会被 UTF-8 解码破坏
        file.outputStream().buffered().use { out ->
            out.writeText(header())
            out.newLine()
            writeTombstones(context, out)
            writeLogcat(out)
        }
        // 写完之后再裁剪：先把新份算进去，保最近 5 份（稳态正好 5，而不是裁剪后再写的 6）。
        pruneLogs(dir)
        return file
    }

    /** 只留最近 [KEEP_RECENT_LOGS] 份 .log，按落盘时间升序——最老的先删。 */
    private fun pruneLogs(dir: File) {
        dir.listFiles()
            ?.filter { it.name.endsWith(".log", ignoreCase = true) && it.isFile }
            ?.sortedBy { it.lastModified() }
            ?.dropLast(KEEP_RECENT_LOGS)
            ?.forEach { it.delete() }
    }

    private fun header(): String = buildString {
        appendLine("MeaPet 日志导出")
        appendLine("时间: ${SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())}")
        appendLine("版本: ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
        appendLine("设备: ${Build.MANUFACTURER} ${Build.MODEL}")
        appendLine("系统: Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
        appendLine("ABI: ${Build.SUPPORTED_ABIS.joinToString()}")
        appendLine("═".repeat(50))
    }

    /** 文本换行符（Android 即 '\n'）。 */
    private val LF = '\n'.code

    /** 以 UTF-8 写出文本；二进制内容（tombstone protobuf）必须走原始字节，见 [writeTombstoneBytes]。 */
    private fun OutputStream.writeText(s: String) = write(s.toByteArray(Charsets.UTF_8))

    /** 写一行 UTF-8 文本并换行。 */
    private fun OutputStream.writeLine(s: String) {
        writeText(s)
        write(LF)
    }

    private fun OutputStream.newLine() = write(LF)

    /** 写入本进程历史 native crash 的 tombstone（API 30+）。 */
    private fun writeTombstones(context: Context, out: OutputStream) {
        out.writeLine("■ Native Crash (tombstone)")
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            out.writeLine("（系统版本低于 Android 11，不支持读取历史崩溃记录）")
            out.newLine()
            return
        }
        try {
            val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
            // packageName=null+pid=0+maxNum：取本进程全部历史退出原因
            val reasons = am.getHistoricalProcessExitReasons(null, 0, 0)
            val crashes = reasons?.filter {
                it.reason == ApplicationExitInfo.REASON_CRASH_NATIVE
            } ?: emptyList()

            if (crashes.isEmpty()) {
                out.writeLine("（无 native 崩溃记录）")
            } else {
                crashes.forEach { info ->
                    out.writeLine("── 崩溃于 ${SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date(info.timestamp))} ──")
                    out.writeLine("进程: ${info.processName}  重要性: ${info.importance}")
                    try {
                        info.traceInputStream?.use { trace ->
                            // tombstone 是 debuggerd 的 protobuf 二进制，必须按原始字节写出：
                            // 经字符流解码会把 ≥0x80 的字节替换成 U+FFFD（ef bf bd），
                            // 解出的 pid/tid 全是垃圾值，寄存器与地址全毁。
                            writeTombstoneBytes(trace, out)
                            out.newLine()
                        } ?: run { out.writeLine("（无堆栈详情）") }
                    } catch (e: Exception) {
                        out.writeLine("（堆栈读取失败: ${e.message}）")
                    }
                }
            }
        } catch (e: Exception) {
            out.writeLine("（tombstone 读取失败: ${e.message}）")
        }
        out.newLine()
        out.writeLine("═".repeat(50))
    }

    /** 写入 logcat 全量缓冲区（不限定 PID，覆盖服务进程与崩溃前上下文）。 */
    private fun writeLogcat(out: OutputStream) {
        out.writeLine("■ Logcat")
        try {
            // -d 立即返回（非阻塞）；-v threadtime 带时间戳与线程
            val process = ProcessBuilder("logcat", "-d", "-v", "threadtime")
                .redirectErrorStream(true).start()
            process.inputStream.use { it.copyTo(out) }
            // waitFor() 不带超时会把所在 Dispatchers.IO 线程占死，而且不响应协程取消：
            // logcat -d 正常会在输出读完后立刻退出，只有异常挂起时才需要强杀兜底。
            if (!process.waitFor(LOGCAT_WAIT_TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
                Log.w(TAG, "logcat 子进程 ${LOGCAT_WAIT_TIMEOUT_SECONDS}s 未退出，强制结束")
                process.destroyForcibly()
            }
        } catch (e: Exception) {
            out.writeLine("（logcat 抓取失败: ${e.message}）")
        }
    }

    /** 经 FileProvider 拉起系统分享菜单。 */
    private fun share(context: Context, file: File) {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "application/zip"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, context.getString(R.string.log_export_share_subject, file.name))
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val chooser = Intent.createChooser(send, context.getString(R.string.log_export_share_title)).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(chooser)
    }
}

/**
 * 把 tombstone 的 protobuf 原始字节逐字节拷入 [out]。
 *
 * 独立成函数以便单测守住不变式：这些字节绝不可经字符流（Reader/Writer）中转，
 * 否则 ≥0x80 的字节会被替换为 U+FFFD（ef bf bd），protobuf 报废（见 [LogExporter.writeTombstones]）。
 */
internal fun writeTombstoneBytes(raw: InputStream, out: OutputStream) {
    raw.copyTo(out)
}
