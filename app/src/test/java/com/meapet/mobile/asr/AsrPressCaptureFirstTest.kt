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

package com.meapet.mobile.asr

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * asr-press-capture-first-feedback（人裁 2026-12-15）的契约钉。
 *
 * 钉的是这次裁定里**不依赖 sherpa native、纯 JVM 能判**的那几条；装载是否真的离开采音路径、
 * 按住期间是否不丢音、占位是否真刷出来——这三格 JVM 跑不了，登记为须真机验收项
 * （见提案「须真机验收项」小节与 evidence/asr-press-capture-first-feedback/）。
 *
 * 文案层照仓内既有手法读 res 源文件（`BackupImportEggTest.stringsOf` / `ModelImportWrongPackTest`）：
 * 本仓 `app/build.gradle.kts` 的 `testOptions.unitTests` 有意不开 `isIncludeAndroidResources`
 * （2026-12-13 实测依据记在那里），Robolectric 拿不到真资源，所以直接读同形源文件。
 *
 * 时序层用「读源文件、按大括号配平取函数体、比语句先后」的手法钉死顺序——旧实现的病根就是
 * 顺序（`VadSegmenter()` → `AsrEngine()` → `warmUp()` → `cap.start()`，实测 loadMs=4132/4333
 * 全排在采音之前，按住 4s 只录到 8ms、`共 0 块`）。常量与顺序在 JVM 判得死，装载耗时判不了。
 */
class AsrPressCaptureFirstTest {

    private fun repoFile(vararg relatives: String): File =
        relatives.map(::File).firstOrNull { it.isFile }
            ?: error("找不到文件，候选路径均不存在：${relatives.toList()}")

    /**
     * 按大括号配平取某个函数的函数体（从签名到闭括号）。
     * 前提：这些函数体里没有带大括号的字符串字面量——本仓 asr 包与两处呈现层的这几个函数满足。
     */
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

    private val controllerSource by lazy {
        repoFile(
            "src/main/java/com/meapet/mobile/asr/AsrController.kt",
            "app/src/main/java/com/meapet/mobile/asr/AsrController.kt",
        ).readText()
    }

    @Test
    fun `start 里采音排在装载之前`() {
        assertTrue(
            "AsrController.start 必须返回 Boolean（按下即采音，起不来要如实回 false）",
            controllerSource.contains("fun start(): Boolean"),
        )
        val body = functionBody(controllerSource, "fun start(): Boolean")
        val capAt = body.indexOf("cap.start()")
        val vadAt = body.indexOf("VadSegmenter(")
        val engineAt = body.indexOf("AsrEngine(modelDirPath)")
        assertTrue("start 里没有 cap.start()：按下即采音这一路不存在", capAt >= 0)
        assertTrue("采音必须先于 VAD 装载（旧顺序就是把装载排在前面，按住即丢音）", capAt < vadAt)
        assertTrue("采音必须先于引擎装载", capAt < engineAt)
    }

    /**
     * 装载（含 81,828,675 B 的 `model.int8.onnx`，实测 loadMs=4132/4333）不得跑在调用方给的
     * Main 作用域上——旧实现就在 Main 上，那 4 秒连视觉刷新都发不出去。
     * 会话协程必须显式要 [Dispatchers.Default]；引擎/VAD 的建用释仍在这同一协程内串行。
     */
    @Test
    fun `会话协程显式离开 Main`() {
        val body = functionBody(controllerSource, "fun start(): Boolean")
        assertTrue("会话协程要跑在 Dispatchers.Default", body.contains("scope.launch(Dispatchers.Default)"))
        // 同一协程内串行：start 里不得另起第二个 launch 去装载引擎
        val launches = Regex("scope\\.launch").findAll(body).toList().size
        assertEquals("start 里只该有一个会话协程 launch（装载与消费必须同协程串行）", 1, launches)
    }

    @Test
    fun `Listening 同步发、Recognizing 经回调作用域发`() {
        val startBody = functionBody(controllerSource, "fun start(): Boolean")
        // 按下第一帧就要刷 UI：Listening 直接在调用方线程发，不等 callbackScope 排度
        assertTrue("start 要同步 onState(State.Listening)", startBody.contains("onState(State.Listening)"))
        val stopBody = functionBody(controllerSource, "fun stop()")
        // 松手即变「识别中」：stop 用 emitState（经 callbackScope），不是裸 onState
        assertTrue("stop 要发 Recognizing", stopBody.contains("emitState(State.Recognizing)"))
    }

    @Test
    fun `收尾超时覆盖装载耗时`() {
        // 装载现在落在收尾窗口里（实测 4.1–4.3s）+ 多段解码；旧值 8s 会在慢机上误杀正常收尾
        assertEquals(20_000L, AsrController.SETTLE_TIMEOUT_MS)
        assertTrue(AsrController.SETTLE_TIMEOUT_MS > 4_400L)
    }

    @Test
    fun `录音起不来不留半开态`() {
        val body = functionBody(controllerSource, "fun start(): Boolean")
        val failAt = body.indexOf("if (!cap.start())")
        assertTrue("start 要判 cap.start() 的返回值", failAt >= 0)
        val failBranch = body.substring(failAt, failAt + 260)
        assertTrue("失败要复位 active（不留半开态）", failBranch.contains("_active.set(false)"))
        assertTrue("失败要发 State.Error", failBranch.contains("State.Error"))
        assertTrue("失败要回 false", failBranch.contains("return false"))
    }

