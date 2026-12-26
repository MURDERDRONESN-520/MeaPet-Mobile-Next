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
import android.provider.Settings
import androidx.compose.foundation.layout.Column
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
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.meapet.mobile.R
import com.meapet.mobile.live2d.Live2dRenderState
import com.meapet.mobile.live2d.overlay.FloatingLive2dService
import com.meapet.mobile.shizuku.ShizukuAuth
import com.meapet.mobile.viewmodel.SettingsUiState
import com.meapet.mobile.viewmodel.SettingsViewModel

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
    }

    // 识屏总闸：整卡搬自识屏页（总开关 + 无障碍补救按钮 + 前台检测格，原样不动）
    SettingsCard { ScreenRecognitionMasterCard(state, viewModel, darkTheme) }

    SystemPermissionsCard(context, tick)
}

/** Shizuku 一行：状态四态读数；未授权时给「授权」按钮（结果走既有回调链，回页刷新）。 */
@Composable
private fun ShizukuRow(context: Context, tick: Int) {
    val shizuku = remember(tick) { ShizukuAuth.state(context) }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(text = "Shizuku", style = MaterialTheme.typography.bodyLarge)
            Text(
                text = stringResource(
                    when (shizuku) {
                        ShizukuAuth.State.NOT_INSTALLED -> R.string.settings_perm_shizuku_not_installed
                        ShizukuAuth.State.NOT_RUNNING -> R.string.settings_perm_shizuku_not_running
                        ShizukuAuth.State.GRANTED -> R.string.settings_perm_shizuku_granted
                        ShizukuAuth.State.NO_PERMISSION -> R.string.settings_perm_shizuku_denied
                    }
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (shizuku == ShizukuAuth.State.NO_PERMISSION) {
            Spacer(Modifier.width(8.dp))
            OutlinedButton(onClick = { ShizukuAuth.requestPermission() }) {
                Text(stringResource(R.string.settings_perm_shizuku_request))
            }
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
                if (on) FloatingLive2dService.start(context) else FloatingLive2dService.stop(context)
            },
        )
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