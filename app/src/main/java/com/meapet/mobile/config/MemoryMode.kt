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

package com.meapet.mobile.config

/**
 * 记事本模式（用户设置项，见 `SettingsManager.getMemoryMode`）。
 *
 * 记忆/记事本的存储始终保留；本枚举只决定模型如何**检索与写入**。三档各自有独立行为
 * （2026-11-25 必要性论证：llz 四档中 AUTO/TOOLS 代码行为完全相同、OFF 与现有布尔开关重复）：
 * - [AUTO]（默认）：优先用记忆工具；端点不支持 tools 时本会话自动降级为 [READONLY] 只读注入；
 * - [READONLY]：**只读笔记**——把关键词命中的已有条目注入上下文，不写入、不触发摘要；
 * - [OFF]：不注入、不提供工具（已存条目保留，本轮不写入不摘要）。
 *
 * 与 llz 1.9 的差异：llz 的 TEXT 档仍走文本围栏协议写入（1.8 行为）；本仓按人裁
 * （2026-11-25「记忆工具=记事本底座，READONLY=只读笔记」）让写入**只走工具**。
 */
enum class MemoryMode {
    AUTO, READONLY, OFF;

    /** 该模式是否允许发起工具调用请求。 */
    val usesTools: Boolean get() = this == AUTO

    /** 是否允许把关键词命中的条目注入上下文（OFF 不注入）。 */
    val injectsReadonly: Boolean get() = this != OFF

    companion object {
        val DEFAULT = AUTO

        /** 宽容解析：大小写不敏感，未知值退化 [DEFAULT]；兼容旧 TOOLS/TEXT 档名。 */
        fun parse(raw: String?): MemoryMode = when (raw?.trim()?.lowercase()) {
            "auto" -> AUTO
            "tools" -> AUTO // 旧四档 TOOLS 与 AUTO 行为相同，合并
            "text", "readonly" -> READONLY // 旧 TEXT 即只读
            "off" -> OFF
            else -> DEFAULT
        }

        /** 老用户布尔开关迁移：true → AUTO（保持工具优先），false → OFF。 */
        fun fromLegacyEnabled(enabled: Boolean): MemoryMode = if (enabled) AUTO else OFF
    }
}
