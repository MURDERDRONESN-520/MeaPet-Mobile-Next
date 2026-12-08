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
 * 单一进度源（独立模块）：记已完成步，供中断续传。
 *
 * 替代散落的各库 `meta.migrated` / 自建 `MEMORY_TO_DIARY_MIGRATED` 标记。
 * 实现由装配层给（DataStore / 文件）；总线只依赖接口。
 */
interface ConversionProgress {
    suspend fun isDone(step: ConversionStepId): Boolean
    suspend fun markDone(step: ConversionStepId)
    /** 清掉进度（如导入新包后重跑）。 */
    suspend fun clear()

    /** 重置单步进度（导入路径：让 MEMORY_TO_DIARY 对新包重新执行）。 */
    suspend fun resetStep(step: ConversionStepId)
}
