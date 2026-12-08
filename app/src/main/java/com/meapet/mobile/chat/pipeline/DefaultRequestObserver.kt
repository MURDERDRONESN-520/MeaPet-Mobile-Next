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

package com.meapet.mobile.chat.pipeline

import android.util.Log

/**
 * RequestObserver 默认实现（RequestExecutor 小模块 4）。
 *
 * 职责单一：记录冻结快照 + attempt 结果 + 耗时（可观测 I）。
 * 不记 apiKey/messages 正文（安全）。attempt 落库（request_attempts 表）为后续步骤，
 * 当前先走日志 + 回调，便于独立验收。
 */
class DefaultRequestObserver(
    private val onAttemptRecorded: ((String, RequestOutcome, Long) -> Unit)? = null,
) : RequestObserver {
    override fun onFrozen(request: FrozenRequest) {
        // 只记路径 / 模型 / body 长度，不记 key 与正文
        Log.d(TAG, "frozen path=${request.path} model=${request.model} bodyLen=${request.body.length}")
    }

    override fun onAttempt(turnId: String, outcome: RequestOutcome, elapsedMs: Long) {
        Log.d(TAG, "attempt turn=$turnId outcome=${outcome::class.simpleName} elapsed=${elapsedMs}ms")
        onAttemptRecorded?.invoke(turnId, outcome, elapsedMs)
    }

    private companion object { const val TAG = "RequestObserver" }
}
