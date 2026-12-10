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

package com.meapet.mobile.live2d

import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow

/** 触摸分区触发的消息事件流（原 [Live2dManager] 的 tapMessage 语义，SDK 移除后独立成格）。 */
object PetTapMessages {
    private val _tapMessage = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val tapMessageEvent = _tapMessage.asSharedFlow()

    /** 发送分区消息。可由任意线程调用。 */
    fun emit(text: String) {
        _tapMessage.tryEmit(text)
    }
}
