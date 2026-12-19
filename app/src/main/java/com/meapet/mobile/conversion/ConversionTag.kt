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
 * 对外版本 tag（转换总线的"判断当前 tag"结果）。
 *
 * 静态硬编码：从各 tag 的源码实证提取（versionCode / 数据形态 / 导出包结构），
 * 不运行时推断——表的真值来自代码本身。
 */
enum class ConversionTag(
    val versionName: String,
    val versionCode: Int,
    /** 导出包是否带 appVersion 字段（我方旧包无；llz 1.9.0 有）。 */
    val hasAppVersion: Boolean = false,
) {
    V1_7_2("1.7.2", 13),
    V1_8_0("1.8.0", 15),
    V1_8_1("1.8.1", 18),
    V1_8_2("1.8.2", 19),
    V1_8_3("1.8.3", 20),
    // 2026-12-14 补登记三条已发布版本，versionCode 取各 tag 的 build.gradle.kts 实证。
    // 补登记前它们反查为 null（按「表外不猜」），实测对既有数据**没有损害**：
    // 表上真正会动数据的只有 TTS 三步与 MEMORY_TO_DIARY，而那两件事在这三版各自的升级里已经做完
    // （记忆系统废止发生在 1.8.4；TTS 旧残留清理发生在 1.8.0）；Room schema 6→7→10 由 Room
    // 自己在开库时按 addMigrations 迁移，不经过总线。补登记的实际作用是让 DLC_SWITCH_RENAME
    // 这条新步能被这三版用户触发——新步要接线，不是补既有漏洞。
    V1_8_4("1.8.4", 21),
    V1_9_0("1.9.0", 22),
    V1_10_0("1.10.0", 23),
    /** 当前开发版（未发布）。 */
    CURRENT("dev", 23),
    ;

    companion object {
        /**
         * versionCode → 历史 tag。精确匹配；无匹配返回 null（表外版本，按"不猜"拒绝）。
         * [CURRENT] 是目标态标识、不是历史 tag，不参与反查——否则 versionCode=20
         * 会先命中 V1_8_3，导致已升级用户重跑迁移。
         */
        fun fromVersionCode(code: Int): ConversionTag? =
            entries.firstOrNull { it != CURRENT && it.versionCode == code }

        /** 导出包的 appVersion 字符串 → tag（如 "1.8.0"/"1.9.0-xxx"）。 */
        fun fromAppVersion(appVersion: String): ConversionTag? {
            if (appVersion.isBlank()) return null
            val prefix = appVersion.removePrefix("v").removePrefix("V").takeWhile { it.isDigit() || it == '.' }
            return entries.firstOrNull { it.versionName == prefix.trimEnd('.') }
        }
    }
}
