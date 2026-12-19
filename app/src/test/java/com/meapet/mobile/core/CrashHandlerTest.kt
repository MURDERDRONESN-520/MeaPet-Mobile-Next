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

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * crash-stack-trace-activity 的纯 JVM 契约钉（不依赖 Android 运行时）。
 *
 * 分两层：
 * 1. [formatStack] 是纯函数，直接断言输出形状（头部字段 + 完整 stackTraceToString）；
 * 2. 递归防护 / 落盘目录 / Activity 只读 / 三语文案——用读源文件手法钉形状，
 *    照仓内 `AsrPressCaptureFirstTest` / `ModelImportWrongPackTest` 既有做法
 *    （本仓 testOptions 有意不开 isIncludeAndroidResources，拿不到真资源，直接读同形源文件）。
 *
 * 反证两格（handler 真拦得住主线程崩溃、Activity 拉起后不循环崩）须真机实测，JVM 跑不了，
 * 如实登记在提案 §2，不在这里假称验证。
 */
class CrashHandlerTest {

    private fun repoFile(vararg relatives: String): File =
        relatives.map(::File).firstOrNull { it.isFile }
            ?: error("找不到文件，候选路径均不存在：${relatives.toList()}")

    private fun functionBody(source: String, signature: String): String {
        val sigAt = source.indexOf(signature)
        assertTrue("找不到函数签名：$signature", sigAt >= 0)
        val open = source.indexOf('{', sigAt)
        assertTrue("$signature 没有函数体", open >= 0)
        var depth = 0
        var i = open
        while (i < source.length) {
            when (source[i]) {
                '{' -> depth++
                '}' -> {
                    depth--
                    if (depth == 0) return source.substring(open + 1, i)
                }
            }
            i++
        }
        error("$signature 的大括号不配平（文件形状与测试假设不符）")
    }

    @Test
    fun `formatStack 含线程名异常类型与完整堆栈`() {
        val throwable = IllegalStateException("boom")
        val out = CrashHandler.formatStack(Thread("crash-test"), throwable)
        assertTrue(out.contains("MeaPet 崩溃堆栈"))
        assertTrue(out.contains("线程: crash-test"))
        assertTrue(out.contains("IllegalStateException: boom"))
        assertTrue(out.contains("═".repeat(50)))
        // 完整堆栈由 stackTraceToString() 给出，必含声明它的测试类名（顶层帧）
        assertTrue(out.contains(javaClass.name))
    }

    @Test
    fun `formatStack 对 null message 不崩`() {
        val out = CrashHandler.formatStack(Thread("t"), RuntimeException())
        assertTrue(out.contains("RuntimeException"))
        // null message 落空串，不出现 "null"
        assertFalse(out.contains("异常: java.lang.RuntimeException: null"))
    }

    @Test
    fun `handler 一进入就把默认 handler 复位为旧的（递归防护）`() {
        val src = repoFile(
            "src/main/java/com/meapet/mobile/core/CrashHandler.kt",
            "app/src/main/java/com/meapet/mobile/core/CrashHandler.kt",
        ).readText()
        val body = functionBody(src, "private fun onUncaught(")
        // 复位语句必须出现在落盘/拉起之前——否则本 handler 自己崩时会二次进入
        val resetAt = body.indexOf("Thread.setDefaultUncaughtExceptionHandler(previousHandler)")
        assertTrue("onUncaught 要把默认 handler 复位为旧的", resetAt >= 0)
        val saveAt = body.indexOf("saveCrashLog(")
        val startAt = body.indexOf("startActivity(")
        assertTrue("复位必须早于落盘", resetAt < saveAt)
        assertTrue("复位必须早于拉起 Activity", resetAt < startAt)
        // 进程终止不能漏——即使前面任一步失败也要在 finally 里 exit
        assertTrue("进程终止要在 finally 里兜底", body.contains("} finally {"))
        assertTrue("终止进程用 killProcess", body.contains("killProcess("))
    }

    @Test
    fun `install 幂等且保存旧 handler`() {
        val src = repoFile(
            "src/main/java/com/meapet/mobile/core/CrashHandler.kt",
            "app/src/main/java/com/meapet/mobile/core/CrashHandler.kt",
        ).readText()
        val body = functionBody(src, "fun install(")
        assertTrue("install 要守卫幂等", body.contains("if (installed) return"))
        assertTrue("install 要保存旧 handler", body.contains("previousHandler = Thread.getDefaultUncaughtExceptionHandler()"))
        assertTrue("install 要设本处理器", body.contains("Thread.setDefaultUncaughtExceptionHandler"))
    }

