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

package com.meapet.mobile.search

import com.meapet.mobile.chat.tools.Tool
import com.meapet.mobile.chat.tools.ToolRegistry

/**
 * 一次会话的联网工具集（外壳）。
 *
 * 形状照 llz：真正的 web_search/web_fetch 实现在 [WebTools.kt]，provider 在 WebProvider*，
 * 这里只把 [WebToolFactory] 造出的两个工具收成 [ToolRegistry] 供 ChatService 下发与执行。
 */
class WebToolSet(tools: List<Tool>) {
    val registry: ToolRegistry = ToolRegistry(tools)
}
