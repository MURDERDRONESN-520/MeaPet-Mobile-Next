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

import android.content.Context
import android.os.Environment
import android.os.storage.StorageManager
import java.io.File

/**
 * 内置选择器的 roots（built-in-file-picker，抄 AOSP DocumentsUI 的 roots 语义）。
 *
 * DocumentsUI 的侧栏 roots 来自 `StorageManager.getStorageVolumes()`：内部存储、SD 卡、
 * USB-OTG 各一条，外加下载/文档这类公共目录快捷入口。这里同口径，但把「读系统」与
 * 「排布规则」分开——排布规则是纯函数，能在 JVM 侧钉；读系统只在 [forContext] 那一层。
 */
object FilePickerRoots {

    /** 一条挂载点。[removable] 用来区分「可拔走的卡」与内部存储（排序与文案都用到）。 */
    data class VolumeInfo(val dir: File, val removable: Boolean, val label: String)

    data class Root(val dir: File, val label: String, val removable: Boolean)

    /** 挂载根的显示名（面包屑首段用这个）。 */
    const val PRIMARY_LABEL = "primary"

    /**
     * 排布规则（纯函数，可反证）：
     * 1. 内部存储（非可移除）排在最前；
     * 2. 可移除介质（SD / USB-OTG）依次跟随；
     * 3. 按绝对路径去重（同一张卡可能被系统报两次）；
     * 4. 目录不存在或读不到的挂载点不进清单（点了只会得到一个空页）。
     */
    fun arrange(volumes: List<VolumeInfo>): List<Root> =
        volumes
            .filter { runCatching { it.dir.isDirectory && it.dir.canRead() }.getOrDefault(false) }
            .sortedWith(compareBy<VolumeInfo> { it.removable }.thenBy { it.dir.absolutePath })
            .distinctBy { it.dir.absolutePath.trimEnd('/') }
            .map { Root(it.dir, it.label.ifBlank { it.dir.absolutePath.substringAfterLast('/') }, it.removable) }

    /**
     * 读本机的挂载点。
     *
     * `StorageManager` 自 API 24 起可取（本仓 minSdk 26）；`getDescription` 在不同 ROM 上
     * 给的可能是「SD 卡」这类本地化名，也可能是一串 uuid——拿不到就用路径末段。
     * 整段包在 runCatching 里：部分 ROM 的 StorageManager 调用会抛，
     * 退化成「只有内部存储一条」比整个选择器打不开好。
     */
    fun forContext(context: Context): List<Root> = runCatching {
        val manager = context.getSystemService(StorageManager::class.java)
            ?: return@runCatching emptyList<Root>()
        val volumes = manager.storageVolumes.mapNotNull { volume ->
            val dir = volume.directory ?: return@mapNotNull null
            VolumeInfo(
                dir = dir,
                removable = runCatching { volume.isRemovable }.getOrDefault(false),
                label = runCatching { volume.getDescription(context) }.getOrNull().orEmpty(),
            )
        }
        arrange(volumes)
    }.getOrDefault(emptyList())

    /** 系统报不出挂载点时的兜底根：传统意义上的共享存储目录。 */
    fun fallbackRoot(): File = Environment.getExternalStorageDirectory()
}
