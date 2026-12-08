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

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.meapet.mobile.R
import com.meapet.mobile.security.TrustVerdict
import com.meapet.mobile.security.MigrationDirection
import com.meapet.mobile.viewmodel.AtRestSecurityViewModel
import com.meapet.mobile.viewmodel.AtRestUiState

/**
 * 「本机数据常驻加密」节（设置 → 数据与备份）。
 *
 * 三件必须说清的事都写进文案，不藏进弹窗：
 * - **范围**：只有聊天、记忆、API Key 三路（人工裁决 2026-10-20 09:40）；壁纸、设置页其余键、
 *   DataStore 的 protobuf 文件本体、以及导出包内的内容都不在此列（导出件里是明文 JSON + zip4j 信封）。
 * - **门控是设备自报**：引导锁状态由本机 ROM 提供，应用侧拿不到硬件签发的证明，
 *   所以这一环只证"这台机器怎么说自己"，**我们无法替它背书**。
 * - **解不开就是解不开**：密钥丢失不做静默降级，只给"重置=旧数据作废"这一条明示通路。
 */
@Composable
internal fun AtRestSecuritySection(viewModel: AtRestSecurityViewModel, darkTheme: Boolean) {
    val state by viewModel.state.collectAsState()
    var showDiscardConfirm by remember { mutableStateOf(false) }
    val trusted = state.trust?.verdict == TrustVerdict.TRUSTED

    Column(Modifier.fillMaxWidth()) {
        SectionTitle(stringResource(R.string.settings_protection_section))
        SettingsSwitchRow(
            label = stringResource(R.string.settings_protection_switch),
            description = when {
                state.busy -> stringResource(R.string.settings_protection_busy)
                !trusted -> stringResource(R.string.settings_protection_untrusted)
                state.enabled -> stringResource(R.string.settings_protection_on)
                else -> stringResource(R.string.settings_protection_off)
            },
            checked = state.enabled,
            darkTheme = darkTheme,
            enabled = trusted && !state.busy,
            onCheckedChange = { on -> viewModel.setEnabled(on) }
        )

        // 门控读数常驻：置灰了却看不见凭什么置灰，等于让用户猜
        state.trust?.let { trust ->
            if (!trusted) {
                Body(
                    when (trust.verdict) {
                        TrustVerdict.UNTRUSTED ->
                            stringResource(R.string.settings_protection_unlocked_boot, trust.detail)
                        else ->
                            stringResource(R.string.settings_protection_unreadable_boot, trust.detail)
                    },
                    alpha = ALPHA_MUTED_TEXT
                )
            } else {
                Body(stringResource(R.string.settings_protection_trusted, trust.detail), alpha = ALPHA_FAINT_TEXT)
            }
        }

        if (state.busy) {
            LinearProgressLike(state.doneSteps.toFloat() / state.totalSteps)
            Body(
                stringResource(R.string.settings_protection_progress_fmt, state.doneSteps, state.totalSteps) +
                    (state.lastStep?.let { stringResource(R.string.settings_protection_step_done_fmt, it) } ?: ""),
                alpha = ALPHA_MUTED_TEXT
            )
        }

        state.leftover?.let { leftover ->
            Body(
                stringResource(
                    R.string.settings_protection_leftover_fmt,
                    stringResource(directionLabelRes(leftover.direction)),
                    leftover.doneSteps.size,
                    AtRestUiState.TOTAL_STEPS
                ),
                alpha = ALPHA_MUTED_TEXT
            )
            OutlinedButton(onClick = { viewModel.resumeLeftover() }, enabled = !state.busy) {
                Text(stringResource(R.string.settings_protection_resume))
            }
        }

        if (state.inconsistent && state.leftover == null) {
            Body(stringResource(R.string.settings_protection_inconsistent), alpha = ALPHA_MUTED_TEXT)
            OutlinedButton(onClick = { viewModel.reconcile() }, enabled = !state.busy) {
                Text(stringResource(R.string.settings_protection_reapply))
            }
        }

        if (state.enabled) {
            Body(
                stringResource(R.string.settings_protection_bl_warning),
                alpha = ALPHA_MUTED_TEXT
            )
        }

        if (state.keyMissing) {
            Body(
                stringResource(R.string.settings_protection_key_missing),
                alpha = ALPHA_MUTED_TEXT
            )
            OutlinedButton(onClick = { showDiscardConfirm = true }, enabled = !state.busy) {
                Text(stringResource(R.string.settings_protection_reset))
            }
        }

        state.notice?.let {
            Body(it, alpha = ALPHA_MUTED_TEXT)
            TextButton(onClick = { viewModel.dismissNotice() }) { Text(stringResource(R.string.common_got_it)) }
        }
    }

    if (showDiscardConfirm) {
        AlertDialog(
            onDismissRequest = { showDiscardConfirm = false },
            title = { Text(stringResource(R.string.settings_protection_discard_title)) },
            text = {
                Text(
                    stringResource(R.string.settings_protection_discard_body)
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    showDiscardConfirm = false
                    viewModel.discardEncryptedData()
                }) { Text(stringResource(R.string.settings_protection_discard_ok)) }
            },
            dismissButton = {
                TextButton(onClick = { showDiscardConfirm = false }) { Text(stringResource(R.string.settings_protection_discard_cancel)) }
            }
        )
    }
}

/** 方向显示名走资源：组合期用 stringResource 解析。 */
@StringRes
private fun directionLabelRes(direction: MigrationDirection): Int =
    if (direction == MigrationDirection.ENABLE) R.string.settings_protection_direction_enable
    else R.string.settings_protection_direction_restore

@Composable
private fun Body(text: String, alpha: Float = 1f) {
    Text(
        text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = alpha),
        modifier = Modifier.padding(bottom = 8.dp)
    )
}
