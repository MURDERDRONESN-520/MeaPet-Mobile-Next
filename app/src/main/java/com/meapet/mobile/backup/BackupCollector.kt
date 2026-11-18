package com.meapet.mobile.backup

import androidx.datastore.preferences.core.Preferences
import com.meapet.mobile.security.AtRestCrypto
import com.meapet.mobile.security.CipherFileFormat
import com.meapet.mobile.security.KeyUnavailableException
import java.io.File

/**
 * 导出采集的四路源。由装配层（AppContainer/设置页）填，采集层不认识任何 Manager 类型——
 * 这样这一层能在 JVM 单测里跑（不依赖 Android）。缺位的源传 null，对应类别不进包。
 *
 * [chatText] / [memoryText] 都是**生成式**导出：装配层从存储（SQLite）现解出当前版本的
 * 明文 JSON，存储形态（库/文件）与本层无关；解不开当场抛，包不落盘。
 *
 * [atRestCrypto] 是知识一路的解密读接缝（人工裁决 2026-10-20 09:48「解密导出，包维持现状」）：
 * 磁盘是密文就先解回明文再入包，包内仍是明文 JSON、外层 zip4j 信封不变。
 * （记忆/会话迁入库形态后，解密在各自存储的导出里发生，本层不再经手。）
 */
data class BackupSources(
    val settingsPrefs: Preferences? = null,
    /** 会话导出文本（当前版本信封明文 JSON）；没有可导内容为 null。 */
    val chatText: String? = null,
    /** 记忆导出文本（当前版本记忆清单明文 JSON）；没有可导内容为 null。 */
    val memoryText: String? = null,
    /** 知识库条目文件（`meapet_knowledge.json`）；库还是空的（没落过盘）时为 null。 */
    val knowledgeFile: File? = null,
    val wallpaperFile: File? = null,
    /** 助手头像成品（图片档才有）；与壁纸同为"当前生效的那一份"。 */
    val avatarFile: File? = null,
    val atRestCrypto: AtRestCrypto? = null,
    /** 形象目录（`filesDir/pet`）；没有导入过形象时为 null。 */
    val petFormsDir: File? = null,
    /** 导出时选中的形象键（`live2d:<id>` / `png:<id>`），随 bundle 一起带走。 */
    val selectedPetForm: String? = null,
    /** 打内嵌 bundle 的临时目录（通常 cacheDir）；缺省时不导形象。 */
    val cacheDir: File? = null,
)

/**
 * 选中的类别 → 待写出的条目列表。
 *
 * 口径：聊天与记忆都是**生成式**（存储现解的当前版本 JSON，见 [BackupSources.chatText] /
 * [BackupSources.memoryText]）；知识**原文透传**（不重新序列化——重新编码会把当时字节
 * 换成当前模型能表达的形态，等于偷偷做迁移；常驻加密开启时"原文"= 解密回的那份原始字节，
 * 解不开当场抛，**绝不把密文当明文塞进包**）；壁纸按**磁盘现名**入包（人工裁决 2026-10-20），
 * 现名先安全化再进 zipPath，写出层还会再兜一道越界检查。
 */
object BackupCollector {

    /** 磁盘现名安全化：只留路径最后一段，字符集收窄，长度截断，空名给兜底。 */
    fun sanitizeWallpaperName(diskName: String): String {
        val leaf = diskName.substringAfterLast('/').substringAfterLast('\\')
        val cleaned = leaf.replace(Regex("""[^A-Za-z0-9._-]"""), "_").trimStart('.')
        return if (cleaned.isBlank()) "wallpaper.jpg" else cleaned.take(96)
    }

