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

package com.meapet.mobile.ui.component

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Image
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.meapet.mobile.R
import com.meapet.mobile.chat.AttachmentKind
import com.meapet.mobile.chat.AttachmentRef

/** 芯片里文件名可见长度上限（超出走中段截断、保留扩展名尾缀，人裁）。 */
private const val CHIP_NAME_MAX_CHARS = 24

/**
 * 输入药丸上侧的附件 chip 行（attachment-input，人 2026-12-03 定形）。
 *
 * - 行初始只有一个很小的加号；每选一个文件多一个 chip，
 *   **新 chip 从前端进入，把加号和已选文件一起往后挤**（加号停在行尾）；
 * - chip 尾部带 × 移除（人裁）；
 * - **单行横向滚动 + 文件名截断**（人裁）：行恒为一行，不换行、不限量，超宽整行滑。
 *
 * 摆放与可见性由调用方管（贴着 ChatInputBar 上方、随它一起随键盘/档位动）。
 *
 * @param attachments 待发附件（新者在前的列表，直接按序渲染）
 * @param visible 是否可见（档1/调位/多选让位时整行隐藏，口径同 ChatInputBar 的 barVisible）
 * @param onRemove 点 chip 的 ×
 * @param onAdd 点加号（调用方拉起 OpenDocument）
 */
@Composable
fun AttachmentChipRow(
    attachments: List<AttachmentRef>,
    visible: Boolean,
    onRemove: (String) -> Unit,
    onAdd: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (!visible && attachments.isEmpty()) return
    Row(
        modifier = modifier
            .padding(horizontal = 16.dp)
            .horizontalScroll(rememberScrollState()),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Start,
    ) {
        for (ref in attachments) {
            AttachmentChip(ref = ref, onRemove = { onRemove(ref.id) })
        }
        // 加号：很小，停在 chip 行的尾端（新 chip 进前端时它被往后挤）
        // 不置灰（人裁 2026-12-03 修正）：text-only 模型也收文本附件，入口恒开；
        // 「这一颗是不是图片」的闸在 AttachmentStore.ingest 落盘前判。
        Box(
            modifier = Modifier
                .padding(start = 6.dp)
                .size(26.dp)
                .clip(RoundedCornerShape(13.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f))
                .clickable { onAdd() },
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Default.Add,
                contentDescription = stringResource(R.string.chat_attach_add),
                modifier = Modifier.size(16.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun AttachmentChip(ref: AttachmentRef, onRemove: () -> Unit) {
    Row(
        modifier = Modifier
            .padding(start = 6.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.14f))
            .padding(start = 10.dp, end = 4.dp, top = 5.dp, bottom = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = if (ref.kind == AttachmentKind.IMAGE) Icons.Default.Image else Icons.Default.Description,
            contentDescription = null,
            modifier = Modifier.size(14.dp),
            tint = MaterialTheme.colorScheme.primary,
        )
        Spacer(modifier = Modifier.width(6.dp))
        Text(
            text = chipDisplayName(ref.fileName),
            color = MaterialTheme.colorScheme.onSurface,
            style = MaterialTheme.typography.labelMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Icon(
            imageVector = Icons.Default.Close,
            contentDescription = stringResource(R.string.chat_attach_remove, ref.fileName),
            modifier = Modifier
                .padding(start = 4.dp)
                .size(16.dp)
                .clip(RoundedCornerShape(8.dp))
                .clickable { onRemove() },
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/**
 * 文件名截断：保尾舍中——长名裁成「前段…扩展名」，扩展名一眼可辨（人裁「保留尾缀」）。
 */
internal fun chipDisplayName(name: String): String {
    if (name.length <= CHIP_NAME_MAX_CHARS) return name
    val hasExt = name.contains('.') && !name.endsWith(".")
    val ext = if (hasExt) name.substringAfterLast('.') else ""
    val base = if (hasExt) name.substringBeforeLast('.') else name
    val keep = (CHIP_NAME_MAX_CHARS - ext.length - 1).coerceAtLeast(6)
    return buildString {
        append(base.take(keep))
        append('…')
        if (ext.isNotEmpty()) append('.').append(ext)
    }
}
