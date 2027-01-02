/*
 * Copyright (c) 2026 MURDERDRONESN-520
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
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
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
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.meapet.mobile.R
import com.meapet.mobile.keepalive.ReviveMode
import com.meapet.mobile.live2d.Live2dRenderState
import com.meapet.mobile.live2d.overlay.FloatingLive2dService
import com.meapet.mobile.shizuku.ShizukuAuth
import com.meapet.mobile.viewmodel.SettingsUiState
import com.meapet.mobile.viewmodel.SettingsViewModel
import kotlinx.coroutines.delay
import rikka.shizuku.Shizuku

/**
 * 权限管理页（设置页重构 2026-12-26）：功能开关（Shizuku / 悬浮窗）+ 识屏总闸
 * + 应用获得的系统权限清单。
 *
 * 识屏总开关卡整卡从识屏页搬来——它的语义是「启不启用」的闸门，归本页；
 * 识屏页保留自动触发与黑名单。系统权限清单只列**需要用户动作或用户可感知**的
 * 四项（通知 / 麦克风 / 大致位置 / 显示在其他应用上层）；INTERNET、前台服务等
 * normal 级权限装机即得、系统设置里也看不到，列出来只是噪音。
 *
 * 状态刷新口径：进入本页查一次 + 每次 ON_RESUME 重查（用户可能刚从系统设置
 * 授完权回来）。Shizuku 读数走 [ShizukuAuth.state]（四态按依赖链排）。
 */
@Composable
internal fun PermissionPage(
    state: SettingsUiState,
    viewModel: SettingsViewModel,
    darkTheme: Boolean,
    /** Stellar 子页入口（权限页大卡片，用户指令 2027-01）。 */
    onOpenStellar: () -> Unit = {},
) {
    val context = LocalContext.current
    var tick by remember { mutableIntStateOf(0) }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) tick++
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    SettingsCard(title = stringResource(R.string.settings_perm_section_features)) {
        ShizukuRow(context, tick)
        Spacer(Modifier.height(8.dp))
        OverlaySwitchRow(context, darkTheme, tick)
        Spacer(Modifier.height(8.dp))
        ReviveModeRow(state, viewModel)
    }

    // Stellar（用户指令 2027-01）：Shizuku 平替特权通道——大卡片入口，紧挨功能开关卡
    // （Shizuku 激活）下面；点进 Stellar 子页（状态/激活引导/能力共享/shell 自检）。
    SettingsCard(title = stringResource(R.string.settings_perm_stellar_title)) {
        StellarEntryRow(context, tick, onOpenStellar)
    }

    // 识屏总闸：整卡搬自识屏页（总开关 + 「启动无障碍」按钮 + 前台检测格；
    // 仅「请求 Shizuku 权限」按钮于 2026-12-29 归位上方功能开关块的 ShizukuRow 右侧）
    SettingsCard { ScreenRecognitionMasterCard(state, viewModel, darkTheme) }

    SystemPermissionsCard(context, tick)

    // 电池优化（pet-keepalive K2）：豁免不是在场的前提，这里给常驻可后补入口。
    // 原挂「对话」页尾（K2 落码时无权限管理页），下游设置页重构立 PERMISSIONS 后归位本页（人裁 2026-12-27）。
    SettingsCard { BatteryOptimizationSection() }
}

/**
 * Shizuku 一行：左侧显示四态（权限到位显示「已授权，跟手等功能可用」），
 * 右侧「授权」按钮 = 原识屏总闸卡 ShizukuStatusCard 的请求 Shizuku 权限按钮迁来
 * （含授权结果/Binder 监听实时刷新与被拒反馈）；「启动无障碍」按钮仍在识屏总闸卡（人裁 2026-12-29）。
 */
