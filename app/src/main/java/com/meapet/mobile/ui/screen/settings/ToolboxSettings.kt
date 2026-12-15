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

package com.meapet.mobile.ui.screen.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.meapet.mobile.R
import com.meapet.mobile.screen.dlc.ToolboxCapabilities
import com.meapet.mobile.viewmodel.SettingsUiState
import com.meapet.mobile.viewmodel.SettingsViewModel

/**
 * 小工具功能开关（dlc-as-plain-import 人裁 2026-12-15「Toolbox 需要允许是否启用功能」）。
 *
 * 它是**启用功能开关**，不是当年那两条被判死的装载开关：只管五项小工具用不用，
 * 不决定这一页存不存在——页照渲染，关掉时本卡以下的子卡置灰（`blockedWhen`），
 * 悬浮窗菜单里的「小工具」折叠组隐藏（`OverlayMenuWindow.setToolboxAvailable`）。
 */
@Composable
internal fun ToolboxSwitchSection(state: SettingsUiState, viewModel: SettingsViewModel, darkTheme: Boolean) {
    SectionTitle(stringResource(R.string.settings_section_toolbox))
    SettingsSwitchRow(
        label = stringResource(R.string.settings_toolbox_enable),
        description = stringResource(
            if (state.toolboxEnabled) R.string.settings_toolbox_enable_on
            else R.string.settings_toolbox_enable_off
        ),
        checked = state.toolboxEnabled,
        darkTheme = darkTheme,
        onCheckedChange = { viewModel.updateToolboxEnabled(it) },
    )
}

/**
 * 五项小工具一览：每项一个独立功能开关（人裁 2026-12-15「五项全配独立开关」）。
 *
 * 依赖模型的项（OCR 两项看识字模型、整屏翻译看翻译模型）没导入时开关拨不动
 * （`enabled = modelReady`）——没开启的功能不该被拨开；的前置说明仍展示告诉人去哪导入。
 * 清空贴图跟着整屏翻译、FPS 靠 Shizuku 授权，无模型依赖，开关恒可拨。
 */
@Composable
internal fun ToolboxListSection(
    state: SettingsUiState,
    viewModel: SettingsViewModel,
    darkTheme: Boolean,
) {
    SectionTitle(stringResource(R.string.settings_section_toolbox_list))
    ToolboxCapabilities.KNOWN.forEach { id ->
        val label = ToolboxCapabilities.labelResOf(id) ?: return@forEach
        val ocrReady = state.ppOcrModelState is com.meapet.mobile.screen.ocr.PpOcrModelState.Ready
        val ttsReady = state.ttsModelState is com.meapet.mobile.tts.model.TtsModelState.Ready
        val translateReady = state.translationModelState is com.meapet.mobile.tts.translation.TranslationModelState.Ready
        val modelReady = when (id) {
            ToolboxCapabilities.OCR_COPY -> ocrReady
            // OCR 朗读要识字 + TTS 两套模型（与悬浮菜单 refreshToolboxItems 同口径）
            ToolboxCapabilities.OCR_READ_ALOUD -> ocrReady && ttsReady
            // 整屏翻译走 OCR，要识字 + 翻译两套模型
            ToolboxCapabilities.SCREEN_TRANSLATE -> ocrReady && translateReady
            else -> true
        }
        val checked = state.toolboxItemEnabled[id] == true &&
            state.toolboxEnabled
        val enabled = state.toolboxEnabled && modelReady
        SettingsSwitchRow(
            label = stringResource(label),
            description = stringResource(toolboxPrerequisiteRes(id, modelReady)),
            checked = checked,
            darkTheme = darkTheme,
            onCheckedChange = { viewModel.updateToolboxItemEnabled(id, it) },
            enabled = enabled,
        )
    }
}

private fun toolboxPrerequisiteRes(id: String, modelReady: Boolean): Int = when {
    !modelReady && (id == ToolboxCapabilities.OCR_COPY || id == ToolboxCapabilities.OCR_READ_ALOUD) ->
        R.string.settings_toolbox_prereq_ocr
    !modelReady && id == ToolboxCapabilities.SCREEN_TRANSLATE ->
        R.string.settings_toolbox_prereq_translate
    id == ToolboxCapabilities.CLEAR_TRANSLATION -> R.string.settings_toolbox_prereq_clear
    id == ToolboxCapabilities.FPS_OVERLAY -> R.string.settings_toolbox_prereq_fps
    else -> R.string.settings_toolbox_prereq_default
}

/**
 * 小工具页（SettingsPage.TOOLS）：总开关卡 + 整屏翻译卡 + 五项一览卡。
 *
 * 整屏翻译模型（`translation-model-v1.zip`）是这一家的子项（人裁 2026-12-15），
 * 模型卡、子开关与目标语言从语音页搬来、整区不拆散。总开关关掉时翻译卡与子项
 * 置灰不可交互、界面照渲染（要素①：开关值不得决定界面有没有）。
 */
@Composable
internal fun ToolboxPage(state: SettingsUiState, viewModel: SettingsViewModel, darkTheme: Boolean) {
    SettingsCard { ToolboxSwitchSection(state, viewModel, darkTheme) }
    Column(Modifier.fillMaxWidth().blockedWhen(!state.toolboxEnabled)) {
        SettingsCard { TranslationSection(state, viewModel, darkTheme) }
    }
    SettingsCard { ToolboxListSection(state, viewModel, darkTheme) }
}
