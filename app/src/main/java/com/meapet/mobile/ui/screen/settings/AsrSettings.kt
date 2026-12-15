/*
 * Copyright (c) 2026 FlexiAtom
 *
 * SPDX-License-Identifier: MIT
 *
 * Permission is hereby granted, free of charge, to any person obtaining a copy
 * of this software and associated documentation files (the "Software"), to deal
 * in the Software without restriction, including without limitation the rights
 * to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
 * copies of the Software, and to permit persons to whom the Software is
 * furnished to do so, subject to the following conditions:
 *
 * The above copyright notice and this permission notice shall be included in all
 * copies or substantial portions of the Software.
 *
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
 * IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
 * FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
 * AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
 * LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
 * OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
 * SOFTWARE.
*/

package com.meapet.mobile.ui.screen.settings

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.meapet.mobile.R
import com.meapet.mobile.asr.AsrModelState
import com.meapet.mobile.ui.component.filePickerHost
import com.meapet.mobile.viewmodel.SettingsUiState
import com.meapet.mobile.viewmodel.SettingsViewModel

/**
 * 端侧语音识别（按住说话）：功能开关 + 「仅填写」+ 模型导入面，整区落在对话页
 * （人裁 2026-12-15「ASR 应该归到对话」：它做的是对话的输入，导入面与开关随之归对话；
 * 此前 dlc-as-plain-import 步 3 曾按「一说一识同在语音页」落语音页）。
 *
 * 设置页这一区**照渲染**（它管的是配置/导入，关掉或没模型都得让人找得到去导入）——
 * 「小节不渲染」才是被判死的 DLC 入口显隐。开关能否拨动绑模型（没模型＝纯占地拨不动）。
 *
 * 与它分工的是**麦克风键**（功能入口，见 `ChatScreen` / `FloatingLive2dService`）：其显隐绑
 *「此功能是否开启」＝开关开 ∧ 模型就绪，没开启就不显示（人裁 2026-12-15，推翻此前
 *「模型没导入键仍在、按了给回执」的实现）。两个层级各管各的，别混为一谈。
 */
@Composable
internal fun AsrSection(
    state: SettingsUiState,
    viewModel: SettingsViewModel,
    darkTheme: Boolean,
) {
    val modelReady = state.asrModelState is AsrModelState.Ready

    Spacer(Modifier.height(12.dp))
    SectionTitle(stringResource(R.string.settings_section_asr))

    AsrModelCard(state, viewModel)

    Spacer(Modifier.height(8.dp))
    Box {
        Column {
            SettingsSwitchRow(
                label = stringResource(R.string.settings_asr_main),
                description = stringResource(asrMainNoticeRes(modelReady, state.asrMainEnabled)),
                checked = state.asrMainEnabled && modelReady,
                darkTheme = darkTheme,
                onCheckedChange = { viewModel.updateAsrMainEnabled(it) },
                enabled = modelReady,
            )
            Spacer(Modifier.height(8.dp))
            // 「仅填写」照渲染、enabled 看模型（此前它是「未导入或开关关掉 → 整行不渲染」——
            // 那道关闭即隐藏的闸长在样板自己内部，已按要素①拆掉）
            SettingsSwitchRow(
                label = stringResource(R.string.settings_asr_only_fill),
                description = stringResource(R.string.settings_asr_only_fill_desc),
                checked = state.asrOnlyFill,
                darkTheme = darkTheme,
                onCheckedChange = { viewModel.updateAsrOnlyFill(it) },
                enabled = modelReady,
            )
        }
    }
}

/**
 * 「启用端侧语音识别」那行的可读文案：必须是**现值**，不得是许诺。
 *
 * 此前这里只分「模型在不在」两档，模型就绪的那条写作「已开启：…」——用户把开关
 * 拨回去之后那一行仍说「已开启」，与下一屏（麦克风按钮按了给回执）打脸，
 * 而用户按这一行理解自己的设备。识屏样板（screenMasterNoticeRes / local 行）
 * 早就是这个形状：未就绪 → 指本页导入；开 → 开态后果；关 → 关态后果。
 */
internal fun asrMainNoticeRes(modelReady: Boolean, enabled: Boolean): Int =
    when {
        !modelReady -> R.string.settings_asr_need_model
        enabled -> R.string.settings_asr_main_on
        else -> R.string.settings_asr_main_off
    }

/**
 * ASR 模型导入状态卡（Paraformer + VAD 三件套，约 75MB）。
 * 与 OCR / 本地识图 / 发声的模型卡同形：**只有本地导入**一条路，不下载、不打进 APK。
 */
@Composable
private fun AsrModelCard(state: SettingsUiState, viewModel: SettingsViewModel) {
    val pickZip = filePickerHost(viewModel.useBuiltinFilePicker()) { uri ->
        uri?.let { viewModel.importAsrModelZip(it) }
    }
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.3f),
        shape = RoundedCornerShape(12.dp)
    ) {
        Column(Modifier.fillMaxWidth().padding(16.dp)) {
            when (val st = state.asrModelState) {
                is AsrModelState.Ready -> {
                    Text(stringResource(R.string.settings_asr_model_ready), style = MaterialTheme.typography.bodyLarge)
                    Text(
                        stringResource(R.string.settings_asr_model_ready_desc),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(onClick = { viewModel.deleteAsrModel() }) {
                        Text(stringResource(R.string.settings_model_delete))
                    }
                }
                is AsrModelState.Importing -> {
                    Text(stringResource(R.string.settings_asr_model_importing), style = MaterialTheme.typography.bodyLarge)
                    Text(
                        stringResource(R.string.settings_unpack_wait),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(8.dp))
                    CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.dp)
                }
                is AsrModelState.Error -> {
                    Text(stringResource(R.string.settings_import_failed), style = MaterialTheme.typography.bodyLarge)
                    Text(st.message, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(
                        onClick = { pickZip.open(listOf("application/zip", "application/octet-stream")) }
                    ) { Text(stringResource(R.string.settings_import_again)) }
                }
                is AsrModelState.NotImported -> {
                    Text(stringResource(R.string.settings_asr_model_not_imported), style = MaterialTheme.typography.bodyLarge)
                    Text(
                        stringResource(R.string.settings_asr_model_not_imported_desc),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(
                        onClick = { pickZip.open(listOf("application/zip", "application/octet-stream")) }
                    ) { Text(stringResource(R.string.settings_import_local)) }
                }
            }
        }
    }
}
