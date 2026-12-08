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

/** PromptAssembler 默认实现：人设 + 工具 hint + 记忆段装配（声明 → 装配）。 */
class DefaultPromptAssembler : PromptAssembler {
    override fun assemble(base: String, toolHint: String?, memory: String?): String = buildString {
        append(base)
        toolHint?.takeIf { it.isNotBlank() }?.let { append("\n\n").append(it) }
        memory?.takeIf { it.isNotBlank() }?.let { append("\n\n").append(it) }
    }

    /**
     * systemUpdates：对比上次已提交的 system，返回需追加的段落。
     * 当前实现：首次返回完整 prompt，后续无新增段落（无增量更新场景）。
     */
    override fun systemUpdates(base: String, previous: String?): List<String> =
        if (previous == null) listOf(base) else emptyList()
}
