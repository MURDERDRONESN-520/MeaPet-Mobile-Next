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

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * 权限引导 Intent 的反证（built-in-file-picker）。
 *
 * 钉的是真机踩过的那个坑：`MANAGE_ALL_FILES_ACCESS_PERMISSION` 这条 action **不接受 data**。
 * Redmi / Android 15 实测：action 单独能解析到系统的「管理所有文件」专页
 * （AOSP 的 Settings$ManageExternalStorageActivity，澎湃做成只有一个开关的独立页）；
 * 一旦按某些教程补上 `dat=package:<包名>`，query-activities 返回 No activities found、
 * am start 直接 unable to resolve —— 于是掉到应用详情页（APP 信息页，不是权限专页）。
 */
@RunWith(RobolectricTestRunner::class)
class FilePickerAccessTest {

    @Test
    fun `引导 Intent 用专页 action 且不带 data`() {
        val intent = FilePickerAccess.allFilesAccessIntent("com.meapet.mobile")
        assertEquals(
            "必须是系统那条 action（它直达权限专页）",
            "android.settings.MANAGE_ALL_FILES_ACCESS_PERMISSION",
            intent.action,
        )
        assertNull("带 package: 会让这条 intent 在真机上解析失败 → 掉到 APP 详情页", intent.data)
    }

    @Test
    fun `兜底的应用详情页才带 package data`() {
        val intent = FilePickerAccess.appDetailsIntent("com.meapet.mobile")
        assertEquals("android.settings.APPLICATION_DETAILS_SETTINGS", intent.action)
        assertEquals("package:com.meapet.mobile", intent.dataString)
    }

    /** API 档位：这条权限 Android 11 / API 30 起才有，以下不该尝试申请。 */
    @Test
    fun api档位分界() {
        for (api in listOf(26, 29, 30)) {
            assertEquals("api=$api", api >= 30, FilePickerAccess.supported(api))
        }
    }

    /** 未授予时 hasAllFilesAccess 必须是 false（不能因为读态异常而当成已授予，那会让内置通道去读读不到的路径）。 */
    @Test
    fun 未授予时读态为假() {
        for (api in listOf(34, 35)) {
            assertEquals("api=$api 默认未授予", false, FilePickerAccess.hasAllFilesAccess(api))
        }
    }
}
