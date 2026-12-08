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

package com.meapet.mobile.storage

import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * roots 排布规则的反证（built-in-file-picker，抄 DocumentsUI 的 roots 语义）。
 *
 * 只钉纯函数那半边（排布规则）；读本机挂载点要真 StorageManager，归真机半边。
 */
class FilePickerRootsTest {

    private fun dir(name: String): File = Files.createTempDirectory(name).toFile()

    private fun vol(f: File, removable: Boolean, label: String = "") =
        FilePickerRoots.VolumeInfo(f, removable, label)

    @Test
    fun `内部存储排最前可移除介质跟随`() {
        val internal = dir("internal")
        val sd = dir("sdcard1")
        val otg = dir("usbotg")
        val roots = FilePickerRoots.arrange(listOf(vol(sd, true), vol(internal, false), vol(otg, true)))
        assertEquals("内部存储必须在第一位", internal.absolutePath, roots.first().dir.absolutePath)
        assertEquals("可移除介质按路径稳定排后", listOf(sd.absolutePath, otg.absolutePath), roots.drop(1).map { it.dir.absolutePath })
    }

    @Test
    fun `同一挂载点去重`() {
        val a = dir("dup")
        val roots = FilePickerRoots.arrange(listOf(vol(a, false), vol(a, false)))
        assertEquals("同一张卡被系统报两次只留一条", 1, roots.size)
    }

    /** 读不到的挂载点不进清单：点了只会得到一个空页（比不列更坏）。 */
    @Test
    fun `不存在的挂载点不进清单`() {
        val alive = dir("alive")
        val gone = File(System.getProperty("java.io.tmpdir"), "no_such_volume_${System.nanoTime()}")
        val roots = FilePickerRoots.arrange(listOf(vol(alive, false), vol(gone, true)))
        assertEquals(listOf(alive.absolutePath), roots.map { it.dir.absolutePath })
    }

    /** 标签空时退化成路径末段——ROM 不给 getDescription 时侧栏仍有可读名。 */
    @Test
    fun `标签空退化成路径末段`() {
        val v = dir("Download")
        val roots = FilePickerRoots.arrange(listOf(vol(v, false, "")))
        assertEquals(v.name, roots.single().label)
        val named = FilePickerRoots.arrange(listOf(vol(v, false, "SD 卡")))
        assertEquals("SD 卡", named.single().label)
    }

    /**
     * 内置通道不依赖任何厂商组件——静态钉：选择器这条线上的源码里
     * 不出现 SAF 的 intent / contract（出现了就说明又绕回厂商 picker）。
     */
    @Test
    fun `内置通道源码里不出现 SAF 触点`() {
        // user.dir 在测试进程里可能是 app/，与仓根并列作候选（BackupImportEggTest 读 strings.xml 同一手法）
        val rels = listOf(
            "java/com/meapet/mobile/storage/FileBrowser.kt",
            "java/com/meapet/mobile/storage/FilePickerRoots.kt",
            "java/com/meapet/mobile/storage/FilePickerAccess.kt",
            "java/com/meapet/mobile/storage/FilePickerBridge.kt",
            "java/com/meapet/mobile/ui/component/BuiltinFilePickerPage.kt",
        )
        for (rel in rels) {
            val candidates = listOf("src/main/$rel", "app/src/main/$rel")
            val src = candidates.map(::File).firstOrNull { it.isFile }
                ?: error("找不到 $rel，候选路径均不存在：$candidates")
            for (bad in listOf(
                "ActivityResultContracts.OpenDocument",
                "ActivityResultContracts.CreateDocument",
                "ACTION_OPEN_DOCUMENT",
                "ACTION_CREATE_DOCUMENT",
                "androidx.activity.result",
            )) {
                assertTrue("${src.path} 里出现了 $bad —— 内置通道又绕回 SAF 契约了", !src.readText().contains(bad))
            }
        }
    }
}
