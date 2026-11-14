package com.meapet.mobile.ui.screen.settings

import android.os.Build
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.meapet.mobile.R
import com.meapet.mobile.screen.localVisionActive
import com.meapet.mobile.screen.ocr.PpOcrModelState
import com.meapet.mobile.screen.vision.SmolVlmModelState
import com.meapet.mobile.screen.visionBranchLocks
import com.meapet.mobile.viewmodel.SettingsUiState
import com.meapet.mobile.viewmodel.SettingsViewModel

/**
 * DLC 页：把"受众小但实用"的能力收在一页里（人 2026-11-15 定：与现有子页并列）。
 *
 * 这一页的存在理由 = 降认知负担。它**不是新的开关层**：页里每一格都还是原来那一格，
 * 键、判定逻辑、闸口一个没换。装载语义按丙分两态——**导入**是把资源弄进设备（仍走
 * 「仅本地导入、不做下载 URL、不打进 APK」的旧裁），**装载**是启用已导入的东西，
 * 本页那一列只表达后者。
 *
 * 第一版只有「本地识屏能力包」（人裁乙：本地 OCR 与本地 VLM 在设计上是捆绑的，
 * 要搬就整包搬，被拆开的是云端/本地的同屏，不是本地内部）。
 */
@Composable
internal fun DlcScreen(
    state: SettingsUiState,
    viewModel: SettingsViewModel,
    darkTheme: Boolean,
    onOpenScreenRecognition: () -> Unit,
) {
    SettingsCard {
        LocalScreenBundleCard(state, viewModel, darkTheme, onOpenScreenRecognition)
    }
}

/**
 * 本地识屏能力包：本地识字（PP-OCR）+ 本地看图（SmolVLM）。
 *
 * 搬自识屏页 `ScreenImageChannelCard`，两处语义必须原样保住：
 * - **本地看图受画面伞开关闸**（`screenVisionEnabled`，人 2026-11-06 裁的与门）。伞没开时这一枝
 *   根本不渲染，跟原来一样——画成一个点不动的开关会被读成第三道闸，那就把与门改味了。
 * - **本地识字不受那把伞管**：它有自己的子开关 `screenOcrEnabled`，运行时闸在识屏总开关上
 *   （`ScreenRecognitionController` 里 `isScreenOcrEnabled()` 那一支），跟画面通道是两条线。
 *   所以它在伞关着的时候照样可操作，这不是疏漏。
 *
 * 云端/本地二选一的**不对称锁向**也原样保留（`visionBranchLocks`）：选了云端就把本地这枝锁灰，
 * 锁不住云端——两枝同时为真是老配置与老备份的合法状态，双向都锁会把设置锁死。
 */
@Composable
internal fun LocalScreenBundleCard(
    state: SettingsUiState,
    viewModel: SettingsViewModel,
    darkTheme: Boolean,
    onOpenScreenRecognition: () -> Unit,
) {
    val cloudPicked = state.screenVisionChatModel || state.screenVisionTwoModel
    val localPicked = state.screenLocalVisionEnabled
    val localLocked = visionBranchLocks(cloudPicked, localPicked).second

    var bundleOpen by rememberSaveable { mutableStateOf(true) }
    var localVisionOpen by rememberSaveable { mutableStateOf(true) }

    CollapsibleSection(
        title = stringResource(R.string.settings_dlc_local_title),
        summary = dlcLocalBundleSummary(state),
        expanded = bundleOpen,
        onToggle = { bundleOpen = !bundleOpen }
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
        Spacer(Modifier.height(8.dp))
        OcrModelCard(state, viewModel)

        Spacer(Modifier.height(12.dp))
        if (!state.screenVisionEnabled) {
            // 与门：伞没开，本地看图这一枝就不存在。只说现状 + 指回伞开关那一页，不新造第三道闸
            Text(
                text = stringResource(R.string.settings_dlc_local_umbrella_off),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(6.dp))
            NavRow(
                label = stringResource(R.string.settings_page_screen_recognition),
                onClick = onOpenScreenRecognition,
            )
        } else {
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
                    // 这一格是"要不要在本机多花 10–30 秒看图"的唯一 opt-in。
                    // 导入了模型就自动看图，等于把成本与隐私决定权交给"装过模型"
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

/**
 * DLC 页那一格的收起态摘要：本地识字现值 + 本地看图**生效值**。
 *
 * 生效值走 `localVisionActive`（与门那个纯函数），不直接读 `screenLocalVisionEnabled`——
 * 伞关着却报"本机看图已开"，等于把这一页说成能绕过伞。
 */
internal fun dlcLocalBundleSummaryParts(state: SettingsUiState): Pair<Int, Int> =
    (if (state.screenOcrEnabled) R.string.settings_screen_ocr_on else R.string.settings_screen_ocr_off) to
        (if (localVisionActive(state.screenVisionEnabled, state.screenLocalVisionEnabled))
            R.string.settings_screen_local_watch_on
        else R.string.settings_screen_local_watch_off)

@Composable
internal fun dlcLocalBundleSummary(state: SettingsUiState): String {
    val (ocr, localWatch) = dlcLocalBundleSummaryParts(state)
    return stringResource(R.string.settings_screen_summary_join_fmt, stringResource(ocr), stringResource(localWatch))
}
