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
 * 转换总线：把独立模块拼起来的**编排者**（不拥有模块实现）。
 *
 * 逻辑（tag 驱动）：判断当前 tag → 查静态表得步骤列表 → 挨个执行（进度源跳过已完成）→ 收口。
 * 两条入口只差"tag 怎么来"和"收口"，中段共用。
 */
class ConversionBus(
    private val executor: ConversionExecutor,
    private val progress: ConversionProgress,
) {
    /**
     * 跑转换。
     * @param tag 当前 tag（由入口模块判断好）
     * @param onStep 每步回调（UI 进度/日志用）
     * @return 实际执行的步骤数（跳过的不算）
     */
    suspend fun run(
        tag: ConversionTag,
        context: ConversionContext = ConversionContext(),
        onStep: (ConversionStepId) -> Unit = {},
    ): Int {
        val steps = TagStepMapping.stepsFrom(tag)
        android.util.Log.i("ConversionBus", "run tag=${tag.versionName} steps=${steps.size} (progress跳过不计入executed)")
        var executed = 0
        for (step in steps) {
            if (progress.isDone(step)) continue // 中断续传：已完成步跳过
            executor.execute(step, context)     // 失败外抛，由上层统一处置
            progress.markDone(step)
            onStep(step)
            executed++
        }
        return executed
    }
}
