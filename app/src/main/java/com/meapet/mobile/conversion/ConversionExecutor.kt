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

package com.meapet.mobile.conversion

/**
 * 执行层契约（独立模块）：按步骤 ID 执行一步。
 *
 * 实现由现有执行器适配而来（LegacyMigration 扩展后 / DataConversion.forward /
 * Room Migration 观测 / MemoryToDiaryMigration / AtRestMigrator…），总线不重写执行逻辑。
 */
fun interface ConversionExecutor {
    /**
     * 执行一步。@return true=成功；false=本步不适用/已跳过（如库已迁移过）。
     * @throws Exception 执行失败，由总线的失败口径统一处置。
     */
    suspend fun execute(step: ConversionStepId, context: ConversionContext): Boolean
}

/**
 * 转换执行的上下文（导入路径要用：带包内文本；覆盖升级路径为空）。
 */
data class ConversionContext(
    /** 导入包里的旧记忆文本（MEMORY_TO_DIARY 步用）；null = 从本机记忆库读。 */
    val importedMemoryText: String? = null,
)
