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
import android.content.pm.PackageManager
import android.os.Build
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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Stellar 子页（权限页大卡片入口，用户指令 2027-01）：状态卡 + 配对向导/对话框 +
 * Root 激活卡 + 激活引导 + 能力共享 + shell 自检。
 *
 * Stellar 的「无线调试框架」已**整体内嵌**进本应用（vendor 目录
 * app/src/main/java/roro/stellar/manager/，会话编排在 [StellarLocal]）：
 * 配对一次（TLS+SPAKE2，密钥存本应用），之后应用自己连本机无线调试端口直接拿
 * shell（uid=2000）——**不需要安装 Shizuku，也不需要任何管理器 App**。
 * Root 设备另有 su 通道（uid=0，ADB 不可达时自动降级）。
 *
 * 状态刷新：ON_RESUME 重读 + 进页自动探测（已配对未连接时）+ 各按钮动作后重读
 * + 向导等码期间秒级轮询（配对发生在接收器，UI 要感知结果）。
 */
@Composable
internal fun StellarPage() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var state by remember { mutableStateOf(StellarLocal.state(context)) }
    var detail by remember { mutableStateOf(StellarLocal.detail()) }
    var busy by remember { mutableStateOf(false) }
    var showPair by remember { mutableStateOf(false) }

    // ── 配对向导状态（通知中心输码，跟原版一样） ──
    var wizardUi by remember { mutableStateOf(WizardUi.IDLE) }
    var wizardError by remember { mutableStateOf<String?>(null) }

    fun runPairWizard() {
        wizardUi = WizardUi.SEARCHING
        wizardError = null
        scope.launch {
            val outcome = StellarLocal.startPairWizard(context)
            wizardUi = if (outcome is StellarLocal.WizardOutcome.WaitingForCode)
                WizardUi.WAITING else WizardUi.NO_SERVICE
        }
    }

    val permLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) runPairWizard()
        else wizardError = context.getString(R.string.settings_stellar_pair_wizard_perm_denied)
    }

    fun beginPair() {
        // API 33+：配对码在通知里输入，没通知权限这条路走不通——先要权限。
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            permLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            return
        }
        runPairWizard()
    }

    // 等码期间秒级轮询状态（配对由接收器在后台完成，UI 要跟上结果）。
    LaunchedEffect(wizardUi) {
        if (wizardUi != WizardUi.WAITING) return@LaunchedEffect
        val deadline = System.currentTimeMillis() + 150_000L
        while (wizardUi == WizardUi.WAITING && System.currentTimeMillis() < deadline) {
            delay(1000)
            state = StellarLocal.state(context)
            detail = StellarLocal.detail()
            if (StellarLocal.isPaired(context)) wizardUi = WizardUi.IDLE
        }
        if (wizardUi == WizardUi.WAITING) wizardUi = WizardUi.IDLE
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                state = StellarLocal.state(context)
                detail = StellarLocal.detail()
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

    // ── 状态卡 ──
    SettingsCard(title = stringResource(R.string.settings_stellar_section_status)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(text = "Stellar", style = MaterialTheme.typography.bodyLarge)
                Text(
                    text = stellarStateText(state),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.width(8.dp))
            when (state) {
                StellarLocal.State.NOT_PAIRED -> Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedButton(
                        enabled = wizardUi != WizardUi.SEARCHING,
                        onClick = { beginPair() },
                    ) {
                        Text(stringResource(R.string.settings_stellar_pair))
                    }
                    Spacer(Modifier.width(4.dp))
                    TextButton(enabled = wizardUi == WizardUi.IDLE, onClick = { showPair = true }) {
                        Text(stringResource(R.string.settings_stellar_pair_manual))
                    }
                }
                StellarLocal.State.NOT_CONNECTED -> OutlinedButton(
                    enabled = !busy,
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
                StellarLocal.State.CONNECTED -> Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = { showPair = true }) {
                        Text(stringResource(R.string.settings_stellar_repair))
                    }
                    OutlinedButton(onClick = {
                        StellarLocal.disconnect(context)
                        state = StellarLocal.state(context)
                        detail = null
                    }) {
                        Text(stringResource(R.string.settings_stellar_disconnect))
                    }
                }
                // Root 已就绪：无需动作（取消激活在下方 Root 卡）。
                StellarLocal.State.ROOT_READY -> Unit
            }
        }
        // 向导状态提示（搜索中/等码/没搜到）与错误。
        when (wizardUi) {
            WizardUi.SEARCHING -> WizardHint(stringResource(R.string.settings_stellar_pair_wizard_searching))
            WizardUi.WAITING -> WizardHint(stringResource(R.string.settings_stellar_pair_wizard_waiting))
            WizardUi.NO_SERVICE -> WizardHint(stringResource(R.string.settings_stellar_pair_wizard_no_service), error = true)
            WizardUi.IDLE -> Unit
        }
        wizardError?.let { WizardHint(it, error = true) }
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

    // ── Root 激活卡（用户指令 2027-01：增加 root 激活，跟原版一样） ──
    var rootOn by remember(state) { mutableStateOf(StellarLocal.isRootActivated(context)) }
    var rootBusy by remember { mutableStateOf(false) }
    var rootError by remember { mutableStateOf<String?>(null) }
    val rootFailedFmt = stringResource(R.string.settings_stellar_root_failed_fmt)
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

    // ── 配对对话框 ──
    if (showPair) {
        StellarPairDialog(
            onDismiss = { showPair = false },
            onDone = {
                state = StellarLocal.state(context)
                detail = StellarLocal.detail()
            },
        )
    }

    // ── 激活引导卡 ──
    SettingsCard(title = stringResource(R.string.settings_stellar_section_guide)) {
        GuideLine(R.string.settings_stellar_guide_step1)
        GuideLine(R.string.settings_stellar_guide_step2)
        GuideLine(R.string.settings_stellar_guide_step3)
        Spacer(Modifier.height(6.dp))
        Text(
            text = stringResource(R.string.settings_stellar_guide_note),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }

    // ── 能力共享卡：当前 shell 通道 + 共享范围 ──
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

    // ── shell 自检卡 ──
    StellarSelfTestCard(context, state, scope)
}