    @Test
    fun `崩溃日志落在 cache logs 同目录并被既有留存链路收纳`() {
        val src = repoFile(
            "src/main/java/com/meapet/mobile/core/CrashHandler.kt",
            "app/src/main/java/com/meapet/mobile/core/CrashHandler.kt",
        ).readText()
        // LOG_DIR 与 LogExporter 同值 → 崩溃日志进同一 cache/logs
        assertEquals("logs", CrashHandler.LOG_DIR)
        assertTrue(CrashHandler.CRASH_FILE_PREFIX.startsWith("meapet-"))
        // LogExporter.pruneLogs 按 .log 后缀收纳最近 5 份——崩溃日志文件名必须是 .log
        assertTrue(CrashHandler.CRASH_FILE_PREFIX.endsWith("-") || CrashHandler.CRASH_FILE_PREFIX.endsWith("-crash-"))
        val saveBody = functionBody(src, "private fun saveCrashLog(")
        assertTrue("崩溃日志写到 cacheDir/logs", saveBody.contains("LOG_DIR"))
        assertTrue("崩溃日志文件名以 .log 结尾（被 prune/zip 收纳）", saveBody.contains(".log"))
        assertTrue("同秒多次不覆盖（加序号）", saveBody.contains("suffix"))
    }

    @Test
    fun `崩溃页只读不自动重启不绑定操作`() {
        val src = repoFile(
            "src/main/java/com/meapet/mobile/ui/CrashReportActivity.kt",
            "app/src/main/java/com/meapet/mobile/ui/CrashReportActivity.kt",
        ).readText()
        // 只读展示：Intent extra 拿堆栈、setTextIsSelectable（可复制但不编辑）
        assertTrue("从 Intent extra 读堆栈", src.contains("CrashHandler.EXTRA_STACKTRACE"))
        assertTrue("堆栈可选中复制", src.contains("setTextIsSelectable(true)"))
        // 手动返回：唯一的按钮动作是 finish()
        assertTrue("返回按钮调 finish", src.contains("finish()"))
        // 不自动重启、不绑定操作：不得有 startActivity 重启主界面 / 自动定时
        assertFalse("不得自动重启主界面", src.contains("MainActivity"))
        assertFalse("不得自动分享", src.contains("ACTION_SEND"))
        assertFalse("不得用 Handler/postDelayed 自动动作", src.contains("postDelayed"))
    }

    @Test
    fun `Manifest 注册崩溃页且不对外导出`() {
        val manifest = repoFile("src/main/AndroidManifest.xml", "app/src/main/AndroidManifest.xml").readText()
        val at = manifest.indexOf("android:name=\".ui.CrashReportActivity\"")
        assertTrue("Manifest 要注册 CrashReportActivity", at >= 0)
        // 窗口截到本 activity 标签闭合（/>），别把后面 MainActivity 的 LAUNCHER 扫进来
        val end = manifest.indexOf("/>", at)
        val window = manifest.substring(at, end)
        assertTrue("exported=false（只本应用拉起）", window.contains("android:exported=\"false\""))
        assertFalse("不得是 launcher 入口", window.contains("LAUNCHER"))
    }

    @Test
    fun `三语崩溃页文案齐`() {
        fun stringsOf(dir: String): Map<String, String> {
            val f = repoFile("src/main/res/$dir/strings.xml", "app/src/main/res/$dir/strings.xml")
            return Regex("""<string name="([^"]+)">(.*?)</string>""", RegexOption.DOT_MATCHES_ALL)
                .findAll(f.readText()).associate { it.groupValues[1] to it.groupValues[2] }
        }
        val keys = listOf("crash_report_title", "crash_report_hint", "crash_report_no_stack", "crash_report_back")
        for (dir in listOf("values", "values-en", "values-ja")) {
            val s = stringsOf(dir)
            keys.forEach { assertTrue("$dir 缺 $it", s.containsKey(it)) }
        }
        assertEquals("崩溃信息", stringsOf("values")["crash_report_title"])
        assertEquals("返回", stringsOf("values")["crash_report_back"])
    }
}
