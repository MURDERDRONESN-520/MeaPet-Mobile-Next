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

package com.meapet.mobile.screen.dlc

/**
 * 小工具能力目录（toolbox-dlc-pack）。
 *
 * 声明包里写的是能力 id 字符串，app 只认这里登记过的 id——未知 id 静默忽略，
 * 避免包声明任意内容就把入口注册进菜单。label/icon/点击回调由消费方悬浮菜单按 id 解析，
 * 本目录只负责"这个 id 是否已知"。
 */
object ToolboxCapabilities {
    /** OCR 识别并复制（fa-ocr-copy；小工具合集第一项）。 */
    const val OCR_COPY = "toolbox:ocr-copy"

    /** OCR 识别并朗读（fa-read-aloud 步骤2；框选文字→TTS 朗读）。 */
    const val OCR_READ_ALOUD = "toolbox:ocr-read-aloud"

    /** 整屏翻译（fa-screen-translate；截图取文→端侧翻译→贴图回原位）。 */
    const val SCREEN_TRANSLATE = "toolbox:screen-translate"

    /** 清空翻译贴图（fa-screen-translate 配套；清掉当前屏幕上的译文贴图）。 */
    const val CLEAR_TRANSLATION = "toolbox:clear-translation"

    /** FPS 读数（fps-overlay-dlc；点击 toggle 一个可拖曳的品红数字悬浮窗）。 */
    const val FPS_OVERLAY = "toolbox:fps-overlay"

    /** 已知 id 集合；新增能力在此登记，声明包里的其他 id 一律忽略。 */
    val KNOWN: Set<String> = setOf(
        OCR_COPY, OCR_READ_ALOUD, SCREEN_TRANSLATE, CLEAR_TRANSLATION, FPS_OVERLAY,
    )

    /** 过滤出已知 id（去重、去空白）。 */
    fun filterKnown(ids: List<String>): List<String> =
        ids.distinct().filter { it in KNOWN }

    /** 能力 id → 菜单展示名 string res（菜单侧解析，不塞进 CapabilityRegistry）。 */
    fun labelResOf(id: String): Int? = when (id) {
        OCR_COPY -> com.meapet.mobile.R.string.toolbox_ocr_copy
        OCR_READ_ALOUD -> com.meapet.mobile.R.string.toolbox_ocr_read_aloud
        SCREEN_TRANSLATE -> com.meapet.mobile.R.string.toolbox_screen_translate
        CLEAR_TRANSLATION -> com.meapet.mobile.R.string.toolbox_clear_translation
        FPS_OVERLAY -> com.meapet.mobile.R.string.toolbox_fps_overlay
        else -> null
    }
}
