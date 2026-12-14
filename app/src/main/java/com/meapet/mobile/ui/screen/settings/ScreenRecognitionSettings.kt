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

import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import rikka.shizuku.Shizuku
import com.meapet.mobile.R
import com.meapet.mobile.screen.InstalledApp
import com.meapet.mobile.screen.SCREEN_VISION_MAX_FAILURES
import com.meapet.mobile.screen.visionBranchLocks
import com.meapet.mobile.screen.ScreenRecognitionAccess
import com.meapet.mobile.shizuku.ShizukuAuth
import com.meapet.mobile.screen.vision.SmolVlmModelState
import com.meapet.mobile.screen.ocr.PpOcrModelState
import com.meapet.mobile.ui.component.filePickerHost
import com.meapet.mobile.viewmodel.SettingsUiState
import com.meapet.mobile.viewmodel.SettingsViewModel

// ═══════════════════════════════════════════════════
//  识屏：总开关 + 无障碍状态 + 周期参数入口 + 黑名单页入口
// ═══════════════════════════════════════════════════

/**
 * 识屏页的**四块**（人 2026-11-06 裁：对照对话两块、语音三块，识屏原先整页一张卡，
 * 视觉上把「前台检测 / 图像通道 / 周期看 / 黑名单」全做成了「识屏总开关」的子项）。
 * 调用方每块套一张 SettingsCard，这里只负责各块的内容。
 */

/**
 * 块一：总开关 + 前台检测。
 *
 * 总开关自己**永远不灰**（灰了就没法开）；前台检测是它的下游，关着就变灰不可点。
 * 从系统无障碍页回来时重读服务态——三档读数（未启用 / 已启用但没绑上 / 已连上）都在卡片里说。
 */
