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

package com.meapet.mobile.screen.whitelist

import kotlinx.serialization.Serializable

/**
 * 比例 ROI（相对取帧位图，四值均在 0..1，left<right、top<bottom）。
 * 用作图像通道的裁剪框——只把这块像素送去 OCR，越界或退化时调用方回退整帧。
 */
@Serializable
data class RoiRect(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
)

/** 通道归类：这条白名单条目对「这一屏文字由什么渲染」的先验。 */
enum class ChannelClass {
    /** 系统字体 / 控件文本——常规印刷体，OCR 训练分布内。 */
    SYSTEM_FONT,

    /** 非系统字体（自绘 / 描边美术字）——字形匹配那一步本片未建，先留钩（no-op）。 */
    NON_SYSTEM_FONT,

    /** 未验证——不假设字体来源。 */
    UNVERIFIED,
}

/**
 * 白名单条目＝**预置物**（片 3）：随 APK 内置的一份「某个 App 的某种界面形态」特化配方。
 *
 * 定位（用户裁）：**有则更好、改版即退**——命中判据成立才谈场景提示词 / 比例 ROI；判据随对方改版漂移
 * 而失效时，条目健康度（[EntryHealth]）会自动把它退回灰带通用路径。白名单**不携带权限语义、不进读闸**：
 * 能不能读只由「总开关 + 黑名单 + 熄屏」决定，本表只在放行后改变**通道**。
 *
 * @param pkg 主键——前台包名。
 * @param formKey 子形态锚（同包多形态时区分，如 B 站评论区 / 方格封面流 / 横屏播放），null＝该包通用。
 * @param matchIds resource-id 判据·主（已剥 `包名:id/` 前缀，见 [WhitelistMatch.normalizeId]）。
 * @param matchDescPrefixes content-desc 前缀判据·副。
 * @param channelClass 通道归类先验。
 * @param roi 比例 ROI；null＝整帧（＝灰带行为）。
 * @param scenePrompt 给 LLM 补的那句场景说明（命中且有效时拼进消息）。
 * @param minHit 命中判据 ≥ 此节点数才算这屏「命中」（防单点误触）。
 */
@Serializable
data class WhitelistEntry(
    val pkg: String,
    val formKey: String? = null,
    val matchIds: Set<String> = emptySet(),
    val matchDescPrefixes: Set<String> = emptySet(),
    val channelClass: ChannelClass = ChannelClass.UNVERIFIED,
    val roi: RoiRect? = null,
    val scenePrompt: String? = null,
    val minHit: Int = 1,
) {
    /** 健康度计数的稳定键。 */
    val healthKey: String get() = if (formKey == null) pkg else "$pkg#$formKey"
}
