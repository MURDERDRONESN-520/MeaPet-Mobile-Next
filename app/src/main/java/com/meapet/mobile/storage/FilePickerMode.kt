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

import android.os.Build

/**
 * 文件选择走哪条路（built-in-file-picker，人裁 2026-12-07）。
 *
 * 两条路的性质差：
 * - SAF：契约在 AOSP 里，但**选择器组件（DocumentsUI）是厂商可替换的**——vivo 用所谓「安全」
 *   文件选择器替掉它并改了语义，九处入口在那类机器上一起失效。逐厂商适配不可持续。
 * - BUILTIN：`MANAGE_EXTERNAL_STORAGE` + 仓内自带选择器。语义在 AOSP 权限层 + 直接路径 java.io，
 *   **不经过任何厂商 UI 组件**——行业通解的形状。
 *
 * 用户侧形状（核心三）：设置开关默认关（SAF 本身设计足够优秀，不撤它，只给替代路）；
 * 勾选才申请权限、相应功能才走内置。权限未授予时**按 SAF 走、不硬拦**——
 * 缺权限的告知归 UI 侧（开关行自己展示授权态），决策层不越权弹窗。
 */
enum class FilePickerRoute { SAF, BUILTIN }

object FilePickerMode {

    /** `MANAGE_EXTERNAL_STORAGE` 自 Android 11 / API 30 起存在。 */
    const val MIN_API_ALL_FILES_ACCESS = Build.VERSION_CODES.R

    /**
     * 本机构能不能用内置通道：API 够（30+）且「所有文件访问权限」已授予。
     * API < 30 恒 false——targetSdk 36 下 `requestLegacyExternalStorage` 被系统忽略
     * （官方 Storage updates in Android 11 明文），旧过渡路不存在，低版本只能走 SAF。
     *
     * [manager] 注入而非直调 `Environment.isExternalStorageManager()`：JVM 反证要能钉
     * 三态映射表（开关 × 授权 × API），Robolectric 的 ShadowEnvironment 另证真读。
     */
    fun builtinUsable(apiLevel: Int, hasAllFilesAccess: Boolean): Boolean =
        apiLevel >= MIN_API_ALL_FILES_ACCESS && hasAllFilesAccess

    /** 单次入口选路。[enabled] = 设置里的内置选择器开关；[apiLevel]/[hasAllFilesAccess] 读本机。 */
    fun decide(
        enabled: Boolean,
        apiLevel: Int,
        hasAllFilesAccess: Boolean,
    ): FilePickerRoute =
        if (enabled && builtinUsable(apiLevel, hasAllFilesAccess)) FilePickerRoute.BUILTIN
        else FilePickerRoute.SAF
}