@Composable
internal fun ScreenRecognitionMasterCard(
    state: SettingsUiState,
    viewModel: SettingsViewModel,
    darkTheme: Boolean,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    // 从系统无障碍设置返回时刷新服务启用态（前台检测能不能真跑起来取决于它）。
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) viewModel.refreshScreenRecognitionServiceEnabled()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    Box(Modifier.fillMaxWidth()) {
        SettingsSwitchRow(
            label = stringResource(R.string.settings_screen_master),
            description = stringResource(
                screenMasterNoticeRes(state.screenRecEnabled, state.screenServiceState)
            ),
            checked = state.screenRecEnabled,
            darkTheme = darkTheme,
            onCheckedChange = { viewModel.updateScreenRecognitionEnabled(it) }
        )
    }

    // 「启动无障碍」：原双击菜单项移到这里（总开关下、前台检测上）。经 Shizuku 补救授权串+回读。
    // 不受识屏总开关管——无障碍是系统侧事实，与本案开关无关（同 Shizuku 格口径）。
    OutlinedButton(
        onClick = {
            scope.launch {
                val ok = viewModel.rescueScreenA11y()
                android.widget.Toast.makeText(
                    context,
                    if (ok) R.string.overlay_bubble_a11y_enabled
                    else R.string.overlay_bubble_a11y_need_shizuku,
                    android.widget.Toast.LENGTH_SHORT,
                ).show()
            }
        },
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(stringResource(R.string.overlay_menu_enable_accessibility))
    }

    Spacer(Modifier.height(8.dp))
    Column(modifier = Modifier.blockedWhen(!state.screenRecEnabled)) {
        Box(Modifier.fillMaxWidth()) {
            ServiceStatusCard(
                state = state.screenServiceState,
                onOpenAccessibilitySettings = {
                    runCatching {
                        context.startActivity(
                            Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        )
                    }
                }
            )
        }
    }

    // Shizuku 格不受识屏总开关管：授权面是系统侧事实，与本案开关无关（第一步只给入口）。
    Spacer(Modifier.height(8.dp))
    ShizukuStatusCard()

    if (!state.screenRecEnabled) {
        Spacer(Modifier.height(8.dp))
        Text(
            text = stringResource(R.string.settings_screen_master_off_hint),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/**
 * 块二：图像通道（OCR 与画面两路）。
 *
 * 「启用识图」是**伞开关**：它关掉时，云端与本地两枝都不存在（不渲染），
 * 画面既不发出去也不在本机看。伞开着时，云端与本地**二选一**（人 2026-11-06 裁）：
 * 开云端任一档会自动关本地，开本地会自动关云端两档；没被选中的那一枝整块变灰不可点，
 * 并给一句为什么——灰而不说原因，用户会以为那一枝坏了。
 *
 * 锁的方向**不对称**：本地枝"云端一开就锁"，云端枝只在"本地独占"时锁。因为两枝同时为真在
 * 改版前是合法状态（老配置与老备份都可能带过来），双向都锁等于把页面锁死；给云端留活口，
 * 它一被操作就把本地关掉，旧状态就此收拢，优先级也和 `resolveScreenRoute` 一致。
 */
@Composable
internal fun ScreenImageChannelCard(
    state: SettingsUiState,
    viewModel: SettingsViewModel,
    local: SettingsLocalState,
    darkTheme: Boolean,
) {
    val cloudPicked = state.screenVisionChatModel || state.screenVisionTwoModel
    val localPicked = state.screenLocalVisionEnabled
    // 锁的方向不对称，理由见 visionBranchLocks 的注释
    val (cloudLocked, localLocked) = visionBranchLocks(cloudPicked, localPicked)

    var channelOpen by rememberSaveable { mutableStateOf(false) }

    Box(Modifier.fillMaxWidth()) {
        CollapsibleSection(
            title = stringResource(R.string.settings_screen_section_channel),
            summary = imageChannelSummary(state),
            expanded = channelOpen,
            onToggle = { channelOpen = !channelOpen }
        ) {
            val ocrApiSupported = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R
            val ocrModelReady = state.ppOcrModelState is PpOcrModelState.Ready
            SettingsSwitchRow(
                label = stringResource(R.string.settings_screen_channel_enable),
                description = when {
                    !ocrApiSupported -> stringResource(R.string.settings_screen_channel_need_api)
                    !ocrModelReady -> stringResource(R.string.settings_screen_channel_need_model)
                    state.screenOcrEnabled -> stringResource(R.string.settings_screen_channel_on)
                    else -> stringResource(R.string.settings_screen_channel_off)
                },
                checked = state.screenOcrEnabled && ocrApiSupported && ocrModelReady,
                darkTheme = darkTheme,
                onCheckedChange = { viewModel.updateScreenOcrEnabled(it) },
                enabled = ocrApiSupported && ocrModelReady
            )
            // 导入口就在这一页（dlc-as-plain-import 步 2 还原 a8109868 删掉的形状）：
            // 模型卡与开关同分区，资源没进来时上面那句描述实话写明"需先导入"。
            // 不放指路文字：设置页只承担设置，不承担教学（人 2026-11-15 裁）
            Spacer(Modifier.height(8.dp))
            OcrModelCard(state, viewModel)

            Spacer(Modifier.height(12.dp))
            // 洞框在伞开关这一行：云端/本地两枝要伞拨开才存在，洞框不住不存在的节点
            Box(Modifier.fillMaxWidth()) {
                SettingsSwitchRow(
                    label = stringResource(R.string.settings_screen_vision_enable),
                    // 伞开关不给说明（人 2026-11-15 裁：状态提示可以，介绍不行）——
                    // 开没开、走云端还是本地，由下面两节的现值摘要各说各的
                    checked = state.screenVisionEnabled,
                    darkTheme = darkTheme,
                    onCheckedChange = { viewModel.updateScreenVisionEnabled(it) }
                )
            }

            // 入口恒在（不是 DLC 的「开关关了就不渲染」）：识图伞开关关掉时整段置灰不可点，
            // 但小节与里面的模型卡仍在——用户看得见「这里有识图、模型在不在」，而不是开关一关
            // 整块凭空消失。模型卡是否恒在由它自己决定（它本就无条件渲染）。
            Column(modifier = Modifier.blockedWhen(!state.screenVisionEnabled)) {
                Spacer(Modifier.height(8.dp))
                var cloudOpen by rememberSaveable { mutableStateOf(true) }
                // 云端这枝只在"本地独占"时才锁。不能写成 blockedWhen(localPicked)：
                // 改之前两格本来就允许同时开（老配置、老备份恢复出来都可能是 both-on），
                // 双向都锁就成了死锁——两枝一起灰，用户谁也点不动，只能去关伞开关。
                // 优先级与 resolveScreenRoute 一致：云端赢，所以 both-on 时云端仍可操作，
                // 用户在这里动一下云端任一档，就顺带把本地那格自动关掉（互斥单选收拢旧状态）。
                Column(modifier = Modifier.blockedWhen(cloudLocked)) {
                    CollapsibleSection(
                        title = stringResource(R.string.settings_screen_cloud_section),
                        summary = cloudVisionSummary(state),
                        expanded = cloudOpen,
                        onToggle = { cloudOpen = !cloudOpen }
                    ) {
                        SettingsSwitchRow(
                            label = stringResource(R.string.settings_screen_cloud_chat_model),
                            checked = state.screenVisionChatModel,
                            darkTheme = darkTheme,
                            onCheckedChange = { viewModel.updateScreenVisionChatModel(it) }
                        )
                        Spacer(Modifier.height(8.dp))
                        SettingsSwitchRow(
                            label = stringResource(R.string.settings_screen_cloud_two_model),
                            checked = state.screenVisionTwoModel,
                            darkTheme = darkTheme,
                            onCheckedChange = { viewModel.updateScreenVisionTwoModel(it) },
                            enabled = !state.screenVisionChatModel
                        )
                        Spacer(Modifier.height(8.dp))
                        OutlinedTextField(
                            value = local.visionModel,
                            onValueChange = { local.updateVisionModel(it) },
                            label = { Text(stringResource(R.string.settings_screen_cloud_model_label)) },
                            placeholder = { Text(stringResource(R.string.settings_screen_cloud_model_hint)) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .saveOnFocusChange { viewModel.updateScreenVisionModel(local.visionModel) },
                            singleLine = true,
                            enabled = !state.screenVisionChatModel && state.screenVisionTwoModel
                        )
                        Spacer(Modifier.height(8.dp))
                        OutlinedButton(
                            onClick = { viewModel.startVisionProbe() },
                            enabled = !state.visionProbeRunning,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(if (state.visionProbeRunning) stringResource(R.string.settings_screen_cloud_probing)
                            else stringResource(R.string.settings_screen_cloud_probe))
                        }
                        state.visionProbeMessage?.let { msg ->
                            Text(
                                text = msg,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(top = 6.dp)
                            )
                        }
                        if (state.screenVisionFailCount >= SCREEN_VISION_MAX_FAILURES) {
                            Text(
                                text = stringResource(
                                    R.string.settings_screen_cloud_fail_fmt,
                                    state.screenVisionFailCount
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error,
                                modifier = Modifier.padding(top = 6.dp)
                            )
                        }
                    }
                }
                if (cloudLocked) {
                    Text(
                        text = stringResource(R.string.settings_screen_cloud_locked),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 4.dp)
                    )
                }

                // 本地这一枝：导入口就在这一页（dlc-as-plain-import 步 2 还原被 DLC 搬走前的形状）。
                // 折叠小节里模型卡与开关同区；运行时生效只看伞开关与它自己那格
                // （闸在 ScreenRecognitionController 的 localVisionActive，不只在这儿藏）
                Spacer(Modifier.height(8.dp))
                var localVisionOpen by rememberSaveable { mutableStateOf(true) }
                Column(modifier = Modifier.blockedWhen(localLocked)) {
                    CollapsibleSection(
                        title = stringResource(R.string.settings_screen_local_section),
                        summary = localVisionSummary(state),
                        expanded = localVisionOpen,
                        onToggle = { localVisionOpen = !localVisionOpen }
                    ) {
                        SmolVlmModelCard(state, viewModel)
                        Spacer(Modifier.height(8.dp))
                        val visionModelReady = state.smolVlmModelState is SmolVlmModelState.Ready
                        // 这一格在你的树里没有，但我留着：它是"要不要在本机多花 10–30 秒看图"的
                        // 唯一 opt-in。导入了模型就自动看图，等于把成本与隐私决定权交给"装过模型"
                        SettingsSwitchRow(
                            label = stringResource(R.string.settings_screen_local_enable),
                            description = when {
                                !visionModelReady -> stringResource(R.string.settings_screen_local_need_model)
                                state.screenLocalVisionEnabled ->
                                    stringResource(R.string.settings_screen_local_on)
                                else -> stringResource(R.string.settings_screen_local_off)
                            },
                            checked = state.screenLocalVisionEnabled && visionModelReady,
                            darkTheme = darkTheme,
                            onCheckedChange = { viewModel.updateScreenLocalVisionEnabled(it) },
                            enabled = visionModelReady
                        )
                    }
                }
                if (localLocked) {
                    Text(
                        text = stringResource(R.string.settings_screen_local_locked),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 4.dp)
                    )
                }
            }
        }
    }
}

/** 块三：周期看（原「周期自动档」）。总开关关着时整块变灰不可点。 */
@Composable
internal fun ScreenAutoTriggerCard(
    state: SettingsUiState,
    viewModel: SettingsViewModel,
    darkTheme: Boolean,
) {
    var autoOpen by rememberSaveable { mutableStateOf(false) }

    Column(modifier = Modifier.blockedWhen(!state.screenRecEnabled)) {
        Box(Modifier.fillMaxWidth()) {
            CollapsibleSection(
                title = stringResource(R.string.settings_screen_section_auto),
                summary = autoTriggerSummary(state),
                expanded = autoOpen,
                onToggle = { autoOpen = !autoOpen }
            ) {
                SettingsSwitchRow(
                    label = stringResource(R.string.settings_screen_auto_enable),
                    description = if (state.screenAutoTriggerEnabled)
                        stringResource(R.string.settings_screen_auto_on)
                    else
                        stringResource(R.string.settings_screen_auto_off),
                    checked = state.screenAutoTriggerEnabled,
                    darkTheme = darkTheme,
                    onCheckedChange = { viewModel.updateScreenAutoTriggerEnabled(it) }
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    stringResource(R.string.settings_screen_auto_rhythm),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = ALPHA_FAINT_TEXT)
                )
                Spacer(Modifier.height(6.dp))
                val interval = state.screenRecIntervalSec.toFloat().coerceIn(SCREEN_REC_INTERVAL_RANGE)
                var intervalDraft by remember(state.screenRecIntervalSec) { mutableStateOf(interval) }
                Text(
                    text = stringResource(R.string.settings_screen_auto_interval_fmt, intervalDraft.toInt()),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Slider(
                    value = intervalDraft,
                    onValueChange = { intervalDraft = it },
                    onValueChangeFinished = { viewModel.updateScreenRecognitionIntervalSec(intervalDraft.toInt()) },
                    valueRange = SCREEN_REC_INTERVAL_RANGE,
                    steps = SCREEN_REC_INTERVAL_STEPS,
                    modifier = Modifier.fillMaxWidth(),
                    colors = SliderDefaults.colors(inactiveTrackColor = sliderTrackColor(darkTheme))
                )
                val jitter = state.screenRecJitterSec.toFloat().coerceIn(SCREEN_REC_JITTER_RANGE)
                var jitterDraft by remember(state.screenRecJitterSec) { mutableStateOf(jitter) }
                Text(
                    text = stringResource(R.string.settings_screen_auto_jitter_fmt, jitterDraft.toInt()),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Slider(
                    value = jitterDraft,
                    onValueChange = { jitterDraft = it },
                    onValueChangeFinished = { viewModel.updateScreenRecognitionJitterSec(jitterDraft.toInt()) },
                    valueRange = SCREEN_REC_JITTER_RANGE,
                    steps = SCREEN_REC_JITTER_STEPS,
                    modifier = Modifier.fillMaxWidth(),
                    colors = SliderDefaults.colors(inactiveTrackColor = sliderTrackColor(darkTheme))
                )
            }
        }
    }
}

/** 块四：进第三级黑名单页的入口。总开关关着时同样变灰不可点。 */
@Composable
internal fun ScreenBlacklistCard(state: SettingsUiState, onOpenBlacklist: () -> Unit) {
    Column(modifier = Modifier.blockedWhen(!state.screenRecEnabled)) {
        Box(Modifier.fillMaxWidth()) {
            Surface(
                modifier = Modifier.fillMaxWidth().clickable(onClick = onOpenBlacklist),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = ALPHA_CARD_BG),
                shape = RoundedCornerShape(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(stringResource(R.string.settings_page_blacklist), style = MaterialTheme.typography.bodyLarge)
                        Text(
                            text = if (state.screenRecBlacklist.isEmpty())
                                stringResource(R.string.settings_screen_blacklist_empty)
                            else stringResource(
                                R.string.settings_screen_blacklist_count_fmt,
                                state.screenRecBlacklist.size
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = ALPHA_MUTED_TEXT)
                        )
                    }
                }
            }
        }
    }
}

/**
 * 变灰**且不吃触摸**（人 2026-11-06 裁：总开关关着时下面各项"变灰且不可点"）。
 *
 * 只加 alpha 不够——里面的开关照样能点，那等于灰给用户看、行为上却允许他改；
 * 这里在 Initial 通道把这一子树的每颗事件都吞掉，触摸到不了里面的控件。
 */
@Composable
internal fun Modifier.blockedWhen(blocked: Boolean): Modifier =
    if (!blocked) this
    else this
        .alpha(0.4f)
        .pointerInput(blocked) {
            awaitEachGesture {
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    event.changes.forEach { it.consume() }
                }
            }
        }

