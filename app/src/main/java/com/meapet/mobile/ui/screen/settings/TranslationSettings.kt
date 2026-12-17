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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.meapet.mobile.R
import com.meapet.mobile.tts.translation.TranslationLang
import com.meapet.mobile.tts.translation.TranslationModelState
import com.meapet.mobile.ui.component.filePickerHost
import com.meapet.mobile.viewmodel.SettingsUiState
import com.meapet.mobile.viewmodel.SettingsViewModel

/**
 * 整屏翻译（端侧 Hy-MT3）：模型导入面 + 功能开关 + 目标语言，整区落在小工具页
 * （人裁 2026-12-15：`translation-model-v1.zip` 属于 Toolbox 的子项；此前步 4 按「还原 673e99d8
 * 搬走前的分区」落语音页，现按新的家的划分归小工具页）。
 *
 * 形状对齐同页其它区与识屏样板：这一区**照渲染**，开关只管「用不用」；
 * 导入面在不在取决于模型在不在（要素①）。菜单「整屏翻译」按了能不能跑，
 * 看模型就绪 ∧ 开关——开关关掉时菜单项照在，按了给回执（见 `FloatingLive2dService`）。
 * 小工具总开关关掉时整区置灰不可交互、界面照渲染（见 `ToolboxPage`）。
 *
 * 目标语言选择弹窗从 DLC 页搬回：选项用该语言自身写法（autonym，所见即所得），
 * 点选即落盘；prompt 另用 enName。不新增多语言字符串——语言名本就是 TranslationLang 数据。
 */
@Composable
internal fun TranslationSection(
    state: SettingsUiState,
    viewModel: SettingsViewModel,
    darkTheme: Boolean,
) {
    val modelReady = state.translationModelState is TranslationModelState.Ready
    var showLangDialog by rememberSaveable { mutableStateOf(false) }

    Spacer(Modifier.height(12.dp))
    SectionTitle(stringResource(R.string.settings_section_translation))

    TranslationModelCard(state, viewModel)

    Spacer(Modifier.height(8.dp))
    Box {
        Column {
            SettingsSwitchRow(
                label = stringResource(R.string.settings_translation_main),
                description = stringResource(
                    translationMainNoticeRes(modelReady, state.translationEnabled),
                ),
                checked = state.translationEnabled && modelReady,
                darkTheme = darkTheme,
                onCheckedChange = { viewModel.updateTranslationEnabled(it) },
                enabled = modelReady,
                // 目标语言按钮（autonym，所见即所得）：点选弹列表切换——
                // 这一格是翻译自己的配置，跟开关同排、同在语音页，不拆散
                labelTrailing = {
                    TextButton(
                        onClick = { showLangDialog = true },
                        // 灰区里点不动由 enabled 承担（旧做法是容器吞事件，那会连祖先滚动一起吞）
                        enabled = modelReady && !LocalInputsBlocked.current,
                    ) {
                        Text(
                            TranslationLang.find(state.translationTargetLang)?.autonym
                                ?: TranslationLang.DEFAULT_CODE,
                        )
                    }
                },
            )
        }
    }

    // 目标语言选择弹窗：38 项单列竖排滚动（小窗口里三列会挤得乱七八糟，不滚动只显示前 ~14 项）
    if (showLangDialog) {
        AlertDialog(
            onDismissRequest = { showLangDialog = false },
            title = { Text(stringResource(R.string.settings_translation_target_lang)) },
            text = {
                Column(
                    Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(6.dp),
                ) {
                    TranslationLang.ALL.forEach { lang ->
                        FilterChipLike(
                            label = lang.autonym,
                            selected = state.translationTargetLang == lang.code,
                            enabled = true,
                            onClick = { viewModel.updateTranslationTargetLang(lang.code) },
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showLangDialog = false }) { Text(stringResource(R.string.common_got_it)) }
            },
        )
    }
}

/**
 * 「启用整屏翻译」那行的可读文案：现值，不是许诺（同 `asrMainNoticeRes` 的形状）。
 * 未就绪 → 指本页导入；开 → 开态后果；关 → 关态后果（菜单项照在、按了给回执）。
 */
internal fun translationMainNoticeRes(modelReady: Boolean, enabled: Boolean): Int =
    when {
        !modelReady -> R.string.settings_translation_need_model
        enabled -> R.string.settings_translation_main_on
        else -> R.string.settings_translation_main_off
    }

/**
 * 端侧翻译模型状态卡（Hy-MT3 q4f16 五件套，含 1.0GiB 权重）。
 * 与 ASR / OCR / 本地识图 / 发声的模型卡同形：**只有本地导入**一条路，不下载、不打进 APK。
 */
@Composable
private fun TranslationModelCard(state: SettingsUiState, viewModel: SettingsViewModel) {
    val pickZip = filePickerHost(viewModel.useBuiltinFilePicker()) { uri ->
        uri?.let { viewModel.importTranslationModelZip(it) }
    }
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.3f),
        shape = RoundedCornerShape(12.dp)
    ) {
        Column(Modifier.fillMaxWidth().padding(16.dp)) {
            when (val st = state.translationModelState) {
                is TranslationModelState.Ready -> {
                    Text(stringResource(R.string.settings_translation_model_ready), style = MaterialTheme.typography.bodyLarge)
                    Text(
                        stringResource(R.string.settings_translation_model_ready_desc),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(
                        onClick = { viewModel.deleteTranslationModel() },
                        enabled = !LocalInputsBlocked.current,
                    ) {
                        Text(stringResource(R.string.settings_model_delete))
                    }
                }
                is TranslationModelState.Importing -> {
                    Text(stringResource(R.string.settings_translation_model_importing), style = MaterialTheme.typography.bodyLarge)
                    Text(
                        stringResource(R.string.settings_unpack_wait),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(8.dp))
                    CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.dp)
                }
                is TranslationModelState.Error -> {
                    Text(stringResource(R.string.settings_import_failed), style = MaterialTheme.typography.bodyLarge)
                    Text(st.message, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(
                        onClick = { pickZip.open(listOf("application/zip", "application/octet-stream")) },
                        enabled = !LocalInputsBlocked.current,
                    ) { Text(stringResource(R.string.settings_import_again)) }
                }
                is TranslationModelState.NotImported -> {
                    Text(stringResource(R.string.settings_translation_model_not_imported), style = MaterialTheme.typography.bodyLarge)
                    Text(
                        stringResource(R.string.settings_translation_model_not_imported_desc),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(
                        onClick = { pickZip.open(listOf("application/zip", "application/octet-stream")) },
                        enabled = !LocalInputsBlocked.current,
                    ) { Text(stringResource(R.string.settings_import_local)) }
                }
            }
        }
    }
}
