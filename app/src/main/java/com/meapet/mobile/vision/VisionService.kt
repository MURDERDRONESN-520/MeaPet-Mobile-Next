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

package com.meapet.mobile.vision

/**
 * 统一识图门面（独立模块 `vision/` 的唯一入口）。
 *
 * - [decide]：「这台机器、这个模型，这张图由谁看」（[VisionRouter] 单值互斥档）；
 * - [localVlm]（阶段 5）：本地 VLM 描述器（看画面），本地引擎 `SmolVlmEngine` 的对外通道；
 * - [cloudTwoModel]（阶段 5）：云端两模型描述器（原 ChatService.describeImage 迁入）。
 *
 * 描述能力的调用方（识屏编排 / 聊天附件投影）只认这几个口子，不再直接持有引擎
 * （§6.3「依赖独立」）。§6.2 蓝图的 CloudUnimodalReader 档**不单设方法**：它的实现就是
 * [VisionEncoder] 直用（识屏云端支的取帧+编码在 controller 内，附件直发在 ChatService 投影内）——
 * 曾预留的 `imageForModel` 无消费者，收口审查（2026-12-20）剪除。
 * OCR（OcrReader 档）不走本门面：它是「读字」通道、结果形状不同
 * （逐框 OcrPageResult），由 `ScreenRecognitionController` 经 `OcrReader` 消费——
 * 在 `VisionRouter` 判定面上 OCR 的可见形状是 `OCR_ONLY`（走本地整套、不 gate 取帧），
 * 故门面只统一「看画面」两支。
 */
class VisionService(
    val capability: VisionCapability,
    private val router: VisionRouter,
    val failure: VisionFailure,
    /** 本地 VLM 描述器（engine/SmolVlmEngine 的 readers 包装）；未装配 = 本机看不了图。 */
    val localVlm: LocalImageDescriber? = null,
    /** 云端两模型描述器；未装配 = 两模型支不可用。 */
    val cloudTwoModel: com.meapet.mobile.vision.readers.CloudTwoModelReader? = null,
) {

    fun decide(source: VisionSource): VisionDecision = router.decide(source)
}
