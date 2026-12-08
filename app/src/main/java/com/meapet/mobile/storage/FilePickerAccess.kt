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

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment

/**
 * 「所有文件访问权限」的运行时读态与引导跳转（built-in-file-picker）。
 *
 * 两条都薄，但都要有地方放：判定与跳转分散在 9 个入口会各写一遍口径，
 * 而这条权限的坑（API 档位、厂商 ROM 上跳转解析不到）必须集中处理一次。
 */
object FilePickerAccess {

    /** 本机构 API 够不够这个权限档位（Android 11 / API 30 起才有）。 */
    fun supported(apiLevel: Int = Build.VERSION.SDK_INT): Boolean =
        apiLevel >= FilePickerMode.MIN_API_ALL_FILES_ACCESS

    /**
     * 授权态读数。API 不够直接 false；读数抛异常按「未授予」处置——
     * 选路退 SAF 是既有可用路径，不因读态失败把功能卡死。
     */
    fun hasAllFilesAccess(apiLevel: Int = Build.VERSION.SDK_INT): Boolean =
        supported(apiLevel) && runCatching { Environment.isExternalStorageManager() }.getOrDefault(false)

    /**
     * 引导用户去系统设置开权限。这条 action 直达系统那个**只有一个开关的专页**
     * （AOSP：`Settings$ManageExternalStorageActivity`；澎湃 / MIUI 也把它做成专门针对
     * 「管理所有文件」的独立页面）——主流 APP 用的就是这一条。
     *
     * ⚠ **不能带 data**（真机实测，Redmi / Android 15）：
     * `query-activities` 对「action 单独」返回该专页，对「action + `dat=package:<本包>`」返回
     * **No activities found**，`am start` 直接 `unable to resolve Intent`。
     * 某些教程写「带 `package:` 让页面落在本应用那一条」在这条 action 上不成立——
     * 加了 data 会让整个 intent 解析失败，从而掉到下面的应用详情页（那是 APP 信息页，不是权限专页）。
     * `packageName` 参数保留只为调用处统一形状，故意不使用。
     *
     * ⚠ 常量真身是 `Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION`
     * （SDK 36 的 android.jar 核实：`Environment` 上只有 `isExternalStorageManager`，
     * 官方文档页面的写法与 API 实际归属不同——照 jar 写才编译得过）。
     */
    @Suppress("UNUSED_PARAMETER")
    fun allFilesAccessIntent(packageName: String): Intent =
        Intent(android.provider.Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)

    /** 最后兜底：个别 ROM 解析不到上面那条 action 时，应用详情页里也能逐个开关权限，只是路径长。 */
    fun appDetailsIntent(packageName: String): Intent =
        Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
            .setData(Uri.parse("package:$packageName"))
}
