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

/** 这张图从哪来——决定用哪条判定链（人裁 2026-12-19：真值源按当前模型能力判）。 */
enum class VisionSource {
    /** 识屏：前台整屏帧（受「启用识图」伞闸与熔断管辖）。 */
    SCREEN,

    /** 聊天主动附件：用户选的图（不受识屏伞闸管辖，沿用目录「未知不拦」语义）。 */
    ATTACHMENT,
}

/**
 * 统一判定结果：**单值、互斥**——底层只走一个（人裁 2026-12-19「画面通道二选一」：
 * UI 层做勾选联动，决策层这里天然不并行、不二选）。
 */
enum class VisionDecision {
    /** 本地整套：端侧读文字 +（就绪时）本地 VLM 看画面；附件图在本地 VLM 在场时也能进。 */
    LOCAL,

    /** 当前聊天模型直接看整屏图（识屏链的判据是探测结论，附件链的判据是目录声明）。 */
    CLOUD_UNIMODAL,

    /** 专用云端识图模型先出描述，再交主模型。 */
    CLOUD_TWO_MODEL,

    /** 只有 OCR 可用这一档（OCR 走文字通道；现无消费者产出此档，为 OCR 独立入口预留）。 */
    OCR_ONLY,

    /** 这台机器、这个模型看不了这张图。 */
    CLOSED,
}
