package com.meapet.mobile.backup

import com.meapet.mobile.R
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
)

class ManifestRejectException(message: String) : IllegalArgumentException(message)

object BackupFormat {

    const val SUPPORTED_FORMAT = 1

    val SUPPORTED_SCHEMA: Map<String, Int> = mapOf(
        "settings" to 1,
        "memory" to 1,
        "chat" to 1,
        "wallpaper" to 1,
        "pet_form" to 1,
        "avatar" to 1,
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

    fun entrySupported(entry: ManifestEntry): Boolean =
        SUPPORTED_SCHEMA[entry.name] == entry.schema
}

enum class BackupCategory(val entryName: String) {
    SETTINGS("settings"),
    MEMORY("memory"),
    CHAT("chat"),
    WALLPAPER("wallpaper"),

    /** 导入的形象（Live2D 包 / 静态立绘）。一个条目装整个 `filesDir/pet` 的内嵌 bundle。 */
    PET_FORM("pet_form"),

    /** 助手头像的图片成品（裁好的正方形 PNG）。人 2026-11-06 裁「头像进备份」。 */
    AVATAR("avatar"),
    ;

    companion object {
        fun fromEntryName(name: String): BackupCategory? =
            values().firstOrNull { it.entryName == name }

        /** 包内路径 → 类别（壁纸路径带磁盘现名，按前缀归）。 */
        fun fromPath(path: String): BackupCategory? =
            values().firstOrNull { path == "files/${it.entryName}" || path.startsWith("files/${it.entryName}/") }
    }
}
