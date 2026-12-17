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

package com.meapet.mobile.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 应用快捷方式（app-shortcuts-floating-window-settings）的纯 JVM 契约钉。
 *
 * 用读源文件手法（本仓 `AsrPressCaptureFirstTest` / `CrashHandlerTest` 既有）：
 * 真机长按菜单那几格由反证实验交人实测，这里钉住「编译期能判死」的形状——
 * 两条 shortcut、action 与 MainActivity 分流常量一致、目标已 exported 的 MainActivity、
 * Manifest 挂 meta-data、三语文案。
 */
class AppShortcutsContractTest {

    private fun repoFile(vararg relatives: String): File =
        relatives.map(::File).firstOrNull { it.isFile }
            ?: error("找不到文件，候选路径均不存在：${relatives.toList()}")

    private fun stringsOf(dir: String): Map<String, String> {
        val f = repoFile("src/main/res/$dir/strings.xml", "app/src/main/res/$dir/strings.xml")
        return Regex("""<string name="([^"]+)">(.*?)</string>""", RegexOption.DOT_MATCHES_ALL)
            .findAll(f.readText()).associate { it.groupValues[1] to it.groupValues[2] }
    }

    @Test
    fun `shortcuts_xml 两条且只做悬浮窗与设置`() {
        val xml = repoFile(
            "src/main/res/xml/shortcuts.xml", "app/src/main/res/xml/shortcuts.xml",
        ).readText()
        val ids = Regex("""android:shortcutId="([^"]+)"""").findAll(xml).map { it.groupValues[1] }.toList()
        assertEquals(listOf("overlay", "settings"), ids)
        assertFalse("不得有第三条（如聊天）", ids.size > 2)
        // 两条都带 android:enabled=true 且显式指向 MainActivity
        assertEquals(2, Regex("""android:enabled="true"""").findAll(xml).count())
        assertEquals(2, Regex("""android:targetClass="com\.meapet\.mobile\.ui\.MainActivity"""").findAll(xml).count())
        assertEquals(2, Regex("""android:targetPackage="com\.meapet\.mobile"""").findAll(xml).count())
        // 图标复用仓内现成 ic_menu_*，不新建资源
        assertTrue(xml.contains("@drawable/ic_menu_overlay"))
        assertTrue(xml.contains("@drawable/ic_menu_settings"))
        assertFalse("不调 requestPinShortcut（静态 XML 里本就不该出现）", xml.contains("requestPinShortcut"))
    }

    @Test
    fun `shortcut action 与 MainActivity 分流常量一致`() {
        val xml = repoFile(
            "src/main/res/xml/shortcuts.xml", "app/src/main/res/xml/shortcuts.xml",
        ).readText()
        val main = repoFile(
            "src/main/java/com/meapet/mobile/ui/MainActivity.kt",
            "app/src/main/java/com/meapet/mobile/ui/MainActivity.kt",
        ).readText()
        val actions = Regex("""android:action="([^"]+)"""").findAll(xml).map { it.groupValues[1] }.toList()
        assertEquals(listOf("com.meapet.mobile.SHORTCUT_OVERLAY", "com.meapet.mobile.SHORTCUT_SETTINGS"), actions)
        // MainActivity 两个常量字面值必须与 XML 一致（拼错则点了没反应）
        assertTrue(main.contains("ACTION_SHORTCUT_OVERLAY = \"com.meapet.mobile.SHORTCUT_OVERLAY\""))
        assertTrue(main.contains("ACTION_SHORTCUT_SETTINGS = \"com.meapet.mobile.SHORTCUT_SETTINGS\""))
        // 两路分流：悬浮窗走权限链入口 toggleOverlay、设置置 pending 信号
        assertTrue("悬浮窗 shortcut 走完整权限链", main.contains("ACTION_SHORTCUT_OVERLAY ->"))
        assertTrue("走 toggleOverlay 而非裸起 service", main.contains("toggleOverlay()"))
        assertTrue("设置 shortcut 置 pending 信号", main.contains("pendingShortcutSettings.value = true"))
    }

    @Test
    fun `MainActivity 两路 intent 解析 onCreate 与 onNewIntent 都覆盖`() {
        val main = repoFile(
            "src/main/java/com/meapet/mobile/ui/MainActivity.kt",
            "app/src/main/java/com/meapet/mobile/ui/MainActivity.kt",
        ).readText()
        // readTalkIntent 改名保留（含 shortcut 分流），onCreate 与 onNewIntent 都必须调它
        val onCreateAt = main.indexOf("override fun onCreate(")
        val onNewAt = main.indexOf("override fun onNewIntent(")
        assertTrue(onCreateAt >= 0 && onNewAt >= 0)
        assertTrue("onCreate 要解析 shortcut intent", main.substring(onCreateAt, onNewAt).contains("readTalkIntent(intent)"))
        assertTrue("onNewIntent 要解析 shortcut intent", main.substring(onNewAt, onNewAt + 200).contains("readTalkIntent(intent)"))
        // 设置页跳转经 ChatScreen 收集 pending 信号
        val chat = repoFile(
            "src/main/java/com/meapet/mobile/ui/screen/ChatScreen.kt",
            "app/src/main/java/com/meapet/mobile/ui/screen/ChatScreen.kt",
        ).readText()
        assertTrue("ChatScreen 收集设置 shortcut 信号", chat.contains("pendingShortcutSettings.collect"))
        assertTrue("跳 Page.SETTINGS", chat.contains("currentPage = Page.SETTINGS"))
    }

    @Test
    fun `Manifest 给 MainActivity 挂 shortcuts meta-data`() {
        val manifest = repoFile("src/main/AndroidManifest.xml", "AndroidManifest.xml").readText()
        assertTrue(manifest.contains("android:name=\"android.app.shortcuts\""))
        assertTrue(manifest.contains("android:resource=\"@xml/shortcuts\""))
        // MainActivity 仍 exported（静态 shortcut 的显式 intent 指向它）
        val at = manifest.indexOf("android:name=\".ui.MainActivity\"")
        val end = manifest.indexOf("/>", at)
        assertTrue(manifest.substring(at, end).contains("android:exported=\"true\""))
    }

    @Test
    fun `三语 shortcut 文案齐`() {
        val keys = listOf("shortcut_overlay_short", "shortcut_overlay_long", "shortcut_settings_short", "shortcut_settings_long")
        for (dir in listOf("values", "values-en", "values-ja")) {
            val s = stringsOf(dir)
            keys.forEach { assertTrue("$dir 缺 $it", s.containsKey(it)) }
        }
        assertEquals("悬浮窗", stringsOf("values")["shortcut_overlay_short"])
        assertEquals("设置", stringsOf("values")["shortcut_settings_short"])
    }
}
