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

package com.meapet.mobile.music

import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import java.io.File

/**
 * 封面的 Compose 侧消费：按「条目 id + 目标边长」缓存一份缩略位图，缺封面给方形占位。
 *
 * 提案的回落口径（字面）：**缺封面回落方形占位（名称首字 + 主题色底），不得塌成圆形或无图**；
 * 无 coil 等图片库（仓内 grep 零命中），现成通路就是「解码成 Bitmap → `asImageBitmap()` +
 * `ContentScale.Crop`」（`AppearanceSettings.kt:274-282` 先例），这里照它。
 *
 * 两层成本闸（提案「缩略图按压缩口径预生成，避免滚动时逐帧全图解码」）：
 * 1. [MusicCover.decodeThumbnail] 在 IO 线程跑，首帧显示占位、解好再替换——滚动列表里
 *    每次重组都不重读文件；
 * 2. 进程级 LRU（上限 [MAX_CACHED] 条），同一首切盘/搜索来回命中缓存。
 *
 * 文件不在（条目被删）→ 解析失败 → 占位。缓存以 id 为键、条目删除后自然不再被引用。
 */
object MusicCoverThumbnails {

    /** 缓存条数封顶（AI 补：128px ARGB ≈ 64KB/条，64 条 ≈ 4MB，够一整屏来回切）。 */
    const val MAX_CACHED = 64

    /** 采样边长：上区 64dp、列表行 48dp，128px 覆盖 2x–3x 屏密度。 */
    const val THUMB_PX = 128

    private val cache: android.util.LruCache<String, Bitmap> =
        android.util.LruCache<String, Bitmap>(MAX_CACHED)

    /** 封面字节 → 缩略位图；没有封面文件/解析失败返回 null（调用方画占位）。 */
    fun thumbnailOrNull(filePath: String?, targetPx: Int = THUMB_PX): Bitmap? {
        val path = filePath ?: return null
        val key = "$path@$targetPx"
        cache.get(key)?.let { return it }
        val file = File(path)
        if (!file.isFile) return null
        val bytes = MusicCover.read(file) ?: return null
        val bmp = MusicCover.decodeThumbnail(bytes, targetPx) ?: return null
        cache.put(key, bmp)
        return bmp
    }
}

/**
 * 一首的方形封面：有图裁剪填满，没图给「名称首字 + 主题色底」。
 *
 * 尺寸由调用方给（上区 64dp / 列表行 48dp / 添加行同款，人裁 15:43:53 的档位）。
 */
@Composable
fun MusicEntryCover(
    entryId: String,
    name: String,
    modifier: Modifier = Modifier,
    size: Dp = 48.dp,
) {
    val app = LocalContext.current.applicationContext as android.app.Application
    val path = remember(entryId) {
        com.meapet.mobile.app.MeaPetApplication.from(app).musicLibrary.pathOf(entryId)
    }
    var bitmap by remember(entryId, path) { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(entryId, path) {
        bitmap = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            MusicCoverThumbnails.thumbnailOrNull(path)
        }
    }
    val bmp = bitmap
    if (bmp != null) {
        androidx.compose.foundation.Image(
            bitmap = bmp.asImageBitmap(),
            contentDescription = null,
            modifier = modifier.size(size),
            contentScale = ContentScale.Crop,
        )
    } else {
        CoverPlaceholder(name = name, modifier = modifier.size(size))
    }
}

/** 封面回落占位（方形、名称首字、主题色底）——缺封面、m4a/ogg/wav、解析失败都落这一格。 */
@Composable
fun CoverPlaceholder(
    name: String,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier.background(MaterialTheme.colorScheme.primaryContainer),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = name.take(1).ifEmpty { "♪" },
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onPrimaryContainer,
            textAlign = TextAlign.Center,
        )
    }
}
