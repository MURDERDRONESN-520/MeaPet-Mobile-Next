/*
 * Copyright (c) 2026 MURDERDRONESN-520
 *
 * SPDX-License-Identifier: MIT
 *
 * Permission is hereby granted, free of charge, to any person obtaining a copy
 * of this software and associated documentation files (the "Software"), to deal
 * in the Software without restriction, including without limitation the rights
 * to use, copy, modify, merge, distribute, sublicense, and/or sell copies of the
 * Software, and to permit persons to whom the Software is furnished to do so,
 * subject to the following conditions:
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

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.meapet.mobile.R
import com.meapet.mobile.stellar.PrivilegedShell
import com.meapet.mobile.stellar.StellarLocal
import com.meapet.mobile.stellar.StellarPairingService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Stellar 上游仓库（「了解 Stellar」卡送这里）。 */
private const val STELLAR_REPO_URL = "https://github.com/roro2239/Stellar"

/**
 * Stellar 子页（权限页大卡片入口，用户指令 2027-01）。
 *
 * 结构照搬原版 Shizuku 管理器首页（用户裁「其他都照搬」，只排除「在终端应用中使用」
 * 与「分步骤指南」两项；「通过连接电脑启动（使用 adb）」在本案架构里不存在——
 * 本应用没有可供电脑拉起的服务端，shell 由应用自己经无线调试/Root 持有）：
 * 状态卡（正在运行/模式）→ 已授权应用卡 → 通过无线调试启动卡（[配对][连接]）→
 * Root 激活卡 → 了解 Stellar 卡。
 *
 * 配对流程整体内嵌（vendor 的无线调试框架 + [StellarLocal] + [StellarPairingService]）：
 * 不需要安装 Shizuku 或任何管理器 App。Root 设备另有 su 通道（ADB 不可达时自动降级）。
 */
