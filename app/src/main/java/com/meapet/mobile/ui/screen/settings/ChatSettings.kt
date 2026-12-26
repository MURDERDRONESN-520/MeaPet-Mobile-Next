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

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import com.meapet.mobile.ui.component.filePickerHost
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import kotlinx.coroutines.delay
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.viewmodel.compose.viewModel
import com.meapet.mobile.R
import com.meapet.mobile.settings.SettingsKeys
import com.meapet.mobile.viewmodel.SettingsUiState
import com.meapet.mobile.viewmodel.SettingsViewModel

// ═══════════════════════════════════════════════════
//  对话：System Prompt 与记忆系统
// ═══════════════════════════════════════════════════

/**
 * 日记生成开关（unified-ack-gates：AckGate.DIARY 的 enabled 真值）：
 * 出厂开（旧默认档）。关掉 = 日切补记与「现在写日记」都不发请求（已写的日记不动）。
 * 说明行只给状态提示，介绍归统一知情页那条告知（人裁 2026-11-15：介绍不进开关行）。
 */
@Composable
internal fun DiaryGenerationSection(state: SettingsUiState, viewModel: SettingsViewModel, darkTheme: Boolean) {
    SectionTitle(stringResource(R.string.settings_diary_generation_title))
    SettingsSwitchRow(
        label = stringResource(R.string.settings_diary_generation_enable),
        description = stringResource(
            if (state.diaryGenerationEnabled) R.string.settings_diary_generation_on
            else R.string.settings_diary_generation_off
        ),
        checked = state.diaryGenerationEnabled,
        darkTheme = darkTheme,
        onCheckedChange = { enabled -> viewModel.updateDiaryGenerationEnabled(enabled) },
    )
}

/**
 * System Prompt 编辑区。
 *
 * 「恢复默认」立即生效（本地编辑态 + 落盘），随后由设置页的撤销条给一次反悔机会：
 * 撤销条是页面级能力，不属于这个叶子组件。
 */
@Composable
internal fun SystemPromptSection(
    viewModel: SettingsViewModel,
    local: SettingsLocalState
) {
    SectionTitle("System Prompt")

    Column {
        OutlinedTextField(
            value = local.systemPrompt,
            onValueChange = { local.updateSystemPrompt(it) },
            modifier = Modifier
                .fillMaxWidth()
                .height(120.dp)
                .saveOnFocusChange { viewModel.saveSystemPrompt(local.systemPrompt) },
            maxLines = 6
        )

        Spacer(Modifier.height(8.dp))

        // 恢复默认：先改本地编辑态让文本框立刻变化，再异步落盘并开撤销窗口。
        // 快照由 ViewModel 从传入的旧文本取——用户可能改完还没失焦保存，
        // 用 DataStore 里的值当快照会把眼前内容丢掉。
        // i18n L4-B：复位 = 删键 = 出厂跟随语言；文本框立即换成**当前语言**的变体。
        val isDefault = local.systemPrompt == viewModel.currentFactoryPrompt()
        OutlinedButton(
            onClick = {
                val previous = local.systemPrompt
                local.updateSystemPrompt(viewModel.currentFactoryPrompt())
                viewModel.resetSystemPrompt(previous)
            },
            // 已是默认值就置灰：没有可重置的内容（与背景壁纸的「恢复默认」一致）
            enabled = !isDefault,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(
                text = stringResource(R.string.settings_reset_default),
                color = MaterialTheme.colorScheme.primary
            )
        }
    }
}


/**
 * 语义嵌入（端侧 Qwen3-Embedding）：模型导入面 + 功能开关，整区落在对话页
 * （dlc-as-plain-import 步 5：它服务的检索发生在对话，`ChatService` 是它唯一功能消费点）。
 *
 * 实测缺口如实登记（提案定 4）：这一格此前在对话页从来没有过，是**新做**、不是还原。
 *
 * 形状对齐语音页/识屏页的模型卡：这一区**照渲染**，开关只管「用不用」；导入面在不在
 * 取决于模型在不在（要素①）。开关关掉或模型不在 ⇒ 端侧 dense 腿不跑、启动回填不跑
 * （两重防护在 `AppContainer.warmUp` 与 `EmbeddingIndexer.backfillAll`，本步不动）——
 * 检索落字面/标签路；云端语义回退是另一条路、不受这个开关决定（措辞如实，不写成「检索整个关掉」）。
 */
