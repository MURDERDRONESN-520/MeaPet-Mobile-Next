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
 * 「画面通道二选一」的 UI 联动 helper（人 2026-11-06 裁：开云端任一档即自动关本地，反之亦然；
 * 两枝不能同时选中）。四态路由本体已迁 [com.meapet.mobile.vision.VisionRouter]
 * （unified-vision-module 阶段 3）——这里只剩设置页勾选联动与本地识图闸，按裁定留设置层、不进路由。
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
 * （见 `localVisionAfterCloudOn`），旧状态就此收拢。优先级与 [com.meapet.mobile.vision.VisionRouter] 一致：云端赢。
 */
fun visionBranchLocks(cloudPicked: Boolean, localPicked: Boolean): Pair<Boolean, Boolean> =
    (localPicked && !cloudPicked) to cloudPicked
