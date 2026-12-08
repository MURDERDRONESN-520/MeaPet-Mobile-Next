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

import android.net.Uri
import java.io.File

/**
 * 内置选择器的出参 → 下游既有消费契约（built-in-file-picker）。
 *
 * 下游九处的读取形态是统一的：`contentResolver.openInputStream(uri)`（备份 `BackupService.stageForRead`、
 * 附件 `AttachmentStore`、形象 `PetFormStore`、头像 `AvatarStore`、五处模型包 manager），
 * 写入形态是 `contentResolver.openOutputStream(uri)`（聊天导出、备份导出）。
 * 内置选择器拿到的是直接路径 [File]。为了让这九处**一字不改**（人裁核心三：尽量减小改动面），
 * 这里把 File 换成 `file://` Uri 交下去——`ContentResolver` 对 `file` scheme 有内建处理，
 * 它开的就是我们自己进程里的同一个文件，不经任何厂商组件。
 *
 * 这条桥成立的前提与边界（都写在代码可达的地方，不当隐藏前提）：
 * - **依赖 `MANAGE_EXTERNAL_STORAGE`**：`file://` 的开流权限就是本进程的文件权限。没有那条权限，
 *   选路本身也不会走到内置通道（`FilePickerMode.decide` 已挡），所以这里不再重复判权限——
 *   但**不得**把 FilePickerBridge 用在 SAF 选来的 Uri 上，那是另一条契约。
 * - `file://` Uri 只能在**本进程内**用。任何要交给别的 app（分享、intent）的路径必须换
 *   `FileProvider`（Android 7+ 对外暴露 `file://` 会抛 `FileUriExposedException`）。
 *   这九处都是自用，没有跨 app 交接。
 * - 显示名：`BackupService.displayName` 查 `DISPLAY_NAME` 会落空，它本就有 `file.name` 兜底；
 *   `AttachmentStore.displayName` 兜 `lastPathSegment`——`file://` 的 lastPathSegment 就是文件名。
 */
object FilePickerBridge {

    /** 读侧：把选中的文件交给既有 `openInputStream` 管道。 */
    fun uriForRead(file: File): Uri = Uri.fromFile(file)

    /**
     * 写侧：把「所选目录 + 输入的文件名」换算成目标文件，再交既有 `openOutputStream` 管道。
     * 名字规则归 [FileBrowser.saveTarget]（挡路径穿越与隐藏名），这里只做形态转换。
     */
    fun uriForSave(dir: File, typedName: String, extension: String): Uri? =
        FileBrowser.saveTarget(dir, typedName, extension)?.let(::uriForRead)

    /** 内置通道交出去的每个**读侧**文件都要实存——浏览期间被删的在这里剔掉。 */
    fun existing(files: List<File>): List<File> =
        files.filter { runCatching { it.isFile }.getOrDefault(false) }

    /**
     * 写侧的落点**不做在场过滤**：那是「将要写的那个路径」，此刻本就不存在。
     * 拿 [existing] 去筛它等于每次内置导出都筛空 → 出口收到 null → 被当用户取消。
     */
    fun saveTargetOf(files: List<File>): File? = files.firstOrNull()
}
