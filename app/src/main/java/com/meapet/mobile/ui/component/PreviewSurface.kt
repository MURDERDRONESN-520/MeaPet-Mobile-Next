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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.dp

/**
 * `/` 命令预览弹层的统一底色：与总结消息同款灰低色（surfaceVariant 低透明），
 * 叠左下→右上的细斜线阴影，区别于聊天界面底色。两处预览共用，调样式只改这里。
 */
@Composable
internal fun Modifier.previewSurface(backgroundAlpha: Float): Modifier {
    val stripeColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.10f * backgroundAlpha)
    return this
        .clip(RoundedCornerShape(16.dp))
        .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f * backgroundAlpha))
        .drawBehind {
            val stroke = 1.dp.toPx()
            val step = 12.dp.toPx()
            var x = -size.height
            while (x < size.width) {
                drawLine(stripeColor, Offset(x, size.height), Offset(x + size.height, 0f), strokeWidth = stroke)
                x += step
            }
        }
}
