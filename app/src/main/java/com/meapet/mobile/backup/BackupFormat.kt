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

import com.meapet.mobile.R
import com.meapet.mobile.dataconv.DataFormatRegistry
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * 导出包 `manifest.json` 的两级整数版本协议（设计裁定见父案 app-data-export）。
 *
 * 零迁移口径：`format` 与逐条目 `schema` 都是"等于支持值才放行"——过旧、过新、
 * 未知类名一律拒，不做任何兼容读。曾候选的逐条目 sha256 已剪除（zip 口令本身
 * 完整性校验 + 解密失败即拒已覆盖该威胁面），仅留 `bytes` 供 UI 展示与合理性检查。
 */
@Serializable
data class ManifestEntry(
    val name: String,
    val schema: Int,
    val bytes: Long,
    /** 条目在包内的实际路径；壁纸=磁盘现名入包（人工裁决 2026-10-20 02:5x「带原文件名」→「磁盘现名」），其余类固定。 */
    val path: String,
)

@Serializable
data class BackupManifest(
    val format: Int,
    val createdAt: String,
    val entries: List<ManifestEntry>,
    /**
     * 导出方版本（llz 1.9.0 的包带此字段，形如 `1.9.0-468caef8c`）。
     * 我方旧包无此字段——默认空；映射表用它作源签名之一。不参与导出写侧（我方导出不带）。
     */
    val appVersion: String = "",
)

class ManifestRejectException(message: String) : IllegalArgumentException(message)

object BackupFormat {

    const val SUPPORTED_FORMAT = 1

    /**
     * 数据类条目的 schema 与数据自身的 `dataVersion` 同源（[com.meapet.mobile.dataconv.DataFormatRegistry]）——
     * manifest 的逐条目版本戳不再各自记一份。文件类条目（壁纸/形象/头像）没有格式演进，恒 1。
     */
    val SUPPORTED_SCHEMA: Map<String, Int> = mapOf(
        "settings" to 1,
        // 凭证条目恒 1（纯三格字符串，无格式演进；与 settings 同形但独立成类）
        "credentials" to 1,
        "memory" to DataFormatRegistry.MEMORY,
        "knowledge" to DataFormatRegistry.KNOWLEDGE,
        "notes" to DataFormatRegistry.NOTES,
        // 会话 2 = 带 `dataVersion` 的信封（见 ConversationFormat）。
        // 写侧只写 2；读侧 1 仍然收——但收的方式不是"兼容读分支"，而是把条目交给
        // ConversationFormat 的**单向升级链**，链自己会把它升到 2。
        "chat" to DataFormatRegistry.CHAT,
        "wallpaper" to 1,
        "pet_form" to 1,
        "avatar" to 1,
        // 聊天附件（attachment-input）：文件类条目，与 pet_form 同形（内嵌 bundle），恒 1。
        "attachments" to 1,
        // 曲库（music-player，人裁 2026-12-23：导入的曲目不能从官方重新获取，进备份包）：
        // 文件类条目，与 attachments 同形（内嵌 bundle：曲目本体 + 元数据 JSON），恒 1。
        "music" to 1,
        // 本地状态（搜索历史 + 清除锚点）：JSON 单条目，首版 schema 1
        "local_state" to 1,
    )

    /**
     * 允许导入的**旧** schema。列在这里而不是散写进各导入器，是为了让"哪些历史版本还收"
     * 一眼可见、且拒绝过新版本的行为保持默认。memory=1 是 1.8.0 出端时的裸数组形状（野外包
     * 真实存在）；knowledge=1 是 1.8.1 开发周期内导出的裸数组（未发布版本之间的包）。
     */
    private val LEGACY_ACCEPTED: Map<String, Set<Int>> = mapOf(
        "chat" to setOf(1),
        "memory" to setOf(1),
        "knowledge" to setOf(1),
    )

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        prettyPrint = false
    }

    fun encode(manifest: BackupManifest): String = json.encodeToString(BackupManifest.serializer(), manifest)

    /** 解析并校验 `format`；条目级不在此判（未知/过新条目由调用方按 [entrySupported] 逐类拒绝）。 */
    fun decode(manifestJson: String, resolveText: (res: Int, args: Array<out Any?>) -> String): BackupManifest {
        val manifest = try {
            json.decodeFromString(BackupManifest.serializer(), manifestJson)
        } catch (t: Throwable) {
            throw ManifestRejectException(resolveText(R.string.backup_format_manifest_unparsable_fmt, arrayOf(t.javaClass.simpleName)))
        }
        if (manifest.format != SUPPORTED_FORMAT) {
            throw ManifestRejectException(resolveText(R.string.backup_format_unsupported_fmt, arrayOf(manifest.format)))
        }
        return manifest
    }

    /**
     * 条目级是否可导入。**只允许"旧"，不允许"新"**：
     * 低于当前版本但在 [LEGACY_ACCEPTED] 里的收（导入后由该类别自己的单向升级链升上去）；
     * 高于当前版本的一律拒——旧应用读新数据只能靠猜，而猜错的代价是静默丢字段。
     */
    fun entrySupported(entry: ManifestEntry): Boolean {
        val current = SUPPORTED_SCHEMA[entry.name] ?: return false
        if (entry.schema == current) return true
        return entry.schema < current && entry.name in LEGACY_ACCEPTED
    }
}

