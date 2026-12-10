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

package com.meapet.mobile.ui.component

import android.content.ActivityNotFoundException
import android.net.Uri
import androidx.activity.compose.ManagedActivityResultLauncher
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import com.meapet.mobile.storage.CreateDocumentOpenable
import com.meapet.mobile.storage.FilePickerBridge
import com.meapet.mobile.storage.OpenDocumentOpenable
import java.io.File

/**
 * 「这次走 SAF 还是内置」的分叉宿主（built-in-file-picker）。
 *
 * 九个入口（6 处 OpenDocument、3 处 CreateDocument）都要分叉，但消费侧拿到 `Uri` 之后的逻辑一字不改
 * （人裁核心三：尽量减小改动面）。形状：把「点一下该走哪条」收进宿主，两条路的**出口同形**——
 * 都给 `Uri?`（取消都是 null），调用方只把 `launcher.launch(...)` 换成 `host.open(...)`。
 *
 * SAF 那条仍是 `rememberLauncherForActivityResult`；内置那条是我们自己的 Compose 独立完整页面
 * （2026-12-08 验收裁决：弹窗改整页，见 BuiltinFilePickerPage），
 * 出参 `File` 经 [FilePickerBridge] 转成 `file://`（桥的反证见 FilePickerBridgeTest：
 * 真 ContentResolver 读写两个方向都接得住）。内置那条不拉起任何厂商组件。
 *
 * SAF 那条现在走 [SafPickerContracts] 里补了 `CATEGORY_OPENABLE` 的形状（saf-picker-openable）；
 * 带 category 在部分机型上反而没有 resolver（公开报告：Redmi / Android 13 带 OPENABLE 抛
 * ActivityNotFoundException），所以每次 launch 都留一条**与今天原样同形**的回落。
 */
class FilePickerHost internal constructor(
    /** 内置通道这次用得上吗（false = 开关关 / API 不够 / 未授权 → 照常走 SAF）。点击处现读，不快照。 */
    val builtin: Boolean,
    private val safOpen: ManagedActivityResultLauncher<Array<String>, Uri?>,
    private val safSave: ManagedActivityResultLauncher<String, Uri?>,
    /** category 形状无 resolver 时的回落：与补之前的 androidx 契约逐字同形。 */
    private val safOpenPlain: ManagedActivityResultLauncher<Array<String>, Uri?>,
    private val safSavePlain: ManagedActivityResultLauncher<String, Uri?>,
    /** 内置页面当前态：null = 不显示。与宿主分开 remember，宿主重建时不丢。 */
    val openSpec: MutableState<FilePickerSpec?>,
) {
    /** 每次组合刷新成当前闭包（口令、展开态这些捕获值不能留在旧组合里）。 */
    var onPicked: (Uri?) -> Unit = {}

    /** 读侧入口。[mimeGroups] 与原来传给 `OpenDocument(arrayOf(...))` 的那几组同形。 */
    fun open(mimeGroups: List<String>) {
        if (builtin) {
            openSpec.value = FilePickerSpec.OpenSingle(mimeGroups)
            return
        }
        val arr = mimeGroups.toTypedArray()
        try {
            safOpen.launch(arr)
        } catch (e: ActivityNotFoundException) {
            safOpenPlain.launch(arr)
        }
    }

    /** 写侧入口（原 `CreateDocument(name)`）：内置侧弹「选目录 + 文件名」。 */
    fun openSave(suggestedFileName: String) {
        if (!builtin) {
            try {
                safSave.launch(suggestedFileName)
            } catch (e: ActivityNotFoundException) {
                safSavePlain.launch(suggestedFileName)
            }
            return
        }
        openSpec.value = FilePickerSpec.Save(
            suggestedName = suggestedFileName.substringBeforeLast('.'),
            extension = suggestedFileName.substringAfterLast('.', ""),
        )
    }

    /**
     * 内置页面确认：File → file:// → 交回 onPicked（与 SAF 出口同一条）。
     *
     * 读侧要剔掉「浏览期间已被删」的文件；写侧恰恰相反——那个落点**此刻还不存在**，
     * 用读侧的在场过滤去筛它等于每次内置导出都筛空、出口收到 null、被当用户取消。
     * 所以按 openSpec 的形态分派。
     */
    fun confirmBuiltin(files: List<File>) {
        val picked = if (openSpec.value is FilePickerSpec.Save) FilePickerBridge.saveTargetOf(files)
        else FilePickerBridge.existing(files).firstOrNull()
        val uri = picked?.let(FilePickerBridge::uriForRead)
        openSpec.value = null
        onPicked(uri)
    }

    /** 内置页面返回/关闭 = SAF 侧的「用户取消」同口径。 */
    fun dismissBuiltin() {
        openSpec.value = null
        onPicked(null)
    }
}

/**
 * 装一个双路宿主，并把内置选择器页面挂在当前组合里。
 *
 * [useBuiltin] 由调用方在组合期从 VM 现读（`viewModel.useBuiltinFilePicker()`）——
 * 不在页面打开时快照：那条权限用户在系统设置里随时可开关，快照会让「刚从设置回来」那次点击用旧读数。
 * [saveMime] 给 SAF 侧 `CreateDocument` 的 MIME（各入口原样保留：聊天导出 json、备份 unspecified）。
 */
@Composable
fun filePickerHost(
    useBuiltin: Boolean,
    saveMime: String = "*/*",
    onPicked: (Uri?) -> Unit,
): FilePickerHost {
    val latest by rememberUpdatedState(onPicked)
    val safOpen = rememberLauncherForActivityResult(OpenDocumentOpenable()) { uri -> latest(uri) }
    val safSave = rememberLauncherForActivityResult(CreateDocumentOpenable(saveMime)) { uri -> latest(uri) }
    // 回落两条：与补 category 之前的 androidx 契约逐字同形，专供 ActivityNotFoundException 那条路。
    val safOpenPlain = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> latest(uri) }
    val safSavePlain = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(saveMime)) { uri -> latest(uri) }
    val openSpec = remember { mutableStateOf<FilePickerSpec?>(null) }

    val host = remember(safOpen, safSave, safOpenPlain, safSavePlain, useBuiltin) {
        FilePickerHost(useBuiltin, safOpen, safSave, safOpenPlain, safSavePlain, openSpec)
    }
    host.onPicked = latest

    host.openSpec.value?.let { spec ->
        BuiltinFilePickerPage(
            spec = spec,
            onConfirm = { files -> host.confirmBuiltin(files) },
            onDismiss = { host.dismissBuiltin() },
        )
    }
    return host
}
