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

package com.meapet.mobile.screen

/**
 * 识屏走哪条通道（片 6′ 四态路由）。判断依据是**配置事实**，不是「探测一次的能力事实」——
 * 探测只在支内决定「这次云端到底可不可用」，判不过就明说再退，不改路由档位。
 */
enum class ScreenRoute {
    /** 没启用识图 ⇒ 仍走读/不读闸之后的老路径，但**不**整屏直发。 */
    OFF,

    /** ①启用识图＋聊天模型支持识图 ⇒ 多模态单模型支：整屏直发主模型。 */
    CLOUD_UNIMODAL,

    /** ②启用识图＋配置了云端识图模型 ⇒ 同构两模型支：识图模型出描述，再交主模型。 */
    CLOUD_TWO_MODEL,

    /** ③启用识图但 ①② 都没有（或已熔断）⇒ 本地分支整套。 */
    LOCAL,
}

/** 云端识图累计失败达到这个数就不再逐次试探云端，彻底转本地。 */
const val SCREEN_VISION_MAX_FAILURES = 3

/**
 * 四态路由。优先级即档位顺序：**没启用识图 > 熔断 > 单模型 > 两模型 > 本地**。
 *
 * - [visionEnabled] 为假 ⇒ [ScreenRoute.OFF]（不整屏直发；读不读屏仍由总开关/黑名单/熄屏闸决定）
 * - 累计失败 ≥ [SCREEN_VISION_MAX_FAILURES] ⇒ [ScreenRoute.LOCAL]（熔断，直到用户改配置清零）
 * - [chatVisionSupports] 为真 ⇒ [ScreenRoute.CLOUD_UNIMODAL]（①② 互斥，单模型优先）
 * - 勾了「用单独的识图模型」且 [visionModel] 非空白 ⇒ [ScreenRoute.CLOUD_TWO_MODEL]
 * - 否则 ⇒ [ScreenRoute.LOCAL]（启用了识图却没有可用云端档）
 */
/**
 * 端侧识图这一路这次跑不跑——**伞开关与它自己的开关都要开**（人 2026-11-06 裁「启用识图」
 * 是同时管云端与本地两路的伞开关）。模型在不在场由调用方先判，这里只判两格意愿。
 *
 * 少这一条与门会坏在：伞关了，只要用户以前开过端侧识图、又导入过模型，画面照样在本机被看。
 */
fun localVisionActive(visionEnabled: Boolean, localVisionEnabled: Boolean): Boolean =
    visionEnabled && localVisionEnabled

/**
 * DLC 化后的**生效判定**：本地识图这一路要「包装载 ∧ 伞开 ∧ 自己开」三者齐了才跑。
 *
 * 与门 [localVisionActive] 一个字没改——包装载是**加在旁边的第二道闸**，不是把它换掉
 * （人 2026-11-15 裁 DLC 时定的红线）。为什么闸要装在运行时而不只装在 UI 显示上：
 * 只在识屏页把两格藏起来、底下照跑，那就不是可选包，是把开关藏进了别的页。
 */
fun localVisionEffective(
    packLoaded: Boolean,
    visionEnabled: Boolean,
    localVisionEnabled: Boolean,
): Boolean = packLoaded && localVisionActive(visionEnabled, localVisionEnabled)

/** 同上，本地识字（OCR）这一路：包装载 ∧ 子开关开。 */
fun localOcrEffective(packLoaded: Boolean, ocrEnabled: Boolean): Boolean = packLoaded && ocrEnabled

/**
 * 包装载态在**用户从没拨过它**时的派生值：本地两格里任一本来就开着，就算已装载。
 *
 * 不这么处理会静默吃掉老用户的既有行为——他一升级，识字与看图都停了，
 * 还得自己去新页找回原来那个开关。真·默认关只对"两格都关着"的新状态成立。
 */
fun dlcLocalPackLoadedByDefault(ocrEnabled: Boolean, localVisionEnabled: Boolean): Boolean =
    ocrEnabled || localVisionEnabled

/**
 * 画面通道**二选一**（人 2026-11-06 裁）：开云端任一档，本地那一路自动关。
 * 只在"这次把云端打开"时改对方；关云端不该顺手把本地打开。
 */
fun localVisionAfterCloudOn(cloudOn: Boolean, localVision: Boolean): Boolean =
    if (cloudOn) false else localVision

/** 画面通道二选一：开本地，云端两档自动关；关本地不动云端（那是另一刀）。 */
fun cloudFlagsAfterLocalOn(localOn: Boolean, chatModel: Boolean, twoModel: Boolean): Pair<Boolean, Boolean> =
    if (localOn) false to false else chatModel to twoModel

/**
 * 画面通道两枝各自**该不该锁**（`true` = 锁住、变灰不可点）。返回 `云端锁 to 本地锁`。
 *
 * 方向故意不对称：本地枝"云端一开就锁"，云端枝只在"本地独占"时锁。因为两枝同时为真在
 * 改版前是合法状态（老配置、老备份恢复都可能带过来），双向都锁等于把设置页锁死——
 * 两枝一起灰、谁也点不动，用户只能去关伞开关。留云端一个活口：它一被操作就把本地自动关掉
 * （见 `localVisionAfterCloudOn`），旧状态就此收拢。优先级与 [resolveScreenRoute] 一致：云端赢。
 */
fun visionBranchLocks(cloudPicked: Boolean, localPicked: Boolean): Pair<Boolean, Boolean> =
    (localPicked && !cloudPicked) to cloudPicked

fun resolveScreenRoute(
    visionEnabled: Boolean,
    chatVisionSupports: Boolean,
    twoModelEnabled: Boolean,
    visionModel: String?,
    failureCount: Int,
): ScreenRoute {
    if (!visionEnabled) return ScreenRoute.OFF
    if (failureCount >= SCREEN_VISION_MAX_FAILURES) return ScreenRoute.LOCAL
    if (chatVisionSupports) return ScreenRoute.CLOUD_UNIMODAL
    // 只听勾选：输入框里留着的旧模型名不该把流程悄悄切到云端。
    if (twoModelEnabled && !visionModel.isNullOrBlank()) return ScreenRoute.CLOUD_TWO_MODEL
    return ScreenRoute.LOCAL
}
