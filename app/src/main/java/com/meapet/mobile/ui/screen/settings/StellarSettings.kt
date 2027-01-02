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

import android.content.Context
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.meapet.mobile.R
import com.meapet.mobile.stellar.PrivilegedShell
import com.meapet.mobile.stellar.StellarAuth
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import roro.stellar.Stellar

/** Stellar 管理器下载页（激活引导第一步与「下载」按钮送这里）。 */
private const val STELLAR_RELEASES_URL = "https://github.com/roro2239/Stellar/releases/latest"

/**
 * Stellar 子页（权限页大卡片入口，用户指令 2027-01）：状态卡 + 激活引导 + 能力共享 +
 * shell 自检。Stellar 是 Shizuku 的深度定制分支——ADB 无线调试或 Root 激活服务后，
 * 本应用经 StellarProvider 收到 binder 推送，Stellar.newProcess 即特权 shell 通道，
 * 不必再装 Shizuku（权限共享：[PrivilegedShell] 统一路由，Stellar 优先、Shizuku 兜底）。
 *
 * 状态刷新口径与 ShizukuRow 一致：binder 三监听（received sticky / dead / 授权结果）
 * + ON_RESUME 重读 + 按钮幂等回读。binder 只有服务端推送、没有主动拉取路径，
 * 激活服务后状态没跟上时引导卡有「重进本页」注记。
 */
