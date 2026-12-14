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

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.meapet.mobile.R
import com.meapet.mobile.ui.component.filePickerHost
import com.meapet.mobile.asr.AsrModelState
import com.meapet.mobile.tts.translation.TranslationLang
import com.meapet.mobile.tts.translation.TranslationModelState
import com.meapet.mobile.knowledge.embedding.EmbeddingModelState
import com.meapet.mobile.screen.ocr.PpOcrModelState
import com.meapet.mobile.screen.vision.SmolVlmModelState
import com.meapet.mobile.viewmodel.SettingsUiState
import com.meapet.mobile.viewmodel.SettingsViewModel

/**
 * DLC 页内容：**每个已导入包一行装载开关**，别的什么都不放（人 2026-11-15 裁：UI 只留
 * 装载行，不加导向识屏的以及其他附加的；2026-11-19 语义嵌入包同形加入第二行）。
 *
 * 两态（同一裁决）：**未导入** ⇒ 连这一行都没有——没导入的包不存在；
 * **已导入** ⇒ 出现这一行，勾选才启用。判定用各自的状态机（嵌入用 [EmbeddingModelState]），
 * 不用开关值——用开关当条件的话，关掉装载这行会整个消失，用户找不到重新装载的地方。
 *
 * **长按某行进多选并选中该行**（小组件页同款逻辑，人 2026-11-15 定；两包共一页后
 * 多选升级为**按行选**：多选态点行=切换选中，选中行淡染色标出）。垃圾桶出现在
 * ＋ 左侧，点即卸载**被选中的包**；＋ 逆时针转 45° 成 ✕（点 ✕ 退出多选，+45° 回 ＋）。
 * 卸载删的是**资源**（各模型管理器 `deleteModel`），装载开关与子开关的值都不动——
 * 资源没了装载自然落空，但配置保留，重新导入即回到原样（嵌入包的向量不随卸载删，
 * 同模型同维度再导入仍然有效）。
 *
 * 多选态通过 [DlcFabState] 递给设置页的 FAB 槽（＋/垃圾桶/✕ 都不在本文件渲染——
 * 它们固定屏幕右下角、与内容不在一个层面、不随页面滚动）。本地识屏已不在本页（dlc-as-plain-import
 * 步 2 还原）：导入面与开关回到识屏页自己那一区，运行时生效只看伞开关与各自子开关。
 */
