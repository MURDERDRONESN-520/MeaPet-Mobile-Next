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

package com.meapet.mobile.vision.readers

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.meapet.mobile.vision.LocalImageDescriber
import com.meapet.mobile.vision.VisionEncoder
import com.meapet.mobile.vision.engine.SmolVlmEngine

/**
 * 本地 VLM 描述器（unified-vision-module §6.2 readers/LocalVlmReader）：
 * 端侧 SmolVlmEngine 看一张图出一句描述——`LOCAL` 档的落地处。
 *
 * 实现 [LocalImageDescriber] 接缝（输入 data URL）：先经统一编码层解码还原位图，
 * 交引擎描述后回收（引擎契约：调用方负责 `recycle()`）。
 * 引擎缺席（模型未导入/构建失败）或解码失败返回 null——调用方据此如实说明，绝不抛。
 *
 * 引擎实例经 provider 取（AppContainer 懒建、模型换掉时可重建），描述器本身不建引擎、
 * 不决定用不用本地（那是 `VisionRouter` 的判定面）。
 */
class LocalVlmReader(
    private val engineProvider: () -> SmolVlmEngine?,
) : LocalImageDescriber {

    /** 看整帧位图（识屏通路形状：帧已在调用方手里）。 */
    fun describeBitmap(bitmap: Bitmap): String? = engineProvider()?.describe(bitmap)

    override fun describe(dataUrl: String): String? {
        val engine = engineProvider() ?: return null
        val bytes = VisionEncoder.decodeDataUrlBytes(dataUrl) ?: return null
        val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return null
        try {
            return engine.describe(bitmap)
        } finally {
            bitmap.recycle()
        }
    }
}
