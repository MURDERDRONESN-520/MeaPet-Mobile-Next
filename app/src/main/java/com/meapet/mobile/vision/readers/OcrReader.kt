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
import com.meapet.mobile.vision.ocr.OcrPageResult
import com.meapet.mobile.vision.ocr.PpOcrEngine

/**
 * 端侧 OCR 读字器（unified-vision-module §6.2 readers/OcrReader，人裁 2026-12-19：
 * 模块边界含 OCR，OCR 走文字通道、不共享看画面的描述器）。
 *
 * 包装 [PpOcrEngine]：调用方（识屏编排）只认这个 reader，不再直接持有引擎——
 * 与 [LocalVlmReader] 同一形状（provider 懒取，模型未导入 = null，调用方据此如实跳过）。
 * 结果保持 [OcrPageResult] 原形状（逐框 items + 取帧尺寸供贴图换算），不改数据语义。
 */
class OcrReader(
    private val engineProvider: () -> PpOcrEngine?,
) {
    /** 引擎在场性（框选 OCR 等通路据此判「模型未导入」并给日志）。 */
    fun engineReady(): Boolean = engineProvider() != null

    /** 看一张图读字。[skipTopOverride] 语义同引擎（选区图传 0，防选区顶文字被当状态栏伪框过滤）。 */
    fun recognize(bitmap: Bitmap, skipTopOverride: Int? = null): OcrPageResult? =
        engineProvider()?.recognize(bitmap, skipTopOverride)
}