@Composable
internal fun DlcScreen(
    state: SettingsUiState,
    viewModel: SettingsViewModel,
    darkTheme: Boolean,
) {
    var selecting by rememberSaveable { mutableStateOf(false) }
    var embeddingSelected by rememberSaveable { mutableStateOf(false) }
    var toolboxSelected by rememberSaveable { mutableStateOf(false) }
    var asrSelected by rememberSaveable { mutableStateOf(false) }
    var translationSelected by rememberSaveable { mutableStateOf(false) }
    /** 翻译目标语言选择弹窗（按钮显示当前 autonym，点选即落盘）。 */
    var showLangDialog by rememberSaveable { mutableStateOf(false) }
    val selectingTint = MaterialTheme.colorScheme.primary.copy(alpha = 0.10f)

    if (state.embeddingModelState != EmbeddingModelState.NotImported) {
        SettingsCard {
            SettingsSwitchRow(
                label = stringResource(R.string.settings_dlc_embedding_enable),
                checked = state.embeddingEnabled,
                darkTheme = darkTheme,
                onCheckedChange = { if (!selecting) viewModel.updateEmbeddingEnabled(it) },
                modifier = Modifier
                    .background(selectingTint.takeIf { selecting && embeddingSelected } ?: Color.Transparent)
                    .combinedClickable(
                        onClick = { if (selecting) embeddingSelected = !embeddingSelected },
                        onLongClick = {
                            selecting = true
                            embeddingSelected = true
                        },
                    ),
            )
        }
    }
    // 小工具声明包：未导入连行都没有（两态）；已导入才出现装载开关行。
    if (state.dlcToolboxImported) {
        Spacer(Modifier.height(8.dp))
        SettingsCard {
            SettingsSwitchRow(
                label = stringResource(R.string.settings_dlc_toolbox_enable),
                checked = state.dlcToolboxEnabled,
                darkTheme = darkTheme,
                onCheckedChange = { if (!selecting) viewModel.updateDlcToolboxEnabled(it) },
                modifier = Modifier
                    .background(selectingTint.takeIf { selecting && toolboxSelected } ?: Color.Transparent)
                    .combinedClickable(
                        onClick = { if (selecting) toolboxSelected = !toolboxSelected },
                        onLongClick = {
                            selecting = true
                            toolboxSelected = true
                        },
                    ),
            )
        }
    }
    // fa-asr DLC 包：未导入连行都没有（两态）；已导入才出现装载开关行（分类判据见 docs/dlc/package-classification.md）。
    if (state.asrModelState != AsrModelState.NotImported) {
        Spacer(Modifier.height(8.dp))
        SettingsCard {
            SettingsSwitchRow(
                label = stringResource(R.string.settings_dlc_asr_enable),
                checked = state.asrMainEnabled,
                darkTheme = darkTheme,
                onCheckedChange = { if (!selecting) viewModel.updateAsrMainEnabled(it) },
                modifier = Modifier
                    .background(selectingTint.takeIf { selecting && asrSelected } ?: Color.Transparent)
                    .combinedClickable(
                        onClick = { if (selecting) asrSelected = !asrSelected },
                        onLongClick = {
                            selecting = true
                            asrSelected = true
                        },
                    ),
            )
        }
    }
    // fa-screen-translate DLC 包：未导入连行都没有，已导入才出现装载开关行。
    if (state.translationModelState != TranslationModelState.NotImported) {
        Spacer(Modifier.height(8.dp))
        SettingsCard {
            SettingsSwitchRow(
                label = stringResource(R.string.settings_dlc_translation_enable),
                checked = state.translationEnabled,
                darkTheme = darkTheme,
                onCheckedChange = { if (!selecting) viewModel.updateTranslationEnabled(it) },
                modifier = Modifier
                    .background(selectingTint.takeIf { selecting && translationSelected } ?: Color.Transparent)
                    .combinedClickable(
                        onClick = { if (selecting) translationSelected = !translationSelected },
                        onLongClick = { selecting = true; translationSelected = true },
                    ),
                // 目标语言按钮：文字用该语言自身写法（autonym：English / 简体中文 / 繁體中文 / 日本語…），
                // 所见即所得；点击弹列表切换。不新增多语言字符串——语言名本就是 TranslationLang 数据。
                labelTrailing = {
                    TextButton(onClick = { if (!selecting) showLangDialog = true }) {
                        Text(
                            TranslationLang.find(state.translationTargetLang)?.autonym
                                ?: TranslationLang.DEFAULT_CODE,
                        )
                    }
                },
            )
        }
    }

    // 翻译目标语言选择弹窗：选项显示该语言自身写法（autonym，所见即所得），点选即落盘；prompt 另用 enName
    if (showLangDialog) {
        AlertDialog(
            onDismissRequest = { showLangDialog = false },
            title = { Text(stringResource(R.string.settings_translation_target_lang)) },
            text = {
                // 单列 + 可滚动：小窗口里三列会挤得乱七八糟，38 项竖排滚动选（不滚动只显示前 ~14 项）
                Column(
                    Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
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

    state.dlcImportError?.let { message ->
        Spacer(Modifier.height(8.dp))
        Text(
            text = message,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.error,
            modifier = Modifier.padding(horizontal = 16.dp),
        )
    }

    // 多选态登记：垃圾桶/✕ 的实际渲染在设置页 FAB 槽（与 ＋ 同层）
    DlcFabState.selecting = selecting
    DlcFabState.onExitSelecting = {
        selecting = false
        embeddingSelected = false
        toolboxSelected = false
    }
    DlcFabState.onUnload = {
        selecting = false
        if (embeddingSelected) viewModel.unloadDlcEmbeddingPack()
        if (toolboxSelected) viewModel.unloadDlcToolboxPack()
        embeddingSelected = false
        toolboxSelected = false
    }
}

/** FAB 槽与内容层之间共享的多选态：内容层置位，FAB 槽读取渲染。 */
internal object DlcFabState {
    var selecting: Boolean by mutableStateOf(false)
    var onExitSelecting: (() -> Unit)? = null
    var onUnload: (() -> Unit)? = null
}

/**
 * DLC 导入按钮（设置页 FAB 槽位渲染）：**圆角正方形**，底色取聊天气泡那一色
 * （`surfaceVariant`）。不用 Material 的 FAB——那颗是圆形高举按钮，这里要的是
 * "一个能点的方块"，位置交给 Scaffold：固定屏幕右下角，与内容不在一个层面。
 * 导入进行中变圈不吃点：同一包 262MB 落两次盘，重复点会各开一个选择器。
 *
 * 多选态下：＋ 逆时针转 45° 成 ✕（点 ✕ 退出，+45° 回 ＋），垃圾桶出现在左侧——
 * 复用「位置大小」页那颗 [R.drawable.ic_ash_bin]，点即卸载、无确认弹窗
 * （与小组件页「垃圾桶=确认本身」同一裁决）。
 */
@Composable
internal fun DlcImportFab(
    state: SettingsUiState,
    viewModel: SettingsViewModel,
    modifier: Modifier = Modifier,
) {
    val pickPack = filePickerHost(viewModel.useBuiltinFilePicker()) { uri ->
        uri?.let { viewModel.importDlcPack(it) }
    }
    val busy = state.dlcPackBusy ||
        state.ppOcrModelState == PpOcrModelState.Importing ||
        state.smolVlmModelState == SmolVlmModelState.Importing ||
        state.embeddingModelState == EmbeddingModelState.Importing
    val selecting = DlcFabState.selecting

    // ＋（0°）↔ ✕（-45°）：进出多选各 ±45°，动画给足 180ms
    val rotation by animateFloatAsState(
        targetValue = if (selecting) -45f else 0f,
        animationSpec = tween(180),
        label = "dlcFabRotation",
    )

    Row(
        modifier = modifier,
        horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (selecting) {
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(MaterialTheme.colorScheme.errorContainer)
                    .clickable { DlcFabState.onUnload?.invoke() },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_ash_bin),
                    contentDescription = stringResource(R.string.settings_dlc_unload_desc),
                    tint = MaterialTheme.colorScheme.onErrorContainer,
                    modifier = Modifier.size(width = 22.dp, height = 27.dp),
                )
            }
        }
        Box(
            modifier = Modifier
                .size(48.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(
                    if (selecting) MaterialTheme.colorScheme.errorContainer
                    else MaterialTheme.colorScheme.surfaceVariant
                )
                .rotate(rotation)
                .clickable(enabled = !busy) {
                    if (selecting) DlcFabState.onExitSelecting?.invoke()
                    else pickPack.open(listOf("application/zip", "application/octet-stream"))
                },
            contentAlignment = Alignment.Center
        ) {
            if (busy && !selecting) {
                CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.dp)
            } else {
                Icon(
                    painter = painterResource(R.drawable.ic_dlc_add),
                    contentDescription = stringResource(
                        if (selecting) R.string.settings_dlc_exit_select_desc
                        else R.string.settings_dlc_import_desc
                    ),
                    tint = if (selecting) MaterialTheme.colorScheme.onErrorContainer
                    else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(24.dp)
                )
            }
        }
    }
}
