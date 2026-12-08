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
    /** 当前开发版（未发布，versionCode 沿用 20 的开发态）。 */
    CURRENT("dev", 20),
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
