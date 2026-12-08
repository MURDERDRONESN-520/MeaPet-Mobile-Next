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

package com.meapet.mobile.screen

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/**
 * 无障碍配置的回归钉。白名单判据能采到 resource-id，全靠这里两个标志：
 * - `flagReportViewIds`：不开则 `getViewIdResourceName()` 对所有节点恒为 null（真机 ids=0）；
 * - `flagIncludeNotImportantViews`：不开则通用容器布局整片被剪（真机 5 条 B站判据只剩 1 条）。
 * 二者缺一，片 3 白名单就静默退灰带——故在此钉住，改配置时必须过这一关。
 */
class ScreenAccessibilityConfigTest {

    private fun configFile(): File {
        val candidates = listOf(
            "src/main/res/xml/accessibility_screen_recognition.xml",
            "app/src/main/res/xml/accessibility_screen_recognition.xml",
        )
        return candidates.map(::File).firstOrNull { it.isFile }
            ?: error("找不到无障碍配置文件，候选路径均不存在：$candidates")
    }

    private fun root() = DocumentBuilderFactory.newInstance()
        .apply { isNamespaceAware = true }
        .newDocumentBuilder()
        .parse(configFile()).documentElement

    private companion object {
        const val ANDROID_NS = "http://schemas.android.com/apk/res/android"
    }

    @Test
    fun flags_includeReportViewIds_andNotImportantViews() {
        val flags = root().getAttributeNS(ANDROID_NS, "accessibilityFlags")
        assertTrue("缺 flagReportViewIds，resource-id 会全空：$flags", flags.contains("flagReportViewIds"))
        assertTrue(
            "缺 flagIncludeNotImportantViews，容器布局会被剪掉：$flags",
            flags.contains("flagIncludeNotImportantViews"),
        )
    }

    @Test
    fun capabilities_allowNodeContent_andScreenshot() {
        val root = root()
        assertTrue(root.getAttributeNS(ANDROID_NS, "canRetrieveWindowContent") == "true")
        assertTrue(root.getAttributeNS(ANDROID_NS, "canTakeScreenshot") == "true")
    }

    @Test
    fun noPackageNamesFilter_soBlacklistCanReceiveItsEvents() {
        val pkgNames = root().getAttributeNS(ANDROID_NS, "packageNames")
        assertFalse("设了 packageNames 就收不到被排除 App 的事件，黑名单闸失效：$pkgNames", pkgNames.isNotEmpty())
    }

    @Test
    fun notDisguisedAsAccessibilityTool() {
        val root = root()
        assertFalse(root.hasAttributeNS(ANDROID_NS, "isAccessibilityTool"))
    }
}
