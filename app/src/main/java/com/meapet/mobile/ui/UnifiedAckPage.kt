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

package com.meapet.mobile.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.meapet.mobile.R
import com.meapet.mobile.ack.AckGate
import com.meapet.mobile.ack.AckRegistry
import kotlinx.coroutines.launch

/**
 * 统一知情页（unified-ack-gates，人裁 2026-12-02「这都需要注册」「统一页统一的目的是
 * 首开一次性展示，避免反复打扰用户」）：集中展示全部「已启用但没告知过」的出端功能闸。
 *
 * 每闸两颗按钮：「不开启 / 开启」——做出任何一种选择都算处理过这条告知，该闸从此不再出现
 * （旧「暂不→下次打开再问」的反复打扰轴已废除）。功能真值随选择落各自的 enabled 键。
 *
 * 全部闸本轮处理完即 [onResolved]；每次决定经 [onGateDecision] 交回调用侧
 * （日记闸选择后要立刻重跑补记，触发时序留在 MainActivity）。
 *
 * 独占全屏页：走 [InitPageScaffold]（与升级前导出页 ProviderMigrationDialog 同款外壳——
 * 人 2026-12-02 裁「没有做成独立页面，升级前导出已经做成独立页面，这个也需要」），
 * 全屏不透明背景盖住底下的桌宠。返回键由调用方 BackHandler 吞掉，主界面不渲染；
 * 页内触摸归本页，由 MainActivity 的 fullScreenLayerOwnsTouch 闸挡住 Live2D 旁路观察器。
 */
@Composable
internal fun UnifiedAckPage(
    registry: AckRegistry,
    onGateDecision: (AckGate) -> Unit,
    onResolved: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    // bump 只用来驱动「决定落盘后重读注册表」；pending 的真值源仍是各自的 DataStore 快照
    var bump by remember { mutableStateOf(0) }
    val pending = remember(bump) { registry.pendingGates() }

    LaunchedEffect(pending.size) { if (pending.isEmpty()) onResolved() }

    InitPageScaffold(
        title = stringResource(R.string.ack_page_title),
        body = {
            Column(modifier = Modifier.fillMaxWidth()) {
                pending.forEach { gate ->
                    Card(modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp)) {
                        Column(modifier = Modifier.padding(16.dp)) {
                            Text(stringResource(gate.titleRes), style = MaterialTheme.typography.titleMedium)
                            Spacer(Modifier.height(8.dp))
                            Text(
                                stringResource(gate.bodyRes, *gate.bodyArgs.toTypedArray()),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Spacer(Modifier.height(12.dp))
                            Row(modifier = Modifier.fillMaxWidth()) {
                                Spacer(Modifier.weight(1f))
                                TextButton(onClick = {
                                    scope.launch {
                                        gate.decide(accepted = false)
                                        onGateDecision(gate)
                                        bump++
                                    }
                                }) { Text(stringResource(gate.disableRes)) }
                                Spacer(Modifier.width(8.dp))
                                TextButton(onClick = {
                                    scope.launch {
                                        gate.decide(accepted = true)
                                        onGateDecision(gate)
                                        bump++
                                    }
                                }) { Text(stringResource(gate.enableRes)) }
                            }
                        }
                    }
                }
            }
        },
        actions = {
            Text(
                stringResource(R.string.ack_page_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth(),
            )
        },
        mandatory = false, // 每闸两颗按钮都是确定性选择，不额外挂「必须完成」提示
    )
}
