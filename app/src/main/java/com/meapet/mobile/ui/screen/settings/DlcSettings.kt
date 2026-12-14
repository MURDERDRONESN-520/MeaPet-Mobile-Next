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
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.meapet.mobile.R
import com.meapet.mobile.ui.component.filePickerHost
import com.meapet.mobile.knowledge.embedding.EmbeddingModelState
import com.meapet.mobile.screen.ocr.PpOcrModelState
import com.meapet.mobile.screen.vision.SmolVlmModelState
import com.meapet.mobile.viewmodel.SettingsUiState
import com.meapet.mobile.viewmodel.SettingsViewModel

/**
 * DLC 页内容：**每个已导入包一行装载开关**，别的什么都不放（人 2026-11-15 裁：UI 只留
 * 装载行，不加导向识屏的以及其他附加的；2026-11-19 语义嵌入包同形加入第二行）。
 *
 * dlc-as-plain-import 之后本页已经没有任何行——另外几家已按「导入面与开关落它服务的
 * 那一页」各自搬走：本地识屏回识屏页（步 2）、语音识别与整屏翻译回语音页（步 3、步 4）、
 * 语义嵌入落对话页（步 5）；小工具五项内置恒在、连装载态都没有（步 6）。
 * 本页与 ＋ FAB 槽随步 7 容器退役一并删除，现在只剩导入失败的回执显示。
 */
@Composable
internal fun DlcScreen(
    state: SettingsUiState,
    viewModel: SettingsViewModel,
    darkTheme: Boolean,
) {
    // 语义嵌入（模型 + 功能开关）已不在本页（dlc-as-plain-import 步 5）：它服务的检索发生在对话，
    // 导入面与开关落对话页（见 ChatSettings 的 EmbeddingSection）——这一格是**新做**，
    // 对话页此前从来没有过嵌入面（提案定 4 的实测缺口）

    // 小工具五项已内置（dlc-as-plain-import 步 6）：靠声明的包没有装载态，最后这一行连同
    // dlc_toolbox_* 两键一并撤除——菜单里那一组恒在（见 CapabilityRegistry / OverlayMenuWindow）。
    // 本页已没有任何行可多选，故不再向 FAB 槽登记多选态。

    // 翻译（模型 + 功能开关 + 目标语言）已不在本页（dlc-as-plain-import 步 4）：
    // 还原 `673e99d8` 搬走前的分区，整区回到语音页（见 TranslationSettings）——
    // 它和发声发生在同一页，导入面与开关就该在这一页，不再拆成「DLC 装载 + 别处用」

    state.dlcImportError?.let { message ->
        Spacer(Modifier.height(8.dp))
        Text(
            text = message,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.error,
            modifier = Modifier.padding(horizontal = 16.dp),
        )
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
