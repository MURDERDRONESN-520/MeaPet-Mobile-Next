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

import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.runtime.Composable
import androidx.compose.runtime.produceState
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import java.io.File

/**
 * 头像图片档的解码与缓存。
 *
 * 聊天列表每条助手消息都要画这颗圆点，所以解码不能落在 UI 线程、也不能每次重组重来：
 * 一张 256px 方图解码约 0.26 MB，缓存按路径收（换图就换路径），容量 [MAX_CACHED] 足够。
 * 解不出（文件被删、坏图）返回 null，由调用方回落文本档——不留空白圆。
 */
@Composable
fun rememberAvatarBitmap(path: String?): ImageBitmap? {
    val context = LocalContext.current
    return produceState<ImageBitmap?>(initialValue = null, key1 = path, key2 = context) {
        value = if (path.isNullOrBlank()) {
            null
        } else {
            cache.get(path) ?: runCatching {
                val file = File(path)
                if (!file.isFile) return@runCatching null
                val decoded = BitmapFactory.decodeFile(path) ?: return@runCatching null
                decoded.asImageBitmap().also { cache.put(path, it) }
            }.getOrNull()
        }
    }.value
}

private const val MAX_CACHED = 8

private val cache = LruCache<String, ImageBitmap>(MAX_CACHED)