/**
 * 识屏总开关那一行的说明。**开启后的后果写在关闭态这一支**——告知要落在拨开关之前，
 * 不是拨完之后（用户 2026-10-30 裁：「文案已经承担了弹窗的功能，不应该强行分割」）。
 * L3 资源化后这里只钉**分支映射**：哪一态给哪条资源，文案本体在三语 strings.xml。
 */
@StringRes
internal fun screenMasterNoticeRes(enabled: Boolean, service: ScreenRecognitionAccess.ServiceState): Int =
    when {
        !enabled -> R.string.settings_screen_master_off
        // 只有服务真在场，"可读"才是现值而不是许诺
        service == ScreenRecognitionAccess.ServiceState.BOUND -> R.string.settings_screen_master_bound
        service == ScreenRecognitionAccess.ServiceState.ENABLED_NOT_BOUND -> R.string.settings_screen_master_not_bound
        else -> R.string.settings_screen_master_absent
    }

/**
 * 系统里已启用、服务却没绑上时的指引。与「你还没开」那种指引不是一种病，
 * 不能拿同一句话糊：这句是「你开了，是系统绑不动」。
 *
 * 实测形态：`W ActivityManager: bindService exceeded max service connection number per
 * process, callerApp:system intent:{cmp=com.meapet.mobile/.screen.ScreenRecognitionService}`
 * ——system_server 自己的每进程服务连接数占满了，任何新服务都绑不上，与本包无关。
 */
