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

package com.meapet.mobile.core

import android.app.Application
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File

/**
 * 启动日志捕获（人裁 2026-12-04）：每次冷启动抓一份，导出时打包多次启动的日志。
 *
 * 钉三件事：
 * - 多次 capture 落多份（修复前只有导出才抓 → 永远一份）；
 * - 同秒连续 capture 不互相覆盖（启动与导出同秒时不能只剩一份）；
 * - 稳态最多留 5 份（用户口径「5 个以内」）。
 */
@RunWith(RobolectricTestRunner::class)
// 显式指定轻量 Application：默认会按 manifest 实例化 MeaPetApplication，其 onCreate 的启动捕获
// 经 IO 协程异步落盘，落盘与 logsDir() 的 delete 先后不定——快则被删（绿）、慢则删不到
// （目录多出一整份，"三次启动应落三份 expected 3 but was 4"）。本测试钉的是 LogExporter 的
// 落盘/命名/prune 语义，不该被 app 启动副作用注入。2026-12-20 探针实测坐实该竞态。
@Config(sdk = [36], application = Application::class)
class LogExporterStartupTest {

    private fun logsDir(): File {
        val dir = File(RuntimeEnvironment.getApplication().cacheDir, "logs")
        dir.listFiles()?.forEach { it.delete() }
        return dir
    }

    private fun logCount(dir: File): Int =
        dir.listFiles()?.count { it.name.endsWith(".log", ignoreCase = true) && it.isFile } ?: 0

    @Test
    fun `多次启动捕获落多份且同秒不覆盖`() = runBlocking {
        val dir = logsDir()

        repeat(3) { LogExporter.captureStartupLog(RuntimeEnvironment.getApplication()) }

        assertEquals("三次启动应落三份", 3, logCount(dir))
        val names = dir.listFiles()?.map { it.name }?.toSet() ?: emptySet()
        assertEquals("文件名不得重复（同秒靠序号区分）", 3, names.size)
    }

    @Test
    fun `超过五份时裁剪到五份`() = runBlocking {
        val dir = logsDir()

        repeat(8) { LogExporter.captureStartupLog(RuntimeEnvironment.getApplication()) }

        assertEquals("稳态最多 5 份", 5, logCount(dir))
        val files = dir.listFiles()?.filter { it.name.endsWith(".log", ignoreCase = true) } ?: emptyList()
        assertTrue("保留的都应是实际落盘的日志", files.all { it.length() > 0 })
    }
}
