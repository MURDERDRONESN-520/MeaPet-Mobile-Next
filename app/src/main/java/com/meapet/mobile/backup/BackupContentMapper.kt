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

package com.meapet.mobile.backup

import com.meapet.mobile.dataconv.DataConversion
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put

/**
 * 备份包内容映射表（llz-backup-import-compat）。
 *
 * 把各来源版本的条目文本转成"我方 applier 认识的规范化 JSON"（中间态），
 * 再交 [BackupApplier] 回灌——回灌侧零改动。这是横向的"跨来源适配"轴，
 * 与纵向的 [DataConversion] 升级链（我方内部 v1→v2）正交，映射规则可复用升级链原语。
 *
 * ## 源签名
 * 由 manifest 的 `appVersion` + 类别集合 + 条目 schema 共同判定来源：
 * - llz 1.9.0：appVersion 以 `1.9.0` 开头，类别含 `compaction`，chat/memory schema=1
 * - 我方 1.8.0：无 appVersion，类别 5 类（无 knowledge/avatar/credentials），chat/memory schema=1
 * - 我方 1.8.1-beta.1 / 1.8.1：无 appVersion，类别 8 类，chat/memory schema=2
 * - 我方当前包：v2 信封，直通（无需映射）
 *
 * 设计口径：签名判定只用于"是否需要映射 + 用哪条规则"，不做精确版本号匹配——
 * 未知来源一律按原生形状处理（由现有严格校验兜底），不猜、不静默降级。
 */
object BackupContentMapper {

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = false
    }

    /** 源格式签名。 */
    enum class Source {
        /** 我方当前格式（v2 信封），直通。 */
        NATIVE,
        /** llz 1.9.0：包装对象 + api_key 在 settings。 */
        LLZ_1_9_0,
        /** 我方 1.8.x 旧格式（裸数组），升级链可处理。 */
        LEGACY_NATIVE,
    }

    /** 从 manifest 判定来源。 */
    fun detect(manifest: BackupManifest): Source {
        val names = manifest.entries.map { it.name }.toSet()
        val schema = manifest.entries.associate { it.name to it.schema }
        return when {
            // llz 1.9.0：appVersion 明确 + compaction 类（我方从未有）
            manifest.appVersion.startsWith("1.9.0") && "compaction" in names -> Source.LLZ_1_9_0
            // 我方旧格式：无 appVersion，chat/memory schema=1（裸数组，走升级链）
            manifest.appVersion.isEmpty() && (schema["chat"] == 1 || schema["memory"] == 1) -> Source.LEGACY_NATIVE
            else -> Source.NATIVE
        }
    }

    /**
     * 映射一条文本条目到目标类别的规范化 JSON。
     *
     * @return 规范化 JSON 字符串；返回 null 表示该类无需映射（直通）。
     * @throws BackupImportException 内容形状认不得（不猜、不静默）
     */
    fun map(
        source: Source,
        category: BackupCategory,
        raw: String,
    ): String? = when (source) {
        Source.NATIVE -> null // 当前格式直通
        Source.LEGACY_NATIVE -> mapLegacyNative(category, raw)
        Source.LLZ_1_9_0 -> mapLlz(category, raw)
    }

    // ── 我方 1.8.x 旧格式（裸数组）────────────────────────────
    // 升级链由各 store 自己的 parseSnapshot/decode 处理（DataConversion.forward）；
    // 这里直通，让现有升级链接手——映射层只负责 llz 那种"升级链认不得"的形状。
    private fun mapLegacyNative(category: BackupCategory, raw: String): String? = null

    // ── llz 1.9.0 ────────────────────────────────────────────
    private fun mapLlz(category: BackupCategory, raw: String): String? {
        val element = json.parseToJsonElement(raw)
        return when (category) {
            BackupCategory.SETTINGS -> mapLlzSettings(element)
            BackupCategory.CHAT -> mapLlzChat(element)
            BackupCategory.MEMORY -> mapLlzMemory(element)
            else -> null // credentials/knowledge/wallpaper/pet_form/avatar：llz 包不出现或直通
        }
    }

    /**
     * llz settings → 我方白名单 JsonObject；提取 `api_key` 到凭证类。
     *
     * 返回 Pair(settingsJson, credentialsJson?) 的封装由调用方处理——这里只产出 settings 部分，
     * api_key 由 [llzCredentials] 单独产出，避免一个函数返回两类内容。
     */
    private fun mapLlzSettings(element: JsonElement): String {
        val obj = element as? JsonObject ?: throw BackupImportException("llz 设置条目形状不对")
        val values = obj["values"] as? JsonObject ?: throw BackupImportException("llz 设置缺少 values")
        // 只保留我方白名单键，api_key 由 llzCredentials 提取（不放设置包，否则 decodeTo 整包拒）
        val out = buildJsonObject {
            for ((k, v) in values) {
                if (k == "api_key") continue
                put(k, v)
            }
        }
        return json.encodeToString(JsonObject.serializer(), out)
    }

    /**
     * llz settings 里的 api_key **明文**；无 key 返回 null。
     * 注意：不是规范化 JSON——本仓 api_key 存储侧是加密态（getApiKey 解密读），
     * 必须由 AppBackupApplier.applyLlzApiKey 走 setApiKey 按当前加密态落盘，
     * 直接写明文会被当密文解失败导致 Key 丢失（2026-11-27 真机 bug）。
     */
    fun extractLlzApiKey(raw: String): String? {
        val element = json.parseToJsonElement(raw)
        val obj = element as? JsonObject ?: return null
        val values = obj["values"] as? JsonObject ?: return null
        return (values["api_key"] as? JsonPrimitive)?.content?.takeIf { it.isNotBlank() }
    }

    /** llz chat `{"messages":[...]}` → 裸数组（我方 v1 形状，走升级链到 v2 信封）。 */
    private fun mapLlzChat(element: JsonElement): String {
        val obj = element as? JsonObject ?: throw BackupImportException("llz 会话条目形状不对")
        val messages = obj["messages"] as? JsonArray ?: throw BackupImportException("llz 会话缺少 messages")
        return json.encodeToString(JsonArray.serializer(), messages)
    }

    /** llz memory `{"items":[...],"exchangeCount":N}` → 裸数组（我方 v1 形状）。 */
    private fun mapLlzMemory(element: JsonElement): String {
        val obj = element as? JsonObject ?: throw BackupImportException("llz 记忆条目形状不对")
        val items = obj["items"] as? JsonArray ?: throw BackupImportException("llz 记忆缺少 items")
        return json.encodeToString(JsonArray.serializer(), items)
    }
}
