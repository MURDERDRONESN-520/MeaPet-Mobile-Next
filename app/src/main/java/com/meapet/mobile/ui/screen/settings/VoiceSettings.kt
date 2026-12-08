/*
 * Copyright (c) 2026 llz121517
 * Copyright (c) 2026 FlexiAtom
 * Copyright (c) 2026 furina315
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

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import com.meapet.mobile.settings.SettingsKeys
import com.meapet.mobile.ui.component.filePickerHost
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.meapet.mobile.R
import com.meapet.mobile.ui.onboarding.OnboardingTour
import com.meapet.mobile.ui.onboarding.TourStep
import com.meapet.mobile.ui.onboarding.tourHole
import com.meapet.mobile.viewmodel.SettingsUiState
import com.meapet.mobile.viewmodel.SettingsViewModel

// ═══════════════════════════════════════════════════
//  语音：TTS 开关、语速与模型
// ═══════════════════════════════════════════════════

/** 语音：模型下载管理 + 主/悬浮窗开关 + 默认语音 + 语速。 */
@Composable
internal fun TtsSection(
    state: SettingsUiState,
    viewModel: SettingsViewModel,
    darkTheme: Boolean
) {
    val modelReady = state.ttsModelState is com.meapet.mobile.tts.model.TtsModelState.Ready

    // ── 语音模型管理 ──
    Box(Modifier.tourHole(TourStep.VOICE_MODEL)) {
        TtsModelCard(state, viewModel)
    }

    Spacer(Modifier.height(8.dp))
    SectionTitle(stringResource(R.string.settings_section_voice))

    // ── 发声开关（模型未就绪时置灰）──
    Box(Modifier.tourHole(TourStep.VOICE_SWITCH)) {
        Column {
            Box(Modifier.tourHole(TourStep.VOICE_MAIN_SWITCH)) {
                SettingsSwitchRow(
                    label = stringResource(R.string.settings_tts_main),
                    description = if (modelReady) stringResource(R.string.settings_tts_main_desc_ready)
                                  else stringResource(R.string.settings_tts_need_model),
                    checked = state.ttsMainEnabled && modelReady,
                    darkTheme = darkTheme,
                    onCheckedChange = { viewModel.updateTtsMainEnabled(it) },
                    enabled = modelReady
                )
            }
            Box(Modifier.tourHole(TourStep.VOICE_OVERLAY_SWITCH)) {
                SettingsSwitchRow(
                    label = stringResource(R.string.settings_tts_overlay),
                    description = if (modelReady) stringResource(R.string.settings_tts_overlay_desc_ready)
                                  else stringResource(R.string.settings_tts_need_model),
                    checked = state.ttsOverlayEnabled && modelReady,
                    darkTheme = darkTheme,
                    onCheckedChange = { viewModel.updateTtsOverlayEnabled(it) },
                    enabled = modelReady
                )
            }
            // 日记详情自动朗读：开了之后每次打开一篇日记就整篇读出来（长文分段链播）
            SettingsSwitchRow(
                label = stringResource(R.string.settings_tts_diary_auto_read),
                description = stringResource(R.string.settings_tts_diary_auto_read_desc),
                checked = state.ttsDiaryAutoRead && modelReady,
                darkTheme = darkTheme,
                onCheckedChange = { viewModel.updateTtsDiaryAutoRead(it) },
                enabled = modelReady
            )
            // 朗读时跳过中英文小括号内容（默认关；只影响合成输入，不改原文）
            SettingsSwitchRow(
                label = stringResource(R.string.settings_tts_skip_parentheses),
                description = stringResource(R.string.settings_tts_skip_parentheses_desc),
                checked = state.ttsSkipParentheses,
                darkTheme = darkTheme,
                onCheckedChange = { viewModel.updateTtsSkipParentheses(it) },
                enabled = true
            )
            // 语音识别仅填写（默认开）：结果只进输入框不自动发送，与 talk-to-mea 口径一致。
            // DLC 双闸：ASR 未导入/未装载时这是死配置，直接不渲染（与识屏页装载闸同口径）。
            if (state.asrModelState != com.meapet.mobile.asr.AsrModelState.NotImported &&
                state.dlcAsrEnabled
            ) {
                SettingsSwitchRow(
                    label = stringResource(R.string.settings_asr_only_fill),
                    description = stringResource(R.string.settings_asr_only_fill_desc),
                    checked = state.asrOnlyFill,
                    darkTheme = darkTheme,
                    onCheckedChange = { viewModel.updateAsrOnlyFill(it) },
                    enabled = true
                )
            }
            // 整屏翻译目标语言已移到 DLC 页「装载端侧翻译包」行的目标语言按钮（见 DlcSettings）
        }
    }

    // ── 语速 ──
    // 内部存的是 length_scale（<1 快、>1 慢）；滑杆显示/拖动的是语速倍率 speed = 1/length_scale
    // （0.5=半速、1.0=原速、2.0=双倍速），方向符合直觉。
    // 用本地 remember 状态拖动（顺滑，不随 DataStore 流回环），松手才落盘。
    val lengthScale = state.ttsLengthScale.toFloat().coerceIn(0.5f, 2.0f)
    var speed by remember {
        mutableStateOf((1f / lengthScale).coerceIn(0.5f, 2.0f))
    }
    Spacer(Modifier.height(8.dp))
    Box(Modifier.tourHole(TourStep.VOICE_SPEED)) {
        Column {
            Text(
                text = stringResource(R.string.settings_tts_speed_fmt, speed),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = if (modelReady) 1f else 0.5f)
            )
            Slider(
                value = speed,
                onValueChange = { speed = it },
                onValueChangeFinished = {
                    // speed（0.5..2.0）→ length_scale = 1/speed；取整到 0.01，避免 1/0.6=1.6667 这类
                    // 非 0.1 对齐值，保证下次进页面显示不回跳。
                    val lengthScale = kotlin.math.round((1f / speed) * 100) / 100.0
                    viewModel.updateTtsLengthScale(lengthScale)
                },
                valueRange = TTS_SPEED_RANGE,
                steps = TTS_SPEED_STEPS,
                enabled = modelReady,
                modifier = Modifier.fillMaxWidth(),
                colors = SliderDefaults.colors(inactiveTrackColor = sliderTrackColor(darkTheme))
            )

            // Debug 专用：任意文本试听，方便真机验证数字/日期/日语/中英混排（release 不显示）
            if (com.meapet.mobile.BuildConfig.DEBUG) {
                Spacer(Modifier.height(8.dp))
                var previewText by remember { mutableStateOf("你好喵，今天天气真好。我今年18岁，电话是13800138000。") }
                var showDialog by remember { mutableStateOf(false) }
                OutlinedButton(
                    onClick = { showDialog = true },
                    enabled = modelReady,
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("试听文本（Debug）") }
                if (showDialog) {
                    AlertDialog(
                        onDismissRequest = { showDialog = false },
                        title = { Text("输入试听文本") },
                        text = {
                            OutlinedTextField(
                                value = previewText,
                                onValueChange = { previewText = it },
                                minLines = 3,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        },
                        confirmButton = {
                            TextButton(onClick = {
                                showDialog = false
                                viewModel.previewTts(previewText)
                            }) { Text("朗读") }
                        },
                        dismissButton = {
                            TextButton(onClick = { showDialog = false }) { Text("取消") }
                        },
                    )
                }
            }
        }
    }
}

