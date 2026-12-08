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
 * 判断当前 tag 的模块（独立可测）。两条入口各给线索，输出 [ConversionTag]。
 *
 * - 覆盖升级：last_seen_version_code（versionCode）
 * - 导入：manifest 的 appVersion + 类别集合 + schema（源签名）
 *
 * 表外形态返回 null（不猜、不静默降级）。
 */
object TagResolver {

    /** 覆盖升级入口：versionCode → tag。 */
    fun fromVersionCode(code: Int): ConversionTag? = ConversionTag.fromVersionCode(code)

    /**
     * 导入入口：manifest 源签名 → tag。
     *
     * 源签名（实证，见 BackupContentMapper）：
     * - llz 1.9.0：appVersion 以 "1.9.0" 开头且含 compaction → 按 1.8.0 形状处理（dv1）
     * - 我方 1.8.0：appVersion 空 + chat/memory schema=1 → V1_8_0
     * - 我方 1.8.1+：appVersion 空 + schema=2 → V1_8_1（信封，后续 schema 步会补）
     */
    fun fromImportSignature(
        appVersion: String,
        categoryNames: Set<String>,
        schemas: Map<String, Int>,
    ): ConversionTag? {
        if (appVersion.startsWith("1.9.0") && "compaction" in categoryNames) {
            return ConversionTag.V1_8_0 // llz 1.9.0 按我方 1.8.0 形状（dv1）走转换
        }
        if (appVersion.isNotBlank()) {
            return ConversionTag.fromAppVersion(appVersion)
        }
        return when {
            schemas["chat"] == 1 || schemas["memory"] == 1 -> ConversionTag.V1_8_0
            schemas["chat"] == 2 || schemas["memory"] == 2 -> ConversionTag.V1_8_1
            else -> null // 认不得，不猜
        }
    }
}