@Composable
internal fun EmbeddingSection(state: SettingsUiState, viewModel: SettingsViewModel, darkTheme: Boolean) {
    val modelReady = state.embeddingModelState is com.meapet.mobile.knowledge.embedding.EmbeddingModelState.Ready

    SectionTitle(stringResource(R.string.settings_section_embedding))

    EmbeddingModelCard(state, viewModel)

    Spacer(Modifier.height(8.dp))
    SettingsSwitchRow(
        label = stringResource(R.string.settings_embedding_main),
        description = stringResource(embeddingMainNoticeRes(modelReady, state.embeddingEnabled)),
        checked = state.embeddingEnabled && modelReady,
        darkTheme = darkTheme,
        onCheckedChange = { viewModel.updateEmbeddingEnabled(it) },
        enabled = modelReady,
    )
}

/**
 * 「启用语义嵌入」那行的可读文案：现值，不是许诺（同 `asrMainNoticeRes` / `translationMainNoticeRes` 的形状）。
 * 关态不得写成「检索关闭」——字面路常驻、云端语义回退另有开关口径。
 */
internal fun embeddingMainNoticeRes(modelReady: Boolean, enabled: Boolean): Int =
    when {
        !modelReady -> R.string.settings_embedding_need_model
        enabled -> R.string.settings_embedding_main_on
        else -> R.string.settings_embedding_main_off
    }

/**
 * 嵌入模型状态卡（Qwen3-Embedding-0.6B int8 + 词表，约 625MB）。
 * 与语音识别 / 翻译 / OCR / 本地识图 / 发声的模型卡同形：**只有本地导入**一条路，不下载、不打进 APK。
 * 删模型只删模型文件——已算好的向量是旁挂派生物，同模型同维度再导入仍然有效（原 DLC 卸载口径）。
 */
