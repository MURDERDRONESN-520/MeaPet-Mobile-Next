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

import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import com.meapet.mobile.core.LogExporter
import kotlinx.coroutines.launch

/**
 * 一键导出日志（关于页与错误卡片共用，人裁 2026-12-04）。
 *
 * 抓包/打包/分享在 [LogExporter]；这里只补 UI 侧的同一套口径：
 * - 用 composition 的 scope 启动，页面销毁即取消，不留后台任务；
 * - 导出中状态，调用方拿去驱动按钮 loading / 禁用，两处表现一致。
 *
 * 状态是**每处独立**的：关于页和错误卡片不会同时可见，各自持有一份即可。
 */
data class LogExportState(
    val exporting: Boolean,
    val export: () -> Unit,
)

@Composable
fun rememberLogExport(): LogExportState {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val exporting = remember { mutableStateOf(false) }
    val export = remember(scope, context, exporting) {
        {
            if (!exporting.value) {
                scope.launch {
                    exporting.value = true
                    try {
                        LogExporter.exportAndShare(context)
                    } finally {
                        exporting.value = false
                    }
                }
            }
        }
    }
    return LogExportState(exporting.value, export)
}