enum class BackupCategory(val entryName: String) {
    SETTINGS("settings"),

    /**
     * 凭证 Key（人裁 2026-11-25：所有 Key 单列一个集合，与设置、记忆平级）。
     * 存主 LLM `api_key` 与联网搜索双 key——用户填的凭证，官方拿不到，换机必须跟走；
     * 从「设置」类别里独立出来，让用户在导出时能单独看到、单独勾选。
     */
    CREDENTIALS("credentials"),
    MEMORY("memory"),

    /**
     * 知识库（RAG 条目）。出处 D29 的 `private` 语义（导出默认排除、列明、可显式勾选包含）
     * 是**条目级**的：类别级一把抓分不出 private，而那里需要包外清单 + 逐条勾选 UI，
     * 两样都还没落。当前导出走**原文透传**（与聊天/记忆同口径），`private` 字段暂不参与导出过滤——
     * 本库现行唯一入库通道（日记，人裁 B）落库条目 `private` 恒为出厂默认 false，
     * 所以透传不会把被标记的条目带出去；待 `private` 有写入路径时这一刀必须补，详见 working 文档待裁项。
     */
    KNOWLEDGE("knowledge"),
    /** 记事本（notes-todo）。 */
    NOTES("notes"),
    CHAT("chat"),
    WALLPAPER("wallpaper"),

    /** 导入的形象（Live2D 包 / 静态立绘）。一个条目装整个 `filesDir/pet` 的内嵌 bundle。 */
    PET_FORM("pet_form"),

    /** 助手头像的图片成品（裁好的正方形 PNG）。人 2026-11-06 裁「头像进备份」。 */
    AVATAR("avatar"),

    /**
     * 聊天附件落盘文件（attachment-input）。人 2026-12-03 裁「随备份走」：
     * 整个 `filesDir/chat_attachments` 打成一个内嵌 bundle（PET_FORM 先例），
     * 换机后带附件的消息可回看，不变 `[附件缺失]` 占位。
     */
    ATTACHMENTS("attachments"),

    /**
     * 曲库（music-player）。人裁 2026-12-23 乙档 1：SAF 导入的曲目本体是用户产生、
     * 官方拿不到的数据，按 2026-11-25 判据进备份包。整个 `filesDir/music` 打成一个
     * 内嵌 bundle（ATTACHMENTS 先例）——曲目本体与那份元数据 JSON 同目录同包。
     */
    MUSIC("music"),

    /**
     * 本地状态（2026-12-07 严格口径）：日记搜索历史 + 知识库清除锚点。
     * 两者都是用户产生、官方拿不到的数据，此前散在独立 SharedPreferences / 文件里不入包，
     * 换机即丢；现打包成一个 JSON 条目 `files/local_state` 随备份走。
     */
    LOCAL_STATE("local_state"),
    ;

    companion object {
        fun fromEntryName(name: String): BackupCategory? =
            values().firstOrNull { it.entryName == name }

        /** 包内路径 → 类别（壁纸路径带磁盘现名，按前缀归）。 */
        fun fromPath(path: String): BackupCategory? =
            values().firstOrNull { path == "files/${it.entryName}" || path.startsWith("files/${it.entryName}/") }

        /**
         * 是否"已知的、本版本不登记但可安全忽略"的外部类别路径。
         *
         * 只认 llz 1.9.0 的 `files/compaction`（我方无压缩状态存储）——显式登记，
         * **不做通用"未知即忽略"**：否则篡改包里的 `files/unknown` 也会蒙混过关，
         * 安全边界下降。其余未知路径一律整包拒（既有口径）。
         */
        fun isIgnorableExternalPath(path: String): Boolean =
            path == "files/compaction"
    }
}