@Composable
private fun EmbeddingModelCard(state: SettingsUiState, viewModel: SettingsViewModel) {
    val pickZip = filePickerHost(viewModel.useBuiltinFilePicker()) { uri ->
        uri?.let { viewModel.importEmbeddingModelZip(it) }
    }
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.3f),
        shape = RoundedCornerShape(12.dp),
    ) {
        Column(Modifier.fillMaxWidth().padding(16.dp)) {
            when (val st = state.embeddingModelState) {
                is com.meapet.mobile.knowledge.embedding.EmbeddingModelState.Ready -> {
                    Text(stringResource(R.string.settings_embedding_model_ready), style = MaterialTheme.typography.bodyLarge)
                    Text(
                        stringResource(R.string.settings_embedding_model_ready_desc),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(onClick = { viewModel.deleteEmbeddingModel() }) {
                        Text(stringResource(R.string.settings_model_delete))
                    }
                }
                is com.meapet.mobile.knowledge.embedding.EmbeddingModelState.Importing -> {
                    Text(stringResource(R.string.settings_embedding_model_importing), style = MaterialTheme.typography.bodyLarge)
                    Text(
                        stringResource(R.string.settings_unpack_wait),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(8.dp))
                    CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.dp)
                }
                is com.meapet.mobile.knowledge.embedding.EmbeddingModelState.Error -> {
                    Text(stringResource(R.string.settings_import_failed), style = MaterialTheme.typography.bodyLarge)
                    Text(st.message, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(
                        onClick = { pickZip.open(listOf("application/zip", "application/octet-stream")) },
                    ) { Text(stringResource(R.string.settings_import_again)) }
                }
                is com.meapet.mobile.knowledge.embedding.EmbeddingModelState.NotImported -> {
                    Text(stringResource(R.string.settings_embedding_model_not_imported), style = MaterialTheme.typography.bodyLarge)
                    Text(
                        stringResource(R.string.settings_embedding_model_not_imported_desc),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(
                        onClick = { pickZip.open(listOf("application/zip", "application/octet-stream")) },
                    ) { Text(stringResource(R.string.settings_import_local)) }
                }
            }
        }
    }
}

/**
 * 五子棋棋风（#7）：与提示词同属"Mea 是什么性格"，故此页可改。
 * 只影响引擎评估权重，不改棋规；三档对应冷静稳健 / 均衡 / 激进。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun GomokuStyleSection(state: SettingsUiState, viewModel: SettingsViewModel) {
    SectionTitle(stringResource(R.string.settings_gomoku_style_title))
    Text(
        text = stringResource(R.string.settings_gomoku_style_desc),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Spacer(Modifier.height(6.dp))
    // 用 FlowRow 自动换行：窄屏 / 大字体下三个 FilterChip 不会挤出屏幕或互相覆盖。
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        com.meapet.mobile.game.GomokuStyle.entries.forEach { style ->
            FilterChipLike(
                label = stringResource(when (style) {
                    com.meapet.mobile.game.GomokuStyle.DEFENSIVE -> R.string.game_style_defensive
                    com.meapet.mobile.game.GomokuStyle.BALANCED -> R.string.game_style_balanced
                    com.meapet.mobile.game.GomokuStyle.AGGRESSIVE -> R.string.game_style_aggressive
                }),
                selected = state.gomokuStyle == style,
                enabled = true,
                onClick = { viewModel.setGomokuStyle(style) },
            )
        }
    }
}

/**
 * 电池优化入口（pet-keepalive K2，第十九层裁定 20:17:35）：豁免**不是在场的前提**——
 * 设置页「对话」常驻可后补入口，点击走系统 `ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`
 * 对话框；用户拒绝即止、不再劝，无豁免时在场走低频降级且观测显式（本行状态即观测面）。
 *
 * 本入口不附带任何主动提醒路径（0 次提醒 ≤ 「至多一次」）；已允许时点击不再弹对话框，
 * 避免在用户已配合后重复打扰。
 *
 * 状态刷新（修「假的未允许」）：系统对话框返回时不一定发 ON_RESUME，且用户点「允许」后
 * DeviceIdleController 白名单落盘可能略晚于返回那一刻——只读 ON_RESUME 会把旧 false 定格成
 * 假的「未允许」。故三条并施：① `startActivityForResult` 回调保证对话框返回即复查；
 * ② ON_RESUME 复查（覆盖从系统设置页手动返回等路径）；③ 每次复查后短延迟 400ms 再读一次
 * 系统真值，覆盖白名单异步落盘。复查纯只读，不构成提醒、不劝导。
 */
@Composable
internal fun BatteryOptimizationSection() {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var ignored by remember { mutableStateOf(isIgnoringBatteryOptimizations(context)) }
    /** 每次「回到 APP」递增，驱动一次短延迟复查（覆盖系统白名单异步落盘）。 */
    var refreshSeq by remember { mutableIntStateOf(0) }
    LaunchedEffect(refreshSeq) {
        if (refreshSeq == 0) return@LaunchedEffect
        delay(400L)
        ignored = isIgnoringBatteryOptimizations(context)
    }
    val requestDialog = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        // 系统对话框返回即读系统真值（不依赖 resultCode：允许/拒绝都以后果为准）
        ignored = isIgnoringBatteryOptimizations(context)
        refreshSeq++
    }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                ignored = isIgnoringBatteryOptimizations(context)
                refreshSeq++
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = !ignored) {
                runCatching {
                    requestDialog.launch(
                        Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS)
                            .setData(Uri.parse("package:${context.packageName}"))
                    )
                }
            }
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                stringResource(R.string.settings_battery_optimization_title),
                style = MaterialTheme.typography.bodyLarge,
            )
            Text(
                stringResource(
                    if (ignored) R.string.settings_battery_optimization_allowed
                    else R.string.settings_battery_optimization_not_allowed
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

private fun isIgnoringBatteryOptimizations(context: Context): Boolean =
    context.getSystemService(PowerManager::class.java)
        .isIgnoringBatteryOptimizations(context.packageName)