/** 四态 → 摘要文案（状态卡与权限页入口行共用）。 */
@Composable
private fun stellarStateText(state: StellarLocal.State): String = stringResource(
    when (state) {
        StellarLocal.State.NOT_PAIRED -> R.string.settings_stellar_not_paired
        StellarLocal.State.NOT_CONNECTED -> R.string.settings_stellar_not_connected
        StellarLocal.State.CONNECTED -> R.string.settings_stellar_connected
        StellarLocal.State.ROOT_READY -> R.string.settings_stellar_root_ready
    }
)

/** 配对向导的 UI 状态机。 */
private enum class WizardUi { IDLE, SEARCHING, WAITING, NO_SERVICE }

/** 向导/错误的小字提示行。 */
@Composable
private fun WizardHint(text: String, error: Boolean = false) {
    Spacer(Modifier.height(6.dp))
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        color = if (error) MaterialTheme.colorScheme.error
        else MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

/** shell 通道 → 文案（能力共享卡与自检卡共用）。 */
@Composable
private fun shellSourceText(source: PrivilegedShell.Source): String = stringResource(
    when (source) {
        PrivilegedShell.Source.STELLAR -> R.string.settings_stellar_source_stellar
        PrivilegedShell.Source.SHIZUKU -> R.string.settings_stellar_source_shizuku
        PrivilegedShell.Source.NONE -> R.string.settings_stellar_source_none
    }
)

/**
 * 配对对话框：host + 配对端口 + 配对码。
 * 「自动找端口」= mDNS 发现 _adb-tls-pairing._tcp（系统配对弹窗打开期间才广播）。
 * 无线调试是 Android 11+ 功能，低于 R 时确认键禁用（引导卡第一步也写明）。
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

/** 自检卡：跑一条 `id` 显示输出（uid=2000 shell），内嵌通道可用性一目了然。 */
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

/** 引导卡的一行说明文字。 */
@Composable
private fun GuideLine(res: Int) {
    Text(
        text = stringResource(res),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(vertical = 2.dp),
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