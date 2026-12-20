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

import com.meapet.mobile.settings.SettingsManager

/**
 * 统一失败/熔断（人裁 2026-12-19：共用一个计数）。
 *
 * 反证 R2 的既有语义如实保留：
 * - 计数管的是「云端识图这一路这次失败」——单模型支与两模型支本就共用
 *   （ChatService 注释明写），这里只是把记账入口收进模块；
 * - **取消不记账**：用户打断不算云端识图失败，由调用方决定要不要调本计数
 *   （Cancelled 支不调用即维持现行为）；
 * - 改配置清零（伞重开、探测改判、模型名改动、勾选切换）留在 SettingsManager 的 setter 里
 *   ——那是设置层联动，不归本模块（人裁「UI 层的联动」）。
 */
class VisionFailure(private val settingsManager: SettingsManager) {

    /** 记一次云端识图失败，返回累计值（达到 [VISION_MAX_FAILURES] 后路由转 LOCAL）。 */
    suspend fun recordCloudFailure(): Int = settingsManager.incrementScreenVisionFailCount()

    /** 云端识图成功：清零累计失败。 */
    suspend fun recordCloudSuccess() {
        settingsManager.resetScreenVisionFailCount()
    }
}
