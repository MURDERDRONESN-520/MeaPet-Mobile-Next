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

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.meapet.mobile.R
import com.meapet.mobile.ui.InitPageScaffold

/**
 * 老单份配置迁移初始化全屏页（multi-provider + initialization-fullscreen-pages）。
 *
 * 检测到老配置时独占屏展示，要求用户为它起一个永久 provider id；确认后由调用方 [onConfirm]
 * 平移。id 是永久标识（请求快照/会话/凭据引用都用它），故由用户显式定、不可自动取固定值。
 */
@Composable
fun ProviderMigrationDialog(
    onConfirm: (id: String) -> Unit,
) {
    var id by remember { mutableStateOf("") }
    val valid = remember(id) { ID_REGEX.matches(id) }

    InitPageScaffold(
        title = stringResource(R.string.provider_migration_title),
        body = {
            Column {
                Text(
                    stringResource(R.string.provider_migration_body),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(12.dp))
                OutlinedTextField(
                    value = id,
                    onValueChange = { id = it.trim() },
                    label = { Text(stringResource(R.string.provider_migration_id_label)) },
                    placeholder = { Text(stringResource(R.string.provider_migration_id_hint)) },
                    singleLine = true,
                    isError = id.isNotEmpty() && !valid,
                    supportingText = {
                        if (id.isNotEmpty() && !valid) {
                            Text(stringResource(R.string.provider_migration_id_invalid))
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        actions = {
            Row(modifier = Modifier.fillMaxWidth()) {
                Spacer(Modifier.weight(1f))
                TextButton(onClick = { if (valid) onConfirm(id) }, enabled = valid) {
                    Text(stringResource(R.string.provider_migration_confirm))
                }
            }
        },
        mandatory = true,
    )
}

private val ID_REGEX = Regex("[a-z0-9-]+")