@Composable
internal fun StellarPage() {
    val context = LocalContext.current
    val (stellarState, refreshState) = rememberStellarState(context)
    val uriHandler = LocalUriHandler.current
    val scope = rememberCoroutineScope()

    // ── 状态卡：四态 + 运行模式 + 版本 ──
    SettingsCard(title = stringResource(R.string.settings_stellar_section_status)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(text = "Stellar", style = MaterialTheme.typography.bodyLarge)
                Text(
                    text = stellarStateText(stellarState),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.width(8.dp))
            OutlinedButton(onClick = {
                when (stellarState) {
                    StellarAuth.State.NOT_INSTALLED -> uriHandler.openUri(STELLAR_RELEASES_URL)
                    StellarAuth.State.NOT_RUNNING -> StellarAuth.openManager(context)
                    StellarAuth.State.NO_PERMISSION -> StellarAuth.requestPermission()
                    // 已授权：幂等回读（与 ShizukuRow 的「已授权」按钮同语义）
                    StellarAuth.State.GRANTED -> refreshState()
                }
            }) {
                Text(
                    stringResource(
                        when (stellarState) {
                            StellarAuth.State.NOT_INSTALLED -> R.string.settings_stellar_download
                            StellarAuth.State.NOT_RUNNING -> R.string.settings_stellar_open_manager
                            StellarAuth.State.NO_PERMISSION -> R.string.settings_stellar_request
                            StellarAuth.State.GRANTED -> R.string.settings_stellar_authorized_button
                        }
                    )
                )
            }
        }
        if (stellarState == StellarAuth.State.GRANTED) {
            val uid = StellarAuth.serviceUid()
            Spacer(Modifier.height(6.dp))
            Text(
                text = when (uid) {
                    0 -> stringResource(R.string.settings_stellar_mode_root)
                    2000 -> stringResource(R.string.settings_stellar_mode_adb)
                    else -> stringResource(R.string.settings_stellar_mode_unknown, uid)
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            StellarAuth.versionName()?.let { ver ->
                Spacer(Modifier.height(2.dp))
                Text(
                    text = stringResource(R.string.settings_stellar_version_fmt, ver),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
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
        Spacer(Modifier.height(8.dp))
        OutlinedButton(onClick = { uriHandler.openUri(STELLAR_RELEASES_URL) }) {
            Text(stringResource(R.string.settings_stellar_download))
        }
    }

    // ── 能力共享卡：当前 shell 通道 + 共享范围 ──
    val shellSource = remember(stellarState) { PrivilegedShell.source(context) }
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

    // ── shell 自检卡：跑一条 id 验证通道 ──
    StellarSelfTestCard(context, stellarState, scope)
}

/** 四态 → 摘要文案（状态卡与权限页入口行共用）。 */
@Composable
private fun stellarStateText(state: StellarAuth.State): String = stringResource(
    when (state) {
        StellarAuth.State.NOT_INSTALLED -> R.string.settings_stellar_not_installed
        StellarAuth.State.NOT_RUNNING -> R.string.settings_stellar_not_running
        StellarAuth.State.GRANTED -> R.string.settings_stellar_granted
        StellarAuth.State.NO_PERMISSION -> R.string.settings_stellar_denied
    }
)

/** shell 通道 → 文案（能力共享卡与自检卡共用）。 */
@Composable
private fun shellSourceText(source: PrivilegedShell.Source): String = stringResource(
    when (source) {
        PrivilegedShell.Source.STELLAR -> R.string.settings_stellar_source_stellar
        PrivilegedShell.Source.SHIZUKU -> R.string.settings_stellar_source_shizuku
        PrivilegedShell.Source.NONE -> R.string.settings_stellar_source_none
    }
)

/** 自检卡：运行 `id` 显示输出（uid=2000 shell / uid=0 root），通道可用性一目了然。 */
@Composable
private fun StellarSelfTestCard(
    context: Context,
    stellarState: StellarAuth.State,
    scope: CoroutineScope,
) {
    var running by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<String?>(null) }
    // 协程里不能调 stringResource——失败文案与通道标签都在组合期备好
    val failedFmt = stringResource(R.string.settings_stellar_selftest_failed)
    val sourceLabel = shellSourceText(remember(stellarState) { PrivilegedShell.source(context) })

    SettingsCard(title = stringResource(R.string.settings_stellar_section_selftest)) {
        Text(
            text = stringResource(R.string.settings_stellar_selftest_hint),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(8.dp))
        OutlinedButton(
            enabled = stellarState == StellarAuth.State.GRANTED && !running,
            onClick = {
                running = true
                result = null
                scope.launch {
                    result = runCatching {
                        val out = PrivilegedShell.exec(context, arrayOf("id"))
                        "[$sourceLabel] $out"
                    }.getOrElse {
                        failedFmt.format(it.message ?: it.javaClass.simpleName)
                    }
                    running = false
                }
            }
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
 * Stellar 状态实时桥：返回 (状态, 回读函数)。
 *
 * binder 三监听（received sticky / dead / 授权结果）+ ON_RESUME 重读。Stellar 的
 * binder 由服务端**推送**（StellarProvider.call），没有应用侧主动拉取路径——监听是
 * 页面里唯一能感知「服务刚激活/刚断开/刚授权」的途径。读数都经 [StellarAuth] 包装
 * （requireService 未连接时抛 IllegalStateException，不裸调）。
 */
@Composable
private fun rememberStellarState(context: Context): Pair<StellarAuth.State, () -> Unit> {
    var state by remember { mutableStateOf(StellarAuth.state(context)) }
    val refresh: () -> Unit = { state = StellarAuth.state(context) }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, context) {
        val received = Stellar.OnBinderReceivedListener { refresh() }
        val dead = Stellar.OnBinderDeadListener { refresh() }
        val permResult = Stellar.OnRequestPermissionResultListener { _, _, _ -> refresh() }
        Stellar.addBinderReceivedListenerSticky(received)
        Stellar.addBinderDeadListener(dead)
        Stellar.addRequestPermissionResultListener(permResult)
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) refresh()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            Stellar.removeBinderReceivedListener(received)
            Stellar.removeBinderDeadListener(dead)
            Stellar.removeRequestPermissionResultListener(permResult)
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }
    return state to refresh
}

/**
 * 权限页的 Stellar 大卡片入口行（用户指令 2027-01：放到 Shizuku 激活下面）：
 * 图标 + 标题 + 四态摘要 + 前向箭头，整行可点进 Stellar 子页。
 */
@Composable
internal fun StellarEntryRow(context: Context, tick: Int, onOpen: () -> Unit) {
    val state = remember(tick) { StellarAuth.state(context) }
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