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

package com.meapet.mobile.viewmodel

import androidx.lifecycle.viewModelScope
import com.meapet.mobile.R
import com.meapet.mobile.app.AppContainer
import com.meapet.mobile.app.MeaPetApplication
import com.meapet.mobile.backup.BackupCategory
import com.meapet.mobile.backup.BackupExporter
import com.meapet.mobile.backup.BackupInspector
import com.meapet.mobile.backup.BackupItem
import com.meapet.mobile.backup.BackupService
import com.meapet.mobile.settings.SettingsManager
import java.io.File
import java.io.FileOutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.mockito.Mockito
import org.mockito.kotlin.mock

/**
 * import-password-egg 的 JVM 反证（人裁 2026-12-07，同日纠正后的口径）。
 *
 * 纠正前我做错的两点，这里逐条钉死：
 * - 「提示」是**安卓那个不需要权限的提示（Toast）**，不是页内回执——[BackupViewModel]
 *   的任何入口都**不写 state.notice**（Toast 由 DataSettings 就地弹，JVM 测不到，真机验）；
 * - 彩蛋**不吞原本的报错**：runImport 里没有空口令守卫，空口令照走原路径、
 *   zip4j 在解包入口就抛（这里直连 [BackupInspector] 钉库层报错原样在）。
 *
 * 人裁新增：「滚木密码？」5 秒后自动变回常规文案——旗标落回用协程虚拟时间钉。
 */
@OptIn(ExperimentalCoroutinesApi::class)
class BackupImportEggTest {