@StringRes
internal fun accessibilityBoundNoticeRes(): Int = R.string.settings_screen_service_bound_notice

// 未启用态的长介绍（含 Android 13+ 受限设置那步）已整体撤出设置页（人 2026-11-15 裁：
// 前台检测的大长串介绍去除）；受限设置只留「去系统设置」按钮，不在此展开教学。

// ── 折叠小节的现值摘要：收起时也要读得出"这一节现在是什么情形"，且只报现值不报许诺 ──
// 选支是纯函数（单测钉住分支映射），组合期再 stringResource 解析成串。

/**
 * 图像通道：OCR 与识图两路各自的现值。
 *
 * OCR 这一侧只报它自己那格的开关——模型在不在由那一格自己的描述与模型卡说，
 * 摘要不掺"装载"这一档（装载轴已随 dlc-as-plain-import 退役）。
 */
internal fun imageChannelSummaryParts(state: SettingsUiState): Pair<Int, Int> =
    (if (state.screenOcrEnabled) R.string.settings_screen_ocr_on else R.string.settings_screen_ocr_off) to
        (if (state.screenVisionEnabled) R.string.settings_screen_vision_on else R.string.settings_screen_vision_off)

@Composable
internal fun imageChannelSummary(state: SettingsUiState): String {
    val (ocr, vision) = imageChannelSummaryParts(state)
    return stringResource(R.string.settings_screen_summary_join_fmt, stringResource(ocr), stringResource(vision))
}

