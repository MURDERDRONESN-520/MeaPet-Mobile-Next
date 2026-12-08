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

package com.meapet.mobile.avatar

import java.text.BreakIterator

/**
 * 助手头像的**可序列化描述**（聊天列表那颗圆点显示什么）。
 *
 * 两档互斥（人 2026-11-06 裁）：文本档允许自定义，但**只允许 1 个字素**；图片档存的是
 * 裁剪落地后的绝对路径，与 `wallpaper_path` 同属设备绑定值——路径不进备份导出清单，
 * 图片本体走 `BackupCategory.AVATAR`，导入时重新落位。
 */
sealed interface AvatarSpec {

    /** 文本头像；[text] 为空就是出厂那颗 `M`。 */
    data class Letter(val text: String) : AvatarSpec

    /** 图片头像；[path] 是 filesDir 下裁好的正方形 PNG 绝对路径。 */
    data class Image(val path: String) : AvatarSpec

    companion object {
        /** 出厂值。 */
        val Default: Letter = Letter("")

        /** 落盘用的紧凑值：图片档写 `image:<path>`，文本档直接写字母（可空）。 */
        fun encode(spec: AvatarSpec): String = when (spec) {
            is Image -> "image:" + spec.path
            is Letter -> spec.text
        }

        /** 读回。脏值（例如手改过设置文件）一律回落默认，不崩也不猜。 */
        fun decode(raw: String): AvatarSpec = when {
            raw.startsWith("image:") -> Image(raw.removePrefix("image:"))
            else -> Letter(raw)
        }
    }
}

/**
 * 字素数——**不是** UTF-16 长度：`👨‍🎓` 那种组合序列在 UTF-16 里是 5 个 code unit，
 * 按长度判会把用户合法的"一个字符"拒掉。
 */
fun graphemeCount(text: String): Int {
    val it = BreakIterator.getCharacterInstance()
    it.setText(text)
    // 数的是**字素之间的边界**，不是边界个数：first() 给的是 0 号边界，
    // 每调用一次 next() 才跨过一个字素。把 first() 也计一次会恒多 1
    // （单字被判成 2 → "一个字"永远不合格，这一格就是这么写坏的）。
    it.first()
    var count = 0
    while (it.next() != BreakIterator.DONE) count++
    return count
}

/** 取第一个字素（按字素切，不按 code unit——`👨‍🎓` 的前"一个字符"仍是那一个组合序列）。 */
fun firstGrapheme(text: String): String {
    if (text.isEmpty()) return text
    val it = java.text.BreakIterator.getCharacterInstance()
    it.setText(text)
    it.first()
    return text.substring(0, it.next())
}

/** 只允许 1 个字素（空串合法＝回落默认那颗 `M`）。首尾空白不算内容。 */
fun isSingleGrapheme(text: String): Boolean {
    val trimmed = text.trim()
    return trimmed.isEmpty() || graphemeCount(trimmed) == 1
}