    /**
     * VM 的落回计时挂在 viewModelScope（Dispatchers.Main.immediate）上。
     * 照 `SettingsViewModelTest` 的接法：setMain(StandardTestDispatcher) + runTest(dispatcher.scheduler)，
     * delay 才走虚拟时钟——不 setMain 时 Main 落到默认桥、delay 变真时间，
     * 虚拟钟推到 5500 旗标也不会落回（实测过，这就是那个坑）。
     */
    private val dispatcher = StandardTestDispatcher()
    private val vms = mutableListOf<BackupViewModel>()

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
    }

    @After
    fun tearDown() {
        vms.forEach { it.viewModelScope.cancel() }
        vms.clear()
        // init 的 refreshAvailability/refreshManagedCounts 会 hop 到真实 Dispatchers.IO（VM 没留注入缝）：
        // 它回到 Main 的尾巴可能晚于 runTest 收场。先等它落回、跑空队列，再 resetMain——
        // 否则尾巴在 resetMain 后访问 Main 炸出 ISE，泄漏成下一个用例的 UncaughtExceptionsBeforeTest（实测过）。
        Thread.sleep(300)
        dispatcher.scheduler.advanceUntilIdle()
        Dispatchers.resetMain()
    }

    private fun newVm(): BackupViewModel {
        val application = mock<MeaPetApplication>()
        val container = mock<AppContainer>()
        Mockito.doReturn(container).`when`(application).container
        Mockito.doReturn(mock<SettingsManager>()).`when`(container).settingsManager
        Mockito.doReturn(mock<BackupService>()).`when`(container).backupService
        Mockito.doAnswer { inv -> "«R${inv.getArgument<Int>(0)}»" }
            .`when`(application).getString(org.mockito.ArgumentMatchers.anyInt())
        return BackupViewModel(application).also { vms += it }
    }

    /** 点亮旗标；5 秒（虚拟时间）后自动落回常规文案。 */
    @Test
    fun `彩蛋旗标5秒后自动落回`() = runTest(dispatcher.scheduler) {
        val vm = newVm()
        vm.pingImportEgg()
        runCurrent()
        assertTrue("旗标没置起 → 按钮不会换成「滚木密码？」", vm.state.value.importEgg)
        advanceTimeBy(4_000)
        runCurrent()
        assertTrue("没到 5s 就提前落回", vm.state.value.importEgg)
        advanceTimeBy(1_500)
        runCurrent()
        assertFalse("过了 5s 旗标没落回 → 按钮卡在彩蛋文案", vm.state.value.importEgg)
    }

    /** 连点重置计时：落回时长从最后一次点算起，不会被旧计时提前收掉。 */
    @Test
    fun `连点彩蛋重置5秒计时`() = runTest(dispatcher.scheduler) {
        val vm = newVm()
        vm.pingImportEgg()
        advanceTimeBy(4_000)
        runCurrent()
        vm.pingImportEgg()
        advanceTimeBy(4_000)
        runCurrent()
        assertTrue("旧计时的尾巴把新彩蛋提前收掉了", vm.state.value.importEgg)
        advanceTimeBy(1_500)
        runCurrent()
        assertFalse(vm.state.value.importEgg)
    }

    /** 提示载体纠正：彩蛋入口不写回执——「请输入文本」走 Toast，notice 保持空。 */
    @Test
    fun `彩蛋不写回执`() = runTest(dispatcher.scheduler) {
        val vm = newVm()
        vm.pingImportEgg()
        runCurrent()
        assertTrue(vm.state.value.importEgg)
        assertEquals("提示被写进了页内回执（纠正前做错的那格）", null, vm.state.value.notice)
        // 把落回计时跑完再收尾：留着 pending 的 delay 到 runTest 收场，
        // 会在 resetMain 之后访问 Main 炸出 IllegalStateException（实测过）。
        advanceTimeBy(5_000)
        runCurrent()
    }

    /** 守卫移除（纠正）：空口令不再走彩蛋支，照旧报「请先选择导出包」，旗标不动。 */
    @Test
    fun `空口令runImport不再被彩蛋吞`() = runTest(dispatcher.scheduler) {
        val vm = newVm()
        vm.runImport("")
        val s = vm.state.value
        assertEquals("«R${R.string.backup_select_package_first}»", s.notice)
        assertFalse("空口令又被判成彩蛋（守卫没拆干净）", s.importEgg)
    }

    /** 非空口令照旧：无暂存包 → 「请先选择导出包」，旗标保持 false。 */
    @Test
    fun `非空口令不误触且旗标保持false`() = runTest(dispatcher.scheduler) {
        val vm = newVm()
        vm.runImport("口令1")
        val s = vm.state.value
        assertEquals("«R${R.string.backup_select_package_first}»", s.notice)
        assertFalse(s.importEgg)
    }

    /**
     * 「把原本的报错去除了」的反证：解包入口没有空口令拦截——空口令喂进真实的 AES 包，
     * zip4j 照旧抛「empty or null password」。VM 的 runImport 在解包这一步之前没有守卫，
     * 所以这个异常会原样走到「导入失败：…」回执（回执形状是既有测试的范围）。
     */
    @Test
    fun `空口令到解包层报错原样在`() {
        val zip = File.createTempFile("egg_probe", ".zip")
        try {
            FileOutputStream(zip).use { sink ->
                kotlinx.coroutines.runBlocking {
                    BackupExporter.writeBackup(
                        sink = sink,
                        password = "口令1".toCharArray(),
                        items = listOf(BackupItem.Text(BackupExporter.pathFor(BackupCategory.SETTINGS), "{}")),
                        createdAt = "2026-12-07T000000Z",
                    )
                }
            }
            val message = runCatching {
                BackupInspector.inspect(zip, "".toCharArray()) { res, _ -> "«R$res»" }
            }.exceptionOrNull()
            assertTrue("解包入口被加了空口令拦截 → 原报错没了", message != null)
            assertTrue(
                "报错内容意外（期望 zip4j 的空口令原文）: ${message?.message}",
                (message?.message ?: "").contains("empty or null password", ignoreCase = true) ||
                    (message?.message ?: "").contains("password is null or empty", ignoreCase = true),
            )
        } finally {
            zip.delete()
        }
    }

    /**
     * 彩蛋的字面文案钉（读 res 源文件，照 `ScreenAccessibilityConfigTest` 的定位形状）：
     * 这两句是裁决里的原话，不是我会改的措辞——改了就不是那个彩蛋。
     * 三语缺任一格会在编译期回落成别的语言，所以三个文件都要求有这两个 key。
     */
    @Test
    fun `彩蛋两条文案在三语资源里都在且中文逐字一致`() {
        val zh = stringsOf("values")
        assertEquals("请输入文本", zh["backup_import_pwd_blank"])
        assertEquals("滚木密码？", zh["settings_data_import_button_egg"])
        for (dir in listOf("values-en", "values-ja")) {
            val s = stringsOf(dir)
            assertTrue("$dir 缺 Toast 提示文案键", s.containsKey("backup_import_pwd_blank"))
            assertTrue("$dir 缺按钮彩蛋文案键", s.containsKey("settings_data_import_button_egg"))
        }
    }

    private fun stringsOf(dir: String): Map<String, String> {
        val candidates = listOf("src/main/res/$dir/strings.xml", "app/src/main/res/$dir/strings.xml")
        val file = candidates.map(::File).firstOrNull { it.isFile }
            ?: error("找不到 strings.xml，候选路径均不存在：$candidates")
        return Regex("""<string name="([^"]+)">(.*?)</string>""", RegexOption.DOT_MATCHES_ALL)
            .findAll(file.readText())
            .associate { it.groupValues[1] to it.groupValues[2] }
    }
}
