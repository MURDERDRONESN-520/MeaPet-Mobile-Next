package com.meapet.mobile.ui.screen.settings

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.meapet.mobile.R
import com.meapet.mobile.screen.ocr.PpOcrModelState
import com.meapet.mobile.screen.vision.SmolVlmModelState
import com.meapet.mobile.viewmodel.SettingsUiState
import com.meapet.mobile.viewmodel.SettingsViewModel

/**
 * DLC 页内容：**一行装载开关**，别的什么都不放（人 2026-11-15 裁：UI 只留
 * 「装载本地识屏包」一行，不加导向识屏的以及其他附加的）。
 *
 * 两态（同一裁决）：**未导入** ⇒ 连这一行都没有——没导入的包不存在；
 * **已导入** ⇒ 出现这一行，勾选才启用。判定用包级派生值 [SettingsUiState.dlcLocalScreenImported]，
 * 不用开关值——用开关当条件的话，关掉装载这行会整个消失，用户找不到重新装载的地方。
 *
 * **长按这一行进多选**（小组件页同款逻辑，人 2026-11-15 定）：多选态下垃圾桶出现在
 * ＋ 左侧，点即卸载；＋ 逆时针转 45° 成 ✕（点 ✕ 退出多选，+45° 回 ＋）。
 * 卸载删的是**资源**（两个模型管理器 `deleteModel`），装载开关与子开关的值都不动——
 * 资源没了装载自然落空，但配置保留，重新导入即回到原样。
 *
 * 多选态通过 [DlcFabState] 递给设置页的 FAB 槽（＋/垃圾桶/✕ 都不在本文件渲染——
 * 它们固定屏幕右下角、与内容不在一个层面、不随页面滚动）。装载是**第二道闸**，
 * 不是替换：没装载时识屏页那两格不渲染、**运行时也不生效**（闸在
 * `ScreenRecognitionController` 的 `localOcrEffective` / `localVisionEffective`），
 * 子开关值保留，重新装载回到原样。
 */
@Composable
internal fun DlcScreen(
    state: SettingsUiState,
    viewModel: SettingsViewModel,
    darkTheme: Boolean,
) {
    var selecting by rememberSaveable { mutableStateOf(false) }

    if (state.dlcLocalScreenImported) {
        SettingsCard {
            SettingsSwitchRow(
                label = stringResource(R.string.settings_dlc_local_enable),
                // 关闭态不给说明（人 2026-11-15 裁：去掉"未装载：那两格不出现在…"——
                // 不在 = 不渲染，无需一整句来解释一句看不见的话）
                description = if (state.dlcLocalScreenEnabled)
                    stringResource(R.string.settings_dlc_local_on)
                else
                    "",
                checked = state.dlcLocalScreenEnabled,
                darkTheme = darkTheme,
                onCheckedChange = { viewModel.updateDlcLocalScreenEnabled(it) },
                modifier = Modifier.combinedClickable(
                    onClick = { },
                    onLongClick = { selecting = true },
                ),
            )
        }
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
    DlcFabState.onExitSelecting = { selecting = false }
    DlcFabState.onUnload = {
        selecting = false
        viewModel.unloadDlcLocalScreenPack()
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
    val pickPack = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        uri?.let { viewModel.importDlcPack(it) }
    }
    val busy = state.dlcPackBusy ||
        state.ppOcrModelState == PpOcrModelState.Importing ||
        state.smolVlmModelState == SmolVlmModelState.Importing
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
                    else pickPack.launch(arrayOf("application/zip", "application/octet-stream"))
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

/**
 * 设置根列表那行的摘要：第一格是装载态，第二格是资源态（导入与装载两轴分开，丙）。
 *
 * 资源态取"两路任一就绪即算就绪"的宽松口径：这包是捆绑卖的，
 * 只导入了 OCR 也算"资源部分在场"。
 */
internal fun dlcLocalPackSummaryParts(state: SettingsUiState): Pair<Int, Int> {
    val ocrReady = state.ppOcrModelState is PpOcrModelState.Ready
    val vlmReady = state.smolVlmModelState is SmolVlmModelState.Ready
    return (if (state.dlcLocalScreenEnabled) R.string.settings_dlc_pack_loaded
            else R.string.settings_dlc_pack_off) to
        (if (ocrReady || vlmReady) R.string.settings_dlc_pack_res_present
         else R.string.settings_dlc_pack_res_missing)
}

@Composable
internal fun dlcLocalPackSummary(state: SettingsUiState): String {
    val (loaded, res) = dlcLocalPackSummaryParts(state)
    return stringResource(R.string.settings_screen_summary_join_fmt, stringResource(loaded), stringResource(res))
}