    /**
     * 回归钉：「录过一次后立即录，第 2 轮无结果」——上一轮的收尾 watchdog 误杀下一轮。
     * 旧实现 watchdog 触发时只看全局 `_active` 就 `job?.cancel()`，而 `job` 已被下一轮覆盖。
     * 修复：watchdog 捕获本轮 job 身份（`job === thisJob` 才取消），且 start/stop
     * 重挂前都先清掉上一轮遗留的 watchdog，不让它堆积。
     */
    @Test
    fun `收尾watchdog只取消本轮不误杀下一轮`() {
        val stopBody = functionBody(controllerSource, "fun stop()")
        assertTrue(
            "watchdog 触发要判 job 仍是本轮（job === thisJob），不能只看全局 active",
            stopBody.contains("job === thisJob"),
        )
        assertTrue(
            "watchdog 取消的必须是捕获的本轮 job，不是共享的当前 job",
            stopBody.contains("thisJob?.cancel()"),
        )
        assertTrue("stop 重挂前要清掉上一轮遗留的 watchdog", stopBody.contains("settleWatchdog?.cancel()"))
        val startBody = functionBody(controllerSource, "fun start(): Boolean")
        assertTrue("start 开新轮前要清掉上一轮遗留的 watchdog", startBody.contains("settleWatchdog?.cancel()"))
        assertTrue("start 要把本轮 job 记进共享字段（watchdog 才能比身份）", startBody.contains("job = thisJob"))
        assertTrue(
            "本轮正常收摊要撤掉 watchdog（finally 里），不留到 20s 后误伤",
            startBody.contains("settleWatchdog = null"),
        )
    }

    // ── 文案层：三语都在、中文逐字对上裁定原话、且不吃桌宠名参数 ──

    private fun stringsOf(dir: String): Map<String, String> {
        val file = repoFile("src/main/res/$dir/strings.xml", "app/src/main/res/$dir/strings.xml")
        return Regex("""<string name="([^"]+)">(.*?)</string>""", RegexOption.DOT_MATCHES_ALL)
            .findAll(file.readText())
            .associate { it.groupValues[1] to it.groupValues[2] }
    }

    /**
     * 人裁 2026-12-15 的原话：把「给 梅尔 发个消息」**整条**替换为「正在录音」——
     * 不是只替换其中的桌宠名。所以这两条串必须不带 `%1$s`（带了就等于只换了名字）。
     */
    @Test
    fun `录音与识别中占位在三语都在且不吃桌宠名参数`() {
        val zh = stringsOf("values")
        assertEquals("正在录音...", zh["chat_input_recording"])
        assertEquals("识别中...", zh["chat_input_recognizing"])
        // 默认占位照带桌宠名（这条才是可替换的那条）
        assertTrue("默认占位应带桌宠名参数", zh.getValue("chat_input_placeholder").contains("%1\$s"))
        for (dir in listOf("values-en", "values-ja")) {
            val s = stringsOf(dir)
            for (key in listOf("chat_input_recording", "chat_input_recognizing")) {
                val v = s[key]
                assertTrue("$dir 缺 $key", v != null)
                assertFalse("$dir 的 $key 带占位符（那就成了只替换名字，裁定是整条替换）", v!!.contains("%1"))
            }
        }
    }

    /**
     * 变色类反馈判死（人裁 2026-12-15：「变色，还全被手指挡住了，不可能看见的」）。
     * 判据落在代码形状上：两个呈现层的 ASR 阶段入口都不得因阶段改 tint/alpha/enabled——
     * View 侧只 setHint，Compose 侧只换 ChatInputBar 的 placeholder。
     */
    @Test
    fun `反馈只走占位文案，不走变色`() {
        val viewSide = repoFile(
            "src/main/java/com/meapet/mobile/live2d/overlay/OverlayInputWindow.kt",
            "app/src/main/java/com/meapet/mobile/live2d/overlay/OverlayInputWindow.kt",
        ).readText()
        val body = functionBody(viewSide, "fun setAsrPhase(")
        assertTrue("View 侧走 setHint", body.contains("setHint"))
        for (banned in listOf("setColorFilter", "alpha", "setTint", "tint", "isEnabled")) {
            assertFalse("View 侧 setAsrPhase 里出现 $banned：变色/变暗/禁用路径已判死", body.contains(banned))
        }
        val composeSide = repoFile(
            "src/main/java/com/meapet/mobile/ui/screen/ChatScreen.kt",
            "app/src/main/java/com/meapet/mobile/ui/screen/ChatScreen.kt",
        ).readText()
        // 钉的是「阶段直接决定 placeholder 这条串」这一行本身
        assertTrue(
            "Compose 侧占位要由 asrPhase 直接驱动",
            composeSide.contains("placeholder = when (asrPhase)"),
        )
        assertTrue(
            "Compose 侧 Listening 要换 chat_input_recording",
            composeSide.contains("R.string.chat_input_recording"),
        )
    }
}