@Composable
internal fun StellarPage(onOpenPair: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val uriHandler = LocalUriHandler.current
    var state by remember { mutableStateOf(StellarLocal.state(context)) }
    var detail by remember { mutableStateOf(StellarLocal.detail()) }
    var busy by remember { mutableStateOf(false) }
    var rootOn by remember { mutableStateOf(StellarLocal.isRootActivated(context)) }
    var rootBusy by remember { mutableStateOf(false) }
    var rootError by remember { mutableStateOf<String?>(null) }
    var showAuthorized by remember { mutableStateOf(false) }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                state = StellarLocal.state(context)
                detail = StellarLocal.detail()
                rootOn = StellarLocal.isRootActivated(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    // 进页时已配对但未连接 → 自动探测一次（状态卡直接给出可用/不可用与原因）
    LaunchedEffect(Unit) {
        if (StellarLocal.state(context) == StellarLocal.State.NOT_CONNECTED) {
            busy = true
            val r = StellarLocal.probe(context)
            detail = r.detail
            state = StellarLocal.state(context)
            busy = false
        }
    }

    val rootFailedFmt = stringResource(R.string.settings_stellar_root_failed_fmt)
    val running = state == StellarLocal.State.CONNECTED || state == StellarLocal.State.ROOT_READY

    // ── 状态卡（照搬「Shizuku 正在运行 / 版本 13.5，root」） ──
    SettingsCard(title = stringResource(R.string.settings_stellar_section_status)) {
        Column(Modifier.fillMaxWidth()) {
            Text(
                text = if (running) stringResource(R.string.settings_stellar_running_title) else "Stellar",
                style = MaterialTheme.typography.bodyLarge,
            )
            Text(
                text = when (state) {
                    StellarLocal.State.ROOT_READY -> stringResource(R.string.settings_stellar_mode_root)
                    StellarLocal.State.CONNECTED -> stringResource(R.string.settings_stellar_mode_adb)
                    else -> stellarStateText(state)
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        // 探测/自检的输出（`id` 行）或失败原因
        detail?.let { text ->
            Spacer(Modifier.height(6.dp))
            Text(
                text = text,
                style = MaterialTheme.typography.bodySmall,
                fontFamily = FontFamily.Monospace,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }

    // ── 已授权应用卡（照搬「已授权 N 个应用 / 点按以管理授权的应用」） ──
    // 本案的「授权应用」就是本应用自己（内嵌框架没有多客户端），列表恒为 1 项。
    SettingsCard {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { showAuthorized = true }
                .padding(vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.settings_stellar_authorized_fmt, 1),
                    style = MaterialTheme.typography.bodyLarge,
                )
                Text(
                    text = stringResource(R.string.settings_stellar_authorized_summary),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Icon(
                imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
                modifier = Modifier
                    .size(20.dp)
                    .graphicsLayer { rotationZ = 180f },
            )
        }
    }
    if (showAuthorized) {
        AlertDialog(
            onDismissRequest = { showAuthorized = false },
            title = { Text(stringResource(R.string.settings_stellar_authorized_fmt, 1)) },
            text = {
                Text(
                    stringResource(R.string.app_name) + " · " +
                        stringResource(R.string.settings_stellar_authorized_ok)
                )
            },
            confirmButton = {
                TextButton(onClick = { showAuthorized = false }) {
                    Text(stringResource(R.string.common_close))
                }
            },
        )
    }

    // ── 通过无线调试启动卡（照搬；「分步骤指南」按钮按用户裁定不放） ──
    SettingsCard(title = stringResource(R.string.settings_stellar_wireless_title)) {
        Text(
            text = stringResource(R.string.settings_stellar_wireless_desc),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedButton(onClick = onOpenPair) {
                Text(stringResource(R.string.settings_stellar_pair))
            }
            Spacer(Modifier.width(8.dp))
            OutlinedButton(
                enabled = StellarLocal.isPaired(context) && !busy,
                onClick = {
                    busy = true
                    scope.launch {
                        val r = StellarLocal.probe(context)
                        detail = r.detail
                        state = StellarLocal.state(context)
                        busy = false
                    }
                },
            ) {
                Text(
                    stringResource(
                        if (busy) R.string.settings_stellar_connecting
                        else R.string.settings_stellar_connect
                    )
                )
            }
            if (state == StellarLocal.State.CONNECTED) {
                TextButton(onClick = {
                    StellarLocal.disconnect(context)
                    state = StellarLocal.state(context)
                    detail = null
                }) {
                    Text(stringResource(R.string.settings_stellar_disconnect))
                }
            }
        }
    }

    // ── Root 激活卡（照搬「启动（针对已 root 设备）」位） ──
    SettingsCard(title = stringResource(R.string.settings_stellar_section_root)) {
        Text(
            text = stringResource(R.string.settings_stellar_root_desc),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(8.dp))
        if (rootOn) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = stringResource(R.string.settings_stellar_root_activated),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.weight(1f),
                )
                OutlinedButton(enabled = !rootBusy, onClick = {
                    StellarLocal.deactivateRoot(context)
                    rootOn = false
                    state = StellarLocal.state(context)
                }) {
                    Text(stringResource(R.string.settings_stellar_root_deactivate))
                }
            }
        } else {
            // 激活 = 跑 `su -c id` 验 uid=0；系统 su 授权弹窗会弹（Magisk 等）。
            OutlinedButton(
                enabled = !rootBusy,
                onClick = {
                    rootBusy = true
                    rootError = null
                    scope.launch {
                        val r = StellarLocal.activateRoot(context)
                        rootBusy = false
                        if (r.isFailure) {
                            rootError = rootFailedFmt.format(r.exceptionOrNull()?.message ?: "?")
                        } else {
                            rootOn = true
                            detail = StellarLocal.detail()
                            state = StellarLocal.state(context)
                        }
                    }
                },
            ) {
                Text(
                    stringResource(
                        if (rootBusy) R.string.settings_stellar_root_activating
                        else R.string.settings_stellar_root_activate
                    )
                )
            }
        }
        rootError?.let { text ->
            Spacer(Modifier.height(6.dp))
            Text(
                text = text,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        }
    }

    // ── 能力共享卡（照搬之外的实用卡：当前 shell 通道 + 共享范围） ──
    val shellSource = remember(state) { PrivilegedShell.source(context) }
    SettingsCard(title = stringResource(R.string.settings_stellar_section_capabilities)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = stringResource(R.string.settings_stellar_source_label),
                style = MaterialTheme.typography.bodyLarge,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = shellSourceText(shellSource),
                style = MaterialTheme.typography.bodyLarge,
                color = if (shellSource == PrivilegedShell.Source.NONE)
                    MaterialTheme.colorScheme.error
                else
                    MaterialTheme.colorScheme.primary,
            )
        }
        Spacer(Modifier.height(6.dp))
        Text(
            text = stringResource(R.string.settings_stellar_capabilities_desc),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }

    // ── shell 自检卡（实用卡：跑 id 验证通道） ──
    StellarSelfTestCard(context, state, scope)

    // ── 了解 Stellar 卡（照搬「了解 Shizuku」位） ──
    SettingsCard {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { uriHandler.openUri(STELLAR_REPO_URL) }
                .padding(vertical = 6.dp),
        ) {
            Text(
                text = stringResource(R.string.settings_stellar_section_about),
                style = MaterialTheme.typography.bodyLarge,
            )
            Text(
                text = stringResource(R.string.settings_stellar_about_desc),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** 配对子页的阶段（服务搜索状态 + 页面自身状态）。 */
private enum class PairStage { SEARCHING, WAITING_CODE, PAIRED, NOT_FOUND, STOPPED, PERM_DENIED }

/**
 * 配对子页（照搬原版「配对」页，用户指令 2027-01）：通知提示卡 + 本地网络/电池优化
 * 警告卡 + ①②③ 步骤（含「开发者选项」跳转）+ 实时状态与操作。
 *
 * 进页即起 [StellarPairingService]（前台服务搜索 + 通知）：API 33+ 先要通知权限
 * （配对码在通知里输，没权限这条路走不通）。搜索状态经 [StellarLocal.pairSearchState]
 * 秒级轮询回页面；配对成功由接收器在后台完成，页面只等结果。
 * 「手动配对」是兜底（通知被系统拦死时用手输对话框）。
 */
@Composable
internal fun StellarPairPage() {
    val context = LocalContext.current
    var stage by remember { mutableStateOf(PairStage.SEARCHING) }
    var showManual by remember { mutableStateOf(false) }

    fun startService() {
        StellarLocal.ensurePairingChannel(context)
        StellarPairingService.start(context)
        stage = PairStage.SEARCHING
    }

    val permLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) startService() else stage = PairStage.PERM_DENIED
    }

    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            permLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            startService()
        }
    }

    // 秒级轮询：配对成功（接收器后台完成）→ PAIRED；否则跟随服务的搜索状态。
    LaunchedEffect(stage) {
        if (stage != PairStage.SEARCHING) return@LaunchedEffect
        while (true) {
            delay(1000)
            if (StellarLocal.isPaired(context)) {
                stage = PairStage.PAIRED
                return@LaunchedEffect
            }
            when (StellarLocal.pairSearchState) {
                StellarLocal.PairSearchState.NOT_FOUND -> {
                    stage = PairStage.NOT_FOUND
                    return@LaunchedEffect
                }
                StellarLocal.PairSearchState.STOPPED -> {
                    stage = PairStage.STOPPED
                    return@LaunchedEffect
                }
                // IDLE = 服务已发输码通知退役（等用户去通知栏输码）；SEARCHING 继续等。
                StellarLocal.PairSearchState.IDLE -> stage = PairStage.WAITING_CODE
                StellarLocal.PairSearchState.SEARCHING -> Unit
            }
        }
    }

    // ── 通知提示卡（照搬「一条来自 Shizuku 的通知将帮助您完成配对」） ──
    SettingsCard {
        Text(
            text = stringResource(R.string.settings_stellar_pair_page_notice),
            style = MaterialTheme.typography.bodyMedium,
        )
    }

    // ── 本地网络/电池优化警告卡（照搬，MIUI 等不可见断网的坑原版同款提示） ──
    SettingsCard {
        Text(
            text = stringResource(R.string.settings_stellar_pair_page_network),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }

    // ── 步骤卡（①②③ + 开发者选项跳转 + 红色易错提示，全照搬） ──
    SettingsCard {
        PairStep("①") {
            Text(
                text = stringResource(R.string.settings_stellar_pair_step1),
                style = MaterialTheme.typography.bodyMedium,
            )
            Spacer(Modifier.height(6.dp))
            Text(
                text = stringResource(R.string.settings_stellar_pair_step1_warn),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
            Spacer(Modifier.height(8.dp))
            FilledTonalButton(onClick = {
                runCatching {
                    context.startActivity(Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS))
                }.onFailure {
                    Toast.makeText(
                        context, R.string.settings_stellar_pair_cannot_open_dev, Toast.LENGTH_SHORT
                    ).show()
                }
            }) {
                Text(stringResource(R.string.settings_stellar_pair_open_dev))
            }
        }
        PairStep("②") {
            Text(
                text = stringResource(R.string.settings_stellar_pair_step2),
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        PairStep("③") {
            Text(
                text = stringResource(R.string.settings_stellar_pair_step3),
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    }

    // ── 状态与操作卡 ──
    SettingsCard(title = stringResource(R.string.settings_stellar_section_status)) {
        val stageTextRes = when (stage) {
            PairStage.SEARCHING -> R.string.settings_stellar_pair_page_searching
            PairStage.WAITING_CODE -> R.string.settings_stellar_pair_page_waiting
            PairStage.PAIRED -> R.string.settings_stellar_pair_page_paired
            PairStage.NOT_FOUND -> R.string.settings_stellar_notif_notfound
            PairStage.STOPPED -> R.string.settings_stellar_notif_stopped
            PairStage.PERM_DENIED -> R.string.settings_stellar_pair_wizard_perm_denied
        }
        Text(
            text = stringResource(stageTextRes),
            style = MaterialTheme.typography.bodyMedium,
            color = when (stage) {
                PairStage.PAIRED -> MaterialTheme.colorScheme.primary
                PairStage.NOT_FOUND, PairStage.PERM_DENIED -> MaterialTheme.colorScheme.error
                else -> MaterialTheme.colorScheme.onSurface
            },
        )
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (stage == PairStage.SEARCHING) {
                OutlinedButton(onClick = { StellarPairingService.requestStop(context) }) {
                    Text(stringResource(R.string.settings_stellar_pair_page_stop))
                }
                Spacer(Modifier.width(8.dp))
            }
            if (stage == PairStage.NOT_FOUND || stage == PairStage.STOPPED ||
                stage == PairStage.PERM_DENIED
            ) {
                OutlinedButton(onClick = {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
                        PackageManager.PERMISSION_GRANTED
                    ) {
                        permLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                    } else {
                        startService()
                    }
                }) {
                    Text(stringResource(R.string.settings_stellar_pair_page_retry))
                }
                Spacer(Modifier.width(8.dp))
            }
            TextButton(onClick = { showManual = true }) {
                Text(stringResource(R.string.settings_stellar_pair_manual))
            }
        }
    }

    // ── 手动配对对话框（兜底：通知被系统拦死时手输 地址/端口/配对码） ──
    if (showManual) {
        StellarPairDialog(
            onDismiss = { showManual = false },
            onDone = { stage = PairStage.PAIRED },
        )
    }
}

/** 步骤行： circled 序号 + 内容。 */
@Composable
private fun PairStep(number: String, content: @Composable () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Text(
            text = number,
            style = MaterialTheme.typography.bodyLarge,
            modifier = Modifier.padding(end = 10.dp),
        )
        Column(Modifier.weight(1f)) { content() }
    }
}

/**
 * 手动配对对话框（兜底路径）：手输 地址/配对端口/配对码 + mDNS 自动找端口。
 * 通知被系统拦死（厂商限制/权限永久拒绝）时用这里。
 */
@Composable
private fun StellarPairDialog(onDismiss: () -> Unit, onDone: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var host by remember { mutableStateOf(StellarLocal.savedHost(context) ?: "127.0.0.1") }
    var port by remember { mutableStateOf("") }
    var code by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var searching by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val pairFailedFmt = stringResource(R.string.settings_stellar_pair_failed)
    val supported = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R

    AlertDialog(
        onDismissRequest = { if (!busy && !searching) onDismiss() },
        title = { Text(stringResource(R.string.settings_stellar_pair_title)) },
        text = {
            Column {
                Text(
                    text = stringResource(R.string.settings_stellar_pair_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = host,
                    onValueChange = { host = it },
                    label = { Text(stringResource(R.string.settings_stellar_pair_host)) },
                    singleLine = true,
                    enabled = !busy && !searching,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(6.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = port,
                        onValueChange = { port = it.filter { c -> c.isDigit() } },
                        label = { Text(stringResource(R.string.settings_stellar_pair_port)) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        enabled = !busy && !searching,
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(8.dp))
                    OutlinedButton(
                        enabled = !busy && !searching && supported,
                        onClick = {
                            searching = true
                            error = null
                            scope.launch {
                                val found = StellarLocal.discoverPairingPort(context)
                                searching = false
                                if (found != null) {
                                    port = found.toString()
                                } else {
                                    error = pairFailedFmt.format(
                                        context.getString(R.string.settings_stellar_pair_mdns_miss)
                                    )
                                }
                            }
                        },
                    ) {
                        Text(
                            stringResource(
                                if (searching) R.string.settings_stellar_pair_searching
                                else R.string.settings_stellar_pair_search
                            )
                        )
                    }
                }
                Spacer(Modifier.height(6.dp))
                OutlinedTextField(
                    value = code,
                    onValueChange = { code = it.trim() },
                    label = { Text(stringResource(R.string.settings_stellar_pair_code)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    enabled = !busy && !searching,
                    modifier = Modifier.fillMaxWidth(),
                )
                error?.let { text ->
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = text,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = !busy && !searching && supported &&
                    port.toIntOrNull() != null && code.isNotEmpty(),
                onClick = {
                    busy = true
                    error = null
                    scope.launch {
                        val r = StellarLocal.pair(context, host, port.toIntOrNull() ?: 0, code)
                        busy = false
                        if (r.isFailure) {
                            error = pairFailedFmt.format(
                                r.exceptionOrNull()?.message ?: r.exceptionOrNull()?.javaClass?.simpleName
                            )
                        } else {
                            onDone()
                            onDismiss()
                        }
                    }
                },
            ) {
                Text(stringResource(R.string.settings_stellar_pair))
            }
        },
        dismissButton = {
            TextButton(enabled = !busy && !searching, onClick = onDismiss) {
                Text(stringResource(R.string.common_cancel))
            }
        },
    )
}

/**
 * 权限页的 Stellar 大卡片入口行（用户指令 2027-01：放到 Shizuku 激活下面）：
 * 图标 + 标题 + 状态摘要 + 前向箭头，整行可点进 Stellar 子页。
 */
@Composable
internal fun StellarEntryRow(context: Context, tick: Int, onOpen: () -> Unit) {
    val state = remember(tick) { StellarLocal.state(context) }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onOpen() }
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Surface(
            modifier = Modifier.size(40.dp),
            color = MaterialTheme.colorScheme.primaryContainer,
            shape = MaterialTheme.shapes.medium,
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_settings_stellar),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onPrimaryContainer,
                modifier = Modifier
                    .padding(8.dp)
                    .size(24.dp),
            )
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = stringResource(R.string.settings_perm_stellar_title),
                style = MaterialTheme.typography.bodyLarge,
            )
            Text(
                text = stellarStateText(state),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        // 前向箭头与 NavRow 同款（ArrowBack 旋转 180°）
        Icon(
            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
            modifier = Modifier
                .size(20.dp)
                .graphicsLayer { rotationZ = 180f },
        )
    }
}

/** 状态 → 摘要文案（状态卡与权限页入口行共用）。 */
@Composable
private fun stellarStateText(state: StellarLocal.State): String = stringResource(
    when (state) {
        StellarLocal.State.NOT_PAIRED -> R.string.settings_stellar_not_paired
        StellarLocal.State.NOT_CONNECTED -> R.string.settings_stellar_not_connected
        StellarLocal.State.CONNECTED -> R.string.settings_stellar_connected
        StellarLocal.State.ROOT_READY -> R.string.settings_stellar_root_ready
    }
)

/** shell 通道 → 文案（能力共享口径，自检卡用）。 */
@Composable
private fun shellSourceText(source: PrivilegedShell.Source): String = stringResource(
    when (source) {
        PrivilegedShell.Source.STELLAR -> R.string.settings_stellar_source_stellar
        PrivilegedShell.Source.SHIZUKU -> R.string.settings_stellar_source_shizuku
        PrivilegedShell.Source.NONE -> R.string.settings_stellar_source_none
    }
)

/** 自检卡：跑一条 `id` 显示输出（uid=2000 shell / uid=0 root），通道可用性一目了然。 */
@Composable
private fun StellarSelfTestCard(
    context: Context,
    state: StellarLocal.State,
    scope: CoroutineScope,
) {
    var running by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<String?>(null) }
    // 协程里不能调 stringResource——文案都在组合期备好
    val failedFmt = stringResource(R.string.settings_stellar_selftest_failed)
    val srcLabel = shellSourceText(PrivilegedShell.Source.STELLAR)

    SettingsCard(title = stringResource(R.string.settings_stellar_section_selftest)) {
        Text(
            text = stringResource(R.string.settings_stellar_selftest_hint),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(8.dp))
        OutlinedButton(
            enabled = state != StellarLocal.State.NOT_PAIRED && !running,
            onClick = {
                running = true
                result = null
                scope.launch {
                    result = runCatching {
                        "[$srcLabel] " + StellarLocal.exec(context, arrayOf("id"))
                    }.getOrElse {
                        failedFmt.format(it.message ?: it.javaClass.simpleName)
                    }
                    running = false
                }
            },
        ) {
            Text(
                stringResource(
                    if (running) R.string.settings_stellar_selftest_running
                    else R.string.settings_stellar_selftest_run
                )
            )
        }
        result?.let { text ->
            Spacer(Modifier.height(8.dp))
            Text(
                text = text,
                style = MaterialTheme.typography.bodySmall,
                fontFamily = FontFamily.Monospace,
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
    }
}