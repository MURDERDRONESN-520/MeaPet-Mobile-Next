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

package com.meapet.mobile.live2d

/** Ayagami Rust 桥（live2d-ayagmi-migration）：moc3 加载 + motion3 求值 + wgpu 离屏渲染。 */
object AyagamiBridge {
    init {
        System.loadLibrary("ayagami_android")
    }

    /** 冒烟测试：返回 "OK: adapter=... backend=..." 或 "FAIL: ..."。 */
    external fun smokeTest(): String

    /** 加载模型。moc3 与贴图字节（PNG/JPEG）。返回 "OK: artmeshes=N textures=M"。 */
    external fun loadModel(moc3: ByteArray, textures: Array<ByteArray>): String

    /** 加载 motion3 JSON 的 Curves。返回 "OK: curves=N"。 */
    external fun loadMotion(json: String): String

    /** 外部参数覆盖（点击/拖拽），返回是否成功。 */
    external fun setParam(id: String, value: Float): Boolean

    /**
     * 视线连带（对齐 SDK Live2dModel.applyDragLook）：
     * 眼珠 X/Y + 头部角度 X/Y 协同——拖动时头随视线转，不只瞳孔动。
     * factor 取自 SDK 原实现：AngleX=dx*30、AngleY=dy*15、EyeBallX=dx、EyeBallY=-dy。
     */
    fun setLook(dx: Float, dy: Float) {
        val x = dx.coerceIn(-1f, 1f)
        val y = dy.coerceIn(-1f, 1f)
        setParam("ParamEyeBallX", x)
        setParam("ParamEyeBallY", -y)
        setParam("ParamAngleX", x * 30f)
        setParam("ParamAngleY", y * 15f)
    }

    /** 渲染一帧：按 timeSec 求值 motion 曲线 → pose → 离屏渲染 → RGBA 像素（width*height*4）。 */
    external fun renderFrame(timeSec: Float, width: Int, height: Int): ByteArray

    fun isLoaded(): Boolean = runCatching { smokeTest().startsWith("OK:") }.getOrDefault(false)
}