    fun collect(selected: Set<BackupCategory>, sources: BackupSources): List<BackupItem> {
        val items = mutableListOf<BackupItem>()
        if (BackupCategory.SETTINGS in selected) {
            val prefs = sources.settingsPrefs
            if (prefs != null) {
                items += BackupItem.Text(
                    BackupExporter.pathFor(BackupCategory.SETTINGS),
                    SettingsWhitelist.encodeFrom(prefs)
                )
            }
        }
        if (BackupCategory.CHAT in selected) {
            sources.chatText?.takeIf { it.isNotBlank() }?.let {
                items += BackupItem.Text(BackupExporter.pathFor(BackupCategory.CHAT), it)
            }
        }
        if (BackupCategory.MEMORY in selected) {
            sources.memoryText?.takeIf { it.isNotBlank() }?.let {
                items += BackupItem.Text(BackupExporter.pathFor(BackupCategory.MEMORY), it)
            }
        }
        if (BackupCategory.KNOWLEDGE in selected) {
            sources.knowledgeFile?.backupOrNull()?.let {
                items += BackupItem.Text(BackupExporter.pathFor(BackupCategory.KNOWLEDGE), readForExport(it, sources))
            }
        }
        if (BackupCategory.PET_FORM in selected) {
            val dir = sources.petFormsDir?.takeIf { it.isDirectory }
            val cache = sources.cacheDir
            if (dir != null && cache != null) {
                val bundle = File(cache, "pet_forms_export_${System.currentTimeMillis()}.zip")
                if (PetFormsBundle.build(dir, sources.selectedPetForm, bundle)) {
                    items += BackupItem.FileSource(
                        BackupExporter.pathFor(BackupCategory.PET_FORM) + "/pet_forms.zip", bundle
                    )
                }
            }
        }
        if (BackupCategory.WALLPAPER in selected) {
            sources.wallpaperFile?.backupOrNull()?.let {
                items += BackupItem.FileSource(
                    BackupExporter.wallpaperEntryPath(sanitizeWallpaperName(it.name)), it
                )
            }
        }
        if (BackupCategory.AVATAR in selected) {
            sources.avatarFile?.backupOrNull()?.let {
                // 落地名由 AvatarStore 生成（avatar_<毫秒>.png），不含用户输入，不必再安全化
                items += BackupItem.FileSource(BackupExporter.avatarEntryPath(it.name), it)
            }
        }
        return items
    }

    /** 读侧统一口径：不可读（不存在/不是文件/零字节损坏）就当这一类没有内容。 */
    private fun File.backupOrNull(): File? = takeIf { it.isFile && it.length() > 0L }

    /**
     * 知识的取文：明文直读；密文走常驻解密接缝。
     *
     * 两条"不静默"：密文而无接线（crypto=null）抛 [KeyUnavailableException]（按明文硬读会把
     * 密文当明文写进包）；密钥丢失时 readPlain 自己也抛同一档——调用方（导出协程的 runCatching）
     * 报错，包不落盘。与存储层的 decodeTextLocked 同一判据，两处不各写一套。
     */
    private fun readForExport(file: File, sources: BackupSources): String {
        val encrypted = CipherFileFormat.isEncryptedFile(file)
        val crypto = sources.atRestCrypto
        if (encrypted && crypto == null) {
            throw KeyUnavailableException("${file.name} 是密文，但本机未接常驻解密，无法解密导出")
        }
        return if (encrypted) requireNotNull(crypto).readPlain(file).decodeToString() else file.readText()
    }

    /**
     * 哪些类别**现在**有东西可导：只按存在性判，不读正文、不加密——
     * 给设置页那四行勾选做"本机这一类还没有东西"的提示用，判据与 [collect] 一致。
     */
    fun availableCategories(sources: BackupSources): Set<BackupCategory> {
        val available = mutableSetOf<BackupCategory>()
        if (sources.settingsPrefs != null) available += BackupCategory.SETTINGS
        if (sources.chatText?.isNotBlank() == true) available += BackupCategory.CHAT
        if (sources.memoryText?.isNotBlank() == true) available += BackupCategory.MEMORY
        if (sources.knowledgeFile?.backupOrNull() != null) available += BackupCategory.KNOWLEDGE
        if (sources.wallpaperFile?.backupOrNull() != null) available += BackupCategory.WALLPAPER
        if (sources.avatarFile?.backupOrNull() != null) available += BackupCategory.AVATAR
        if (sources.petFormsDir?.listFiles { f -> f.isDirectory && File(f, "meta.json").isFile }?.isNotEmpty() == true) {
            available += BackupCategory.PET_FORM
        }
        return available
    }
}
