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

    /**
     * 加载 physics3.json 配置（衣服 / 头发 / 裙摆摆动的唯一来源）。返回 "OK: settings=N"。
     *
     * 物理每帧在 JNI 侧 `update(dt)`，输出直接覆盖同名参数，因此必须在 [loadModel] 成功之后调用。
     */
    external fun loadPhysics(json: String): String

    /** 外部参数覆盖（点击/拖拽），返回是否成功。 */
    external fun setParam(id: String, value: Float): Boolean

    /**
     * 加载一条表情定义（exp3.json 文本）。返回 "OK: params=N" 或 "FAIL: ..."。
     * 需在 [loadModel] 之后调用（JNI 实例随模型存在）；单条解析失败按名字跳过即可。
     */
    external fun loadExpression(name: String, json: String): String

    /** 清空已加载的表情定义与正在执行的表情层（换模型后重新扫描前调用）。 */
    external fun clearExpressions()

    /**
     * 触发表情：淡入 → 保持 3 秒 → 自动淡出；期间再触发会把当前表情转入淡出、淡入新表情。
     * 未知名字（或模型未就绪）返回 false，不影响正在执行的表情。
     */
    external fun setExpression(name: String): Boolean

    /**
     * 视线连带（对齐 SDK Live2dModel.applyDragLook）：眼珠 X/Y + 头部角度 X/Y 协同
     * —— 拖动时头随视线转，不只瞳孔动。factor 取自 SDK 原实现：AngleX=dx*30、AngleY=dy*15。
     *
     * **方向口径**：调用方传入的 y 已按屏幕坐标翻转过（向上为正）；Live2D 的
     * `ParamEyeBallY` 与 `ParamAngleY` 都是「正 = 向上」，两者必须同号。旧实现给眼珠取了
     * 负号（`-y`），于是往上拖时眼珠向下、头向上，跟随方向自相矛盾——这是「跟手但别扭」
     * 的来源之一。
     *
     * @return 四个参数是否全部被接受；模型缺某个参数时为 false（由调用方记一次日志）
     */
    fun setLook(dx: Float, dy: Float): Boolean {
        val x = dx.coerceIn(-1f, 1f)
        val y = dy.coerceIn(-1f, 1f)
        val accepted = booleanArrayOf(
            setParam("ParamEyeBallX", x),
            setParam("ParamEyeBallY", y),
            setParam("ParamAngleX", x * 30f),
            setParam("ParamAngleY", y * 15f),
        )
        return accepted.all { it }
    }

    /**
     * 渲染一帧：按 timeSec 求值 motion 曲线 → pose → 离屏渲染（持久资源、同步回读）。
     *
     * perf: frame-pipeline——像素直写常驻的 [out]（width*height*4），JNI 侧不再
     * 每帧新分配字节数组；离屏纹理与 staging 常驻、渲染+拷贝合并一次 submit。
     *
     * @return 本帧是否成功；成功时 [out] 为最新一帧像素（每帧必新，无旧帧残留）
     */
    external fun renderFrame(timeSec: Float, width: Int, height: Int, out: ByteArray): Boolean

    fun isLoaded(): Boolean = runCatching { smokeTest().startsWith("OK:") }.getOrDefault(false)
}