@Composable
private fun ShizukuRow(context: Context, tick: Int) {
    val lifecycleOwner = LocalLifecycleOwner.current
    var shizukuState by remember(tick) { mutableStateOf(ShizukuAuth.state(context)) }
    // requestPermission 返回 false（被永久拒绝过）时的提示；成功路径走监听刷新
    var requestBlocked by remember { mutableStateOf(false) }

    DisposableEffect(lifecycleOwner) {
        val permListener = Shizuku.OnRequestPermissionResultListener { _, grantResult ->
            requestBlocked = false
            if (grantResult == PackageManager.PERMISSION_GRANTED) {
                shizukuState = ShizukuAuth.State.GRANTED
            } else {
                shizukuState = ShizukuAuth.state(context)
            }
        }
        val receivedListener = Shizuku.OnBinderReceivedListener {
            shizukuState = ShizukuAuth.state(context)
        }
        val deadListener = Shizuku.OnBinderDeadListener {
            shizukuState = ShizukuAuth.state(context)
        }
        Shizuku.addRequestPermissionResultListener(permListener)
        Shizuku.addBinderReceivedListenerSticky(receivedListener)
        Shizuku.addBinderDeadListener(deadListener)
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) shizukuState = ShizukuAuth.state(context)
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            Shizuku.removeRequestPermissionResultListener(permListener)
            Shizuku.removeBinderReceivedListener(receivedListener)
            Shizuku.removeBinderDeadListener(deadListener)
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(text = "Shizuku", style = MaterialTheme.typography.bodyLarge)
            Text(
                text = if (requestBlocked) {
                    stringResource(R.string.settings_shizuku_blocked_desc)
                } else {
                    stringResource(
                        when (shizukuState) {
                            ShizukuAuth.State.NOT_INSTALLED -> R.string.settings_perm_shizuku_not_installed
                            ShizukuAuth.State.NOT_RUNNING -> R.string.settings_perm_shizuku_not_running
                            ShizukuAuth.State.GRANTED -> R.string.settings_perm_shizuku_granted
                            ShizukuAuth.State.NO_PERMISSION -> R.string.settings_perm_shizuku_denied
                        }
                    )
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        // 常驻右侧（人裁「做一个按钮在那一行的右侧」）：未授权时请求权限，
        // 已授权时点击幂等回读；被拒反馈只在未授权态出现，不误报未安装/未运行。
        Spacer(Modifier.width(8.dp))
        OutlinedButton(onClick = {
            if (shizukuState != ShizukuAuth.State.GRANTED) {
                val ok = ShizukuAuth.requestPermission()
                if (shizukuState == ShizukuAuth.State.NO_PERMISSION) requestBlocked = !ok
            }
            shizukuState = ShizukuAuth.state(context)
        }) {
            Text(
                stringResource(
                    if (shizukuState == ShizukuAuth.State.GRANTED)
                        R.string.settings_perm_shizuku_authorized_button
                    else
                        R.string.settings_perm_shizuku_request
                )
            )
        }
    }
}

/**
 * 悬浮窗一行：已授悬浮窗权限 → 开关（开 [FloatingLive2dService.start] / 关 stop，
 * 状态读 [Live2dRenderState.overlayActive]）；未授权 → 状态提示 + 去系统授权页
 * （SYSTEM_ALERT_WINDOW 不可代码申请，只能用户去设置）。
 */
@Composable
private fun OverlaySwitchRow(context: Context, darkTheme: Boolean, tick: Int) {
    val overlayActive by Live2dRenderState.overlayActive.collectAsState()
    val canDraw = remember(tick) { Settings.canDrawOverlays(context) }
    if (!canDraw) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.settings_perm_overlay),
                    style = MaterialTheme.typography.bodyLarge,
                )
                Text(
                    text = stringResource(R.string.settings_perm_overlay_need_permission),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            Spacer(Modifier.width(8.dp))
            OutlinedButton(onClick = { openOverlayPermissionSettings(context) }) {
                Text(stringResource(R.string.settings_perm_grant))
            }
        }
    } else {
        SettingsSwitchRow(
            label = stringResource(R.string.settings_perm_overlay),
            description = stringResource(
                if (overlayActive) R.string.settings_perm_overlay_on
                else R.string.settings_perm_overlay_off
            ),
            checked = overlayActive,
            darkTheme = darkTheme,
            onCheckedChange = { on ->
                val container = (context.applicationContext as? com.meapet.mobile.app.MeaPetApplication)?.container
                if (on) {
                    // 与 MainActivity.startOverlayAndGoBack 同一口径：先立窗在场需求，再起窗宿主
                    // （FloatingLive2dService.onCreate 的入场门认这个声明，系统重发服务则没有）。
                    container?.petKeepAlive?.acquire(
                        com.meapet.mobile.keepalive.PetKeepAlive.WINDOW_CONSUMER,
                        com.meapet.mobile.keepalive.KeepAliveKind.WithWindow,
                        com.meapet.mobile.keepalive.RestartPolicy.NotSticky,
                    )
                    FloatingLive2dService.start(context)
                } else {
                    FloatingLive2dService.stop(context)
                    container?.petKeepAlive?.release(com.meapet.mobile.keepalive.PetKeepAlive.WINDOW_CONSUMER)
                    // 主动关窗 = 真退出（I7 人裁 2026-12-28）：旗标落假，下次 BOOT 按复活档不该复活。
                    container?.markOverlayLastPresent(false)
                }
            },
        )
    }
}

