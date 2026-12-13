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
package com.meapet.mobile.ui.screen.settings

import com.meapet.mobile.storage.FileBrowser
import org.junit.Assert.assertNull
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 形象导入入口的 MIME 组（merge-mea-pet-mobile-n）。
 *
 * 1.10.0 那三组（image 族 + zip + octet-stream；此处不写它们的字面形式——image 斜杠星号里
 * 的「斜杠紧跟星号」会被 Kotlin 当成嵌套块注释的起点，坑与口径见 FileBrowser 的注释）在导入前就把
 * 文件筛掉了，于是「按内容识别」永远碰不到它最该救的那两类：被微信存成 `.bin` 的模型包
 * （两档都不在）、以及提供方只报 `application/octet-stream` 之外的 zip 变体。
 * 用户实测点名的就是这个前提：入口只能选 `*.zip` / `*.png`，改名样本选不到。
 *
 * 钉两件事：① 入口传的是「星号斜杠星号」（不是那三组）；② 内置选择器侧对它确实「不按扩展名卡」，
 * 两侧同口径——只放宽 SAF 一侧而内置侧仍按扩展名筛，等于白改。
 */
class PetFormPickerMimesTest {

    @Test
    fun 形象入口不按扩展名筛文件() {
        assertEquals(listOf("*/*"), PICK_MIMES)
    }

    @Test
    fun 内置选择器对星号斜杠星号不收窄扩展名() {
        assertNull(FileBrowser.extensionsFor(PICK_MIMES))
    }
}