/** 云端识图：走哪条支就说什么，「已选转发但没填模型」不冒充两模型支。 */
@StringRes
internal fun cloudVisionSummaryRes(state: SettingsUiState): Int = when {
    state.screenVisionChatModel -> R.string.settings_screen_cloud_direct
    state.screenVisionTwoModel && state.screenVisionModel.isNotBlank() -> R.string.settings_screen_cloud_forward_fmt
    state.screenVisionTwoModel -> R.string.settings_screen_cloud_forward_no_model
    else -> R.string.settings_screen_cloud_none
}

@Composable
internal fun cloudVisionSummary(state: SettingsUiState): String =
    when (val res = cloudVisionSummaryRes(state)) {
        R.string.settings_screen_cloud_forward_fmt -> stringResource(res, state.screenVisionModel)
        else -> stringResource(res)
    }

/** 端侧识图：模型状态 + 那一路的开关。成本（10–30 秒）写在开关描述里，这里只报有没有。 */
internal fun localVisionSummaryParts(state: SettingsUiState): Pair<Int, Int> {
    val ready = state.smolVlmModelState is SmolVlmModelState.Ready
    return (if (ready) R.string.settings_screen_local_ready else R.string.settings_screen_local_not_ready) to
        if (ready && state.screenLocalVisionEnabled) R.string.settings_screen_local_watch_on
        else R.string.settings_screen_local_watch_off
}

@Composable
internal fun localVisionSummary(state: SettingsUiState): String {
    val (model, watching) = localVisionSummaryParts(state)
    return stringResource(R.string.settings_screen_summary_join_fmt, stringResource(model), stringResource(watching))
}

/** 周期看：关着就只说关，开着把节奏一起报出来。 */
@StringRes
internal fun autoTriggerSummaryRes(state: SettingsUiState): Int =
    if (state.screenAutoTriggerEnabled) R.string.settings_screen_auto_summary_fmt
    else R.string.settings_screen_auto_summary_off

@Composable
internal fun autoTriggerSummary(state: SettingsUiState): String =
    when (val res = autoTriggerSummaryRes(state)) {
        R.string.settings_screen_auto_summary_fmt ->
            stringResource(res, state.screenRecIntervalSec, state.screenRecJitterSec)
        else -> stringResource(res)
    }

/**
 * 本地识图模型卡（SmolVLM2 三件套 + 词表，约 262MB）。
 * 与 OCR 卡同形：**只有本地导入**一条路，不下载、不打进 APK。
 */
