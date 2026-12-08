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

package com.meapet.mobile.live2d

import java.io.File
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * 导入形象的越界红线：绝对路径只许落在 pet 根内。
 * 这条一旦松了，`model3.json` 里的相对路径就能把读取带到应用私有目录之外。
 */
class PetFilesTest {

    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun acceptsFileInsideRoot() {
        val root = tmp.newFolder("pet")
        val model = File(root, "abc/mea.model3.json").apply { parentFile!!.mkdirs(); writeText("{}") }
        assertNotNull(PetFiles.resolveInside(root, model.absolutePath))
    }

    @Test
    fun rejectsEscapingPath() {
        val root = tmp.newFolder("pet")
        val outside = File(tmp.root, "secret.txt").apply { writeText("x") }
        // `..` 爬出 pet 根
        val escaped = File(root, "../secret.txt").absolutePath
        assertNull(PetFiles.resolveInside(root, escaped))
        // 直接给根外绝对路径
        assertNull(PetFiles.resolveInside(root, outside.absolutePath))
    }

    @Test
    fun rejectsRelativeAndMissing() {
        val root = tmp.newFolder("pet")
        assertNull("相对路径不是导入模型的形态", PetFiles.resolveInside(root, "pet/abc/mea.model3.json"))
        assertNull(PetFiles.resolveInside(root, File(root, "abc/none.json").absolutePath))
        // 目录本身不算可读文件
        assertNull(PetFiles.resolveInside(root, File(root, "abc").apply { mkdirs() }.absolutePath))
    }
}