/** 语音模型下载状态卡：状态显示 + 下载/导入/进度/删除。 */
@Composable
private fun TtsModelCard(state: SettingsUiState, viewModel: SettingsViewModel) {
    // 从本地 zip 资源包手动导入（绕过 GitHub 下载）
    val pickZip = filePickerHost(viewModel.useBuiltinFilePicker()) { uri ->
        uri?.let { viewModel.importTtsModelZip(it) }
    }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.3f),
        shape = RoundedCornerShape(12.dp)
    ) {
        Column(Modifier.fillMaxWidth().padding(16.dp)) {
            when (val st = state.ttsModelState) {
                is com.meapet.mobile.tts.model.TtsModelState.Ready -> {
                    Text(stringResource(R.string.settings_tts_model_ready), style = MaterialTheme.typography.bodyLarge)
                    Text(
                        stringResource(R.string.settings_tts_model_ready_desc),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(onClick = { viewModel.deleteTtsModel() }) {
                        Text(stringResource(R.string.settings_model_delete))
                    }
                }
                is com.meapet.mobile.tts.model.TtsModelState.Downloading -> {
                    Text(stringResource(R.string.settings_tts_downloading), style = MaterialTheme.typography.bodyLarge)
                    Text(
                        st.currentFile,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(8.dp))
                    LinearProgressLike(progress = st.progress)
                }
                is com.meapet.mobile.tts.model.TtsModelState.Importing -> {
                    Text(stringResource(R.string.settings_tts_importing), style = MaterialTheme.typography.bodyLarge)
                    Text(
                        stringResource(R.string.settings_unpack_wait),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(8.dp))
                    CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.dp)
                }
                is com.meapet.mobile.tts.model.TtsModelState.Error -> {
                    Text(stringResource(R.string.settings_download_failed), style = MaterialTheme.typography.bodyLarge)
                    Text(
                        st.message,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { viewModel.downloadTtsModel() }) {
                            Text(stringResource(R.string.settings_retry))
                        }
                        OutlinedButton(onClick = { pickZip.open(listOf("application/zip", "application/octet-stream")) }) {
                            Text(stringResource(R.string.settings_import_local))
                        }
                    }
                }
                is com.meapet.mobile.tts.model.TtsModelState.NotDownloaded -> {
                    Text(stringResource(R.string.settings_tts_not_downloaded), style = MaterialTheme.typography.bodyLarge)
                    Text(
                        if (state.ttsModelUrlConfigured)
                            stringResource(R.string.settings_tts_not_downloaded_desc)
                        else
                            stringResource(R.string.settings_tts_not_downloaded_no_url),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = { viewModel.downloadTtsModel() },
                            enabled = state.ttsModelUrlConfigured
                        ) { Text(stringResource(R.string.settings_tts_download)) }
                        OutlinedButton(
                            onClick = { pickZip.open(listOf("application/zip", "application/octet-stream")) }
                        ) { Text(stringResource(R.string.settings_import_local)) }
                    }
                }
            }
        }
    }
}