@Composable
private fun SmolVlmModelCard(state: SettingsUiState, viewModel: SettingsViewModel) {
    val pickZip = filePickerHost(viewModel.useBuiltinFilePicker()) { uri ->
        uri?.let { viewModel.importSmolVlmModelZip(it) }
    }
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.3f),
        shape = RoundedCornerShape(12.dp)
    ) {
        Column(Modifier.fillMaxWidth().padding(16.dp)) {
            when (val st = state.smolVlmModelState) {
                is SmolVlmModelState.Ready -> {
                    Text(stringResource(R.string.settings_vision_model_ready), style = MaterialTheme.typography.bodyLarge)
                    Text(
                        stringResource(R.string.settings_vision_model_ready_desc),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(onClick = { viewModel.deleteSmolVlmModel() }) {
                        Text(stringResource(R.string.settings_model_delete))
                    }
                }
                is SmolVlmModelState.Importing -> {
                    Text(stringResource(R.string.settings_vision_model_importing), style = MaterialTheme.typography.bodyLarge)
                    Text(
                        stringResource(R.string.settings_vision_model_importing_desc),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(8.dp))
                    CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.dp)
                }
                is SmolVlmModelState.Error -> {
                    Text(stringResource(R.string.settings_import_failed), style = MaterialTheme.typography.bodyLarge)
                    Text(st.message, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(
                        onClick = { pickZip.open(listOf("application/zip", "application/octet-stream")) }
                    ) { Text(stringResource(R.string.settings_import_again)) }
                }
                is SmolVlmModelState.NotImported -> {
                    Text(stringResource(R.string.settings_vision_model_not_imported), style = MaterialTheme.typography.bodyLarge)
                    Text(
                        stringResource(R.string.settings_vision_model_not_imported_desc),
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

/**
 * OCR 模型导入状态卡（图像通道 PP-OCRv4）。
 *
 * 与语音模型卡同形，但**只有本地导入**一条路（不做下载、不打进 APK）：det/rec/dict 三件
 * 由用户从本地 zip 导入。状态机 [PpOcrModelState]：未导入 / 导入中 / 已导入 / 错误。
 */
@Composable
private fun OcrModelCard(state: SettingsUiState, viewModel: SettingsViewModel) {
    val pickZip = filePickerHost(viewModel.useBuiltinFilePicker()) { uri ->
        uri?.let { viewModel.importPpOcrModelZip(it) }
    }
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.3f),
        shape = RoundedCornerShape(12.dp)
    ) {
        Column(Modifier.fillMaxWidth().padding(16.dp)) {
            when (val st = state.ppOcrModelState) {
                is PpOcrModelState.Ready -> {
                    Text(stringResource(R.string.settings_ocr_model_ready), style = MaterialTheme.typography.bodyLarge)
                    Text(
                        stringResource(R.string.settings_ocr_model_ready_desc),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(onClick = { viewModel.deletePpOcrModel() }) {
                        Text(stringResource(R.string.settings_model_delete))
                    }
                }
                is PpOcrModelState.Importing -> {
                    Text(stringResource(R.string.settings_ocr_model_importing), style = MaterialTheme.typography.bodyLarge)
                    Text(
                        stringResource(R.string.settings_ocr_model_importing_desc),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(8.dp))
                    CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.dp)
                }
                is PpOcrModelState.Error -> {
                    Text(stringResource(R.string.settings_import_failed), style = MaterialTheme.typography.bodyLarge)
                    Text(st.message, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(
                        onClick = { pickZip.open(listOf("application/zip", "application/octet-stream")) }
                    ) { Text(stringResource(R.string.settings_import_again)) }
                }
                is PpOcrModelState.NotImported -> {
                    Text(stringResource(R.string.settings_ocr_model_not_imported), style = MaterialTheme.typography.bodyLarge)
                    Text(
                        stringResource(R.string.settings_ocr_model_not_imported_desc),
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

/**
 * 前台检测服务状态卡：三态读数 + 「去系统设置」跳转。
 *
 * 三档必须分开报，因为下一步动作不同：`ABSENT` 要人去开，`ENABLED_NOT_BOUND` 开了也没用
 * （系统绑不动），`BOUND` 才是真能读。
 */
@Composable
private fun ServiceStatusCard(
    state: ScreenRecognitionAccess.ServiceState,
    onOpenAccessibilitySettings: () -> Unit,
) {
    val enabled = state != ScreenRecognitionAccess.ServiceState.ABSENT
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = ALPHA_CARD_BG),
        shape = RoundedCornerShape(12.dp)
    ) {
        Column(Modifier.fillMaxWidth().padding(16.dp)) {
            Text(
                text = when (state) {
                    ScreenRecognitionAccess.ServiceState.BOUND ->
                        stringResource(R.string.settings_screen_service_bound)
                    ScreenRecognitionAccess.ServiceState.ENABLED_NOT_BOUND ->
                        stringResource(R.string.settings_screen_service_not_bound)
                    ScreenRecognitionAccess.ServiceState.ABSENT ->
                        stringResource(R.string.settings_screen_service_absent)
                },
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface
            )
            val desc = when (state) {
                ScreenRecognitionAccess.ServiceState.BOUND ->
                    stringResource(R.string.settings_screen_service_bound_desc)
                ScreenRecognitionAccess.ServiceState.ENABLED_NOT_BOUND ->
                    stringResource(accessibilityBoundNoticeRes())
                // 未启用不给长介绍（人 2026-11-15 裁）：按钮本身就是下一步动作
                ScreenRecognitionAccess.ServiceState.ABSENT -> ""
            }
            // 空串不占位：Text("") 也会画出一条空行（2026-11-15 装机目视到）
            if (desc.isNotEmpty()) {
                Text(
                    text = desc,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = ALPHA_FAINT_TEXT),
                    modifier = Modifier.padding(top = 4.dp)
                )
            }
            if (!enabled) {
                Spacer(Modifier.height(8.dp))
                OutlinedButton(onClick = onOpenAccessibilitySettings, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.settings_screen_open_system_settings))
                }
            }
        }
    }
}

/**
 * Shizuku 授权状态卡（shizuku-support 第一步：只做授权入口与四态读数，不做任何特权操作）。
 *
 * 态是系统侧活读数（装没装/激活没激活/授权没授权都可能从外部变），不进 SettingsUiState：
 * 卡内自刷新——ON_RESUME（从 Shizuku 应用回来）+ rikka 的 binder 存活/授权结果回调。
 */
@Composable
private fun ShizukuStatusCard() {
    val context = LocalContext.current
    var shizukuState by remember { mutableStateOf(ShizukuAuth.state(context)) }
    // requestPermission 返回 false（被永久拒绝过）时的提示，成功路径走回调不用它
    var requestBlocked by remember { mutableStateOf(false) }

    val refresher = { shizukuState = ShizukuAuth.state(context) }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val permListener = Shizuku.OnRequestPermissionResultListener { _, grantResult ->
            requestBlocked = false
            if (grantResult == PackageManager.PERMISSION_GRANTED) {
                shizukuState = ShizukuAuth.State.GRANTED
            } else {
                refresher()
            }
        }
        val receivedListener = Shizuku.OnBinderReceivedListener { refresher() }
        val deadListener = Shizuku.OnBinderDeadListener { refresher() }
        Shizuku.addRequestPermissionResultListener(permListener)
        Shizuku.addBinderReceivedListenerSticky(receivedListener)
        Shizuku.addBinderDeadListener(deadListener)
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) refresher()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            Shizuku.removeRequestPermissionResultListener(permListener)
            Shizuku.removeBinderReceivedListener(receivedListener)
            Shizuku.removeBinderDeadListener(deadListener)
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = ALPHA_CARD_BG),
        shape = RoundedCornerShape(12.dp)
    ) {
        Column(Modifier.fillMaxWidth().padding(16.dp)) {
            Text(
                text = when (shizukuState) {
                    ShizukuAuth.State.NOT_INSTALLED -> stringResource(R.string.settings_shizuku_not_installed)
                    ShizukuAuth.State.NOT_RUNNING -> stringResource(R.string.settings_shizuku_not_running)
                    ShizukuAuth.State.NO_PERMISSION -> stringResource(R.string.settings_shizuku_no_permission)
                    ShizukuAuth.State.GRANTED ->
                        stringResource(R.string.settings_shizuku_granted_fmt, ShizukuAuth.version())
                },
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface
            )
            val desc = when (shizukuState) {
                ShizukuAuth.State.NOT_INSTALLED ->
                    stringResource(R.string.settings_shizuku_not_installed_desc)
                ShizukuAuth.State.NOT_RUNNING ->
                    stringResource(R.string.settings_shizuku_not_running_desc)
                ShizukuAuth.State.NO_PERMISSION ->
                    if (requestBlocked) stringResource(R.string.settings_shizuku_blocked_desc)
                    else ""
                // 已授权不给说明（人 2026-11-15 裁：去掉"授权已就位…"那整段）
                ShizukuAuth.State.GRANTED -> ""
            }
            // 空串不占位：Text("") 也会画出一条空行（2026-11-15 装机目视到）
            if (desc.isNotEmpty()) {
                Text(
                    text = desc,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = ALPHA_FAINT_TEXT),
                    modifier = Modifier.padding(top = 4.dp)
                )
            }
            if (shizukuState == ShizukuAuth.State.NO_PERMISSION) {
                Spacer(Modifier.height(8.dp))
                OutlinedButton(
                    onClick = { requestBlocked = !ShizukuAuth.requestPermission() },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(stringResource(R.string.settings_shizuku_request))
                }
            }
        }
    }
}

// ═══════════════════════════════════════════════════
//  黑名单：第三级页——已安装应用清单，反向勾选（勾选=可读，取消=排除）
// ═══════════════════════════════════════════════════

/**
 * 识屏黑名单页（第三级页，裁单：出厂为空、用户手动加）。
 *
 * **反向勾选**：每个可启动应用默认勾选＝可读；取消勾选＝加入黑名单（绝对不看）。
 * 这样"出厂为空"＝全部保持勾选，与「除黑名单外默认可读」的隐私现值一致。
 * 本应用自身不列进来（不该把自己排除）。
 */
@Composable
internal fun ScreenBlacklistPage(
    state: SettingsUiState,
    viewModel: SettingsViewModel
) {
    val context = LocalContext.current
    LaunchedEffect(Unit) { viewModel.loadLaunchableApps() }
    val apps by viewModel.launchableApps.collectAsState()
    val loaded by viewModel.launchableAppsLoaded.collectAsState()
    val blacklist = state.screenRecBlacklist
    // 本应用自身不列进来（不该把自己排除）
    val visible = apps.filterNot { it.isSelf }
    // 可读列表只列未排除项；已排除的交给上方「已排除」一节管理，避免重复。
    val readableApps = visible.filterNot { it.packageName in blacklist }
    // 名字解析优先级：当前枚举到的 → 持久化 label 缓存 → 包名兜底
    val labelOf: (String) -> String = { pkg ->
        apps.find { it.packageName == pkg }?.label ?: state.screenRecBlacklistLabels[pkg] ?: pkg
    }

    Text(
        text = stringResource(R.string.settings_blacklist_intro),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = ALPHA_FAINT_TEXT),
        modifier = Modifier.padding(vertical = 8.dp)
    )

    // 已排除区——由持久化黑名单驱动，枚举失败也照常显示、可撤销
    if (blacklist.isNotEmpty()) {
        ExcludedSection(
            blacklist = blacklist,
            labelOf = labelOf,
            onRemove = { pkg, label -> viewModel.setAppExcluded(pkg, label, excluded = false) }
        )
    }

    when {
        // 还没枚举完：转圈占位
        !loaded -> Text(
            text = stringResource(R.string.settings_blacklist_loading),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(vertical = 8.dp)
        )

        // 枚举跑完却拿不到列表：多半是 ROM（如 MIUI）未授予「查看应用列表」权限，
        // 给重试 + 跳转，而不是无限转圈。
        visible.isEmpty() -> BlacklistEmptyState(
            onRetry = { viewModel.loadLaunchableApps() },
            onOpenAppSettings = {
                runCatching {
                    context.startActivity(
                        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
                            .setData(Uri.fromParts("package", context.packageName, null))
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    )
                }
            }
        )

        // 正常：铺可读列表（外层已 verticalScroll，不能再套 LazyColumn，无限高会炸测量）
        else -> Column(Modifier.fillMaxWidth()) {
            readableApps.forEach { app ->
                BlacklistRow(
                    app = app,
                    readable = true,
                    onReadableChange = { readable ->
                        if (!readable) viewModel.setAppExcluded(app.packageName, app.label, excluded = true)
                    }
                )
            }
            Spacer(Modifier.height(16.dp))
        }
    }
}

/** 拿不到应用列表时的提示态：说明 + 「去权限设置」+「重新加载」。 */
@Composable
private fun BlacklistEmptyState(onRetry: () -> Unit, onOpenAppSettings: () -> Unit) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = ALPHA_CARD_BG),
        shape = RoundedCornerShape(12.dp)
    ) {
        Column(Modifier.fillMaxWidth().padding(16.dp)) {
            Text(
                text = stringResource(R.string.settings_blacklist_empty_title),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = stringResource(R.string.settings_blacklist_empty_desc),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = ALPHA_FAINT_TEXT),
                modifier = Modifier.padding(top = 4.dp)
            )
            Spacer(Modifier.height(10.dp))
            OutlinedButton(onClick = onOpenAppSettings, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.settings_blacklist_open_permissions))
            }
            Spacer(Modifier.height(8.dp))
            OutlinedButton(onClick = onRetry, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.settings_blacklist_reload))
            }
        }
    }
}