/**
 * 在场复活档三选一（self-initiative I7，人裁 2026-12-28：不复活 / 悬浮窗情况需要复活 / 任何情况都复活）。
 * 形照五子棋棋风那一格（ChatSettings 的 FlowRow + FilterChipLike 先例）：窄屏/大字体自动换行。
 * 这格只管 BOOT 复活路径——用户亲手点开 App 不算复活、照常在场（门不装那条路上）。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ReviveModeRow(state: SettingsUiState, viewModel: SettingsViewModel) {
    Text(
        text = stringResource(R.string.settings_revive_title),
        style = MaterialTheme.typography.bodyLarge,
    )
    Text(
        text = stringResource(R.string.settings_revive_desc),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Spacer(Modifier.height(6.dp))
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        ReviveMode.entries.forEach { mode ->
            FilterChipLike(
                label = stringResource(when (mode) {
                    ReviveMode.NONE -> R.string.settings_revive_none
                    ReviveMode.OVERLAY -> R.string.settings_revive_overlay
                    ReviveMode.ALWAYS -> R.string.settings_revive_always
                }),
                selected = state.overlayReviveMode == mode,
                enabled = true,
                onClick = { viewModel.setOverlayReviveMode(mode) },
            )
        }
    }
}

/** 系统权限清单的一行数据；[permission] 为 null = 悬浮窗特例（去专属授权页）。 */
private data class PermRowData(val labelRes: Int, val permission: String?, val granted: Boolean)

@Composable
private fun SystemPermissionsCard(context: Context, tick: Int) {
    val rows = remember(tick) { buildPermRows(context) }
    SettingsCard(title = stringResource(R.string.settings_perm_section_system)) {
        rows.forEach { row -> PermRow(row, context) }
    }
}

@Composable
private fun PermRow(row: PermRowData, context: Context) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = stringResource(row.labelRes),
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.bodyLarge,
        )
        Text(
            text = stringResource(if (row.granted) R.string.settings_perm_granted else R.string.settings_perm_denied),
            style = MaterialTheme.typography.bodySmall,
            color = if (row.granted) MaterialTheme.colorScheme.onSurfaceVariant
                    else MaterialTheme.colorScheme.error,
        )
        if (!row.granted) {
            Spacer(Modifier.width(8.dp))
            OutlinedButton(onClick = {
                if (row.permission == null) openOverlayPermissionSettings(context)
                else context.startActivity(
                    Intent(
                        Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.parse("package:" + context.packageName),
                    )
                )
            }) {
                Text(stringResource(R.string.settings_perm_go_settings))
            }
        }
    }
}

/**
 * 清单只含需要用户动作的四项。通知在 Android 13 以下不存在该权限（默认开），
 * 恒记「已允许」，不给用户一个永远点不亮的红灯。
 */
private fun buildPermRows(context: Context): List<PermRowData> {
    val grantedFlag = PackageManager.PERMISSION_GRANTED
    fun runtime(perm: String) = ContextCompat.checkSelfPermission(context, perm) == grantedFlag
    val notif = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        runtime(android.Manifest.permission.POST_NOTIFICATIONS)
    } else {
        true
    }
    return listOf(
        PermRowData(R.string.settings_perm_notifications, android.Manifest.permission.POST_NOTIFICATIONS, notif),
        PermRowData(R.string.settings_perm_microphone, android.Manifest.permission.RECORD_AUDIO,
            runtime(android.Manifest.permission.RECORD_AUDIO)),
        PermRowData(R.string.settings_perm_location, android.Manifest.permission.ACCESS_COARSE_LOCATION,
            runtime(android.Manifest.permission.ACCESS_COARSE_LOCATION)),
        PermRowData(R.string.settings_perm_overlay_window, null, Settings.canDrawOverlays(context)),
    )
}

private fun openOverlayPermissionSettings(context: Context) {
    context.startActivity(
        Intent(
            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
            Uri.parse("package:" + context.packageName),
        )
    )
}

/**
 * 电池优化入口（pet-keepalive K2，第十九层裁定 20:17:35）：豁免**不是在场的前提**——
 * 常驻可后补入口，点击走系统 `ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` 对话框；
 * 用户拒绝即止、不再劝，无豁免时在场走低频降级且观测显式（本行状态即观测面）。
 *
 * 页面归属：K2 落码时（2026-12-26）没有权限管理页，入口暂挂「对话」页尾；下游设置页重构
 * 立 PERMISSIONS 后归位本页（人裁 2026-12-27「应该把对话页的『电池优化』移到权限管理」）。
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