/** 已排除区：由持久化黑名单驱动，枚举失败也照常显示；每行一个「移除」。 */
@Composable
private fun ExcludedSection(
    blacklist: Set<String>,
    labelOf: (String) -> String,
    onRemove: (packageName: String, label: String) -> Unit
) {
    SectionTitle(stringResource(R.string.settings_blacklist_excluded_fmt, blacklist.size))
    Column(Modifier.fillMaxWidth()) {
        blacklist.sorted().forEach { pkg ->
            val label = labelOf(pkg)
            Row(
                modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        text = label,
                        style = MaterialTheme.typography.bodyLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = pkg,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = ALPHA_MUTED_TEXT),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                TextButton(onClick = { onRemove(pkg, label) }) {
                    Text(stringResource(R.string.settings_remove))
                }
            }
        }
    }
}

/** 黑名单页的一行：图标 + 名称 + 包名 + 「识别」开关（开=可读、关=排除）。 */
@Composable
private fun BlacklistRow(
    app: InstalledApp,
    readable: Boolean,
    onReadableChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onReadableChange(!readable) }
            .padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        AppIcon(app)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = app.label,
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = app.packageName,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = ALPHA_MUTED_TEXT),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Switch(
            checked = readable,
            onCheckedChange = onReadableChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = MaterialTheme.colorScheme.background,
                uncheckedTrackColor = MaterialTheme.colorScheme.background,
            )
        )
    }
}

/** 应用图标位：以显示名首字做占位块（不为上百个应用长期持有 Drawable）。 */
@Composable
private fun AppIcon(app: InstalledApp) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceVariant,
        shape = RoundedCornerShape(8.dp),
        modifier = Modifier.size(40.dp)
    ) {
        Box(contentAlignment = Alignment.Center) {
            Text(
                text = app.label.take(1),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
