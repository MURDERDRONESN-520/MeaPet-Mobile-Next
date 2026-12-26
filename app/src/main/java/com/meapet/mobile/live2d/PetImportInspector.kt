package com.meapet.mobile.live2d

import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Log
import com.meapet.mobile.R
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import java.io.InputStream

/**
 * 导入文件的实际类型。
 *
 * 只按**内容**判，不按扩展名：`model.zip`、`model(1)`、被微信改成 `.bin` 的包都必须走对路。
 * [ZIP_WITHOUT_MODEL] 单列一支，是因为"是个 zip 但里面没有 .model3.json"必须给一句
 * 比"这不是能解码的图片"准确得多的话（旧代码把非 .zip 一律当图片，正好在这里说错话）。
 */
enum class PetImportKind {
    /** 可解码的位图（PNG / JPEG / WebP / GIF / BMP / HEIF…）。 */
    IMAGE,

    /** 含至少一个 `*.model3.json` 的 zip —— Live2D 模型包。 */
    LIVE2D_ZIP,

    /** 是 zip，但没有 `*.model3.json`。 */
    ZIP_WITHOUT_MODEL,

    /** 大小为 0。 */
    EMPTY,

    /** 既不像图片也不像 zip，或读取失败（[PetImportVerdict.reason] 里有原因）。 */
    UNKNOWN,
}

/**
 * 一次识别结论。
 *
 * @property displayName 用户看到的文件名（来自 OpenableColumns，取不到时退回 URI 末段）
 * @property mimeType 提供方声明的 MIME；**仅作日志与诊断**，判定不依赖它（实测同一个 zip
 *   在不同 ROM 上会分别报 `application/zip`、`application/x-zip-compressed`、
 *   `application/octet-stream`、甚至空）
 * @property modelCount [PetImportKind.LIVE2D_ZIP] 时包内 `*.model3.json` 的套数
 * @property hasMoc3 包内是否出现 `*.moc3`（少了它导入必然失败，但让落地路径去报准话）
 * @property reason 失败时给用户看的一句话，已本地化；成功时为 null
 */
data class PetImportVerdict(
    val kind: PetImportKind,
    val displayName: String,
    val mimeType: String? = null,
    val modelCount: Int = 0,
    val hasMoc3: Boolean = false,
    val reason: String? = null,
)

/**
 * 文件头嗅探。**纯 Kotlin，不碰 Android 类**，所以 JVM 单测能直接覆盖它。
 *
 * 只看前 [HEAD_BYTES] 字节：既够认 PNG/JPEG/WebP/HEIF，也不至于为了判类型把大文件读一遍。
 */
internal object PetImportMagic {

    /** 头部分类结果。 */
    enum class Container { ZIP, ARCHIVE, IMAGE, UNKNOWN }

    /** 够看到 `ftyp` 的 brand（偏移 8..11）；PNG 的 8 字节签名也在这个窗口内。 */
    const val HEAD_BYTES = 16

    /**
     * ISO-BMFF 里被当作"静态图"的 brand。
     * HEIC/HEIF 是 iPhone 直出，AVIF 是 WebP 之后的常见替代；这些格式
     * `BitmapFactory` 在 Android 8+ 有一部分能解，所以归到 IMAGE 一档，由解码器做最终裁定。
     */
    private val ISO_IMAGE_BRANDS = setOf(
        "heic", "heix", "hevc", "hevx", "heim", "heis", "hevm", "hevs",
        "mif1", "msf1", "avif", "avis",
    )

    fun classify(head: ByteArray): Container = when {
        head.isEmpty() -> Container.UNKNOWN
        isZip(head) -> Container.ZIP
        isRar(head) || isSevenZ(head) || isGzip(head) -> Container.ARCHIVE
        isImage(head) -> Container.IMAGE
        else -> Container.UNKNOWN
    }

    /**
     * zip 的三种本地文件头：普通条目 `PK\3\4`、空归档 `PK\5\6`、分卷首段 `PK\7\8`。
     * 空归档也算 zip —— 后面会以"包里没有 .model3.json"报出来，比"认不出"更准确。
     */
    fun isZip(b: ByteArray): Boolean =
        b.size >= 4 &&
            b[0] == 0x50.toByte() && b[1] == 0x4B.toByte() &&
            (
                (b[2] == 0x03.toByte() && b[3] == 0x04.toByte()) ||
                    (b[2] == 0x05.toByte() && b[3] == 0x06.toByte()) ||
                    (b[2] == 0x07.toByte() && b[3] == 0x08.toByte())
                )

    /** rar：`Rar!\x1A\x07`（\x00=RAR4，\x01\x00=RAR5+）。16 字节头内可见。 */
    fun isRar(b: ByteArray): Boolean =
        b.size >= 6 &&
            b[0] == 0x52.toByte() && b[1] == 0x61.toByte() && b[2] == 0x72.toByte() &&
            b[3] == 0x21.toByte() && b[4] == 0x1A.toByte() && b[5] == 0x07.toByte()

    /** 7z：`7z\xBC\xAF\x27\x1C`。16 字节头内可见。 */
    fun isSevenZ(b: ByteArray): Boolean =
        b.size >= 6 &&
            b[0] == 0x37.toByte() && b[1] == 0x7A.toByte() && b[2] == 0xBC.toByte() &&
            b[3] == 0xAF.toByte() && b[4] == 0x27.toByte() && b[5] == 0x1C.toByte()

    /** gzip：`\x1F\x8B`。是 tar.gz 还是单文件 gz 由解压后再嗅（识别层不细分，都走归档扫描）。 */
    fun isGzip(b: ByteArray): Boolean =
        b.size >= 2 && b[0] == 0x1F.toByte() && b[1] == 0x8B.toByte()

    /**
     * 平铺 tar 的标志：偏移 257..262 的 `ustar`。16 字节头看不到它——
     * [PetImportInspector] 在魔数全不认识时会补读 263 字节再问这里一次。
     */
    fun isTar(b: ByteArray): Boolean =
        b.size >= 263 &&
            b[257] == 'u'.code.toByte() && b[258] == 's'.code.toByte() &&
            b[259] == 't'.code.toByte() && b[260] == 'a'.code.toByte() &&
            b[261] == 'r'.code.toByte()

    /**
     * 常见位图魔数。
     *
     * 这里只做"像不像"，最终裁定交给 `BitmapFactory`（[PetImportInspector] 在魔数不认识时
     * 还会再试一次解码）——所以 BMP 的 `BM` 这种两字节弱特征误判也不会害人：
     * 被判成图片后，落地路径照样会以"这不是一张能解码的图片"拒绝。
     */
    fun isImage(b: ByteArray): Boolean {
        // PNG: 89 50 4E 47 0D 0A 1A 0A
        if (b.size >= 8 &&
            b[0] == 0x89.toByte() && b[1] == 0x50.toByte() && b[2] == 0x4E.toByte() && b[3] == 0x47.toByte() &&
            b[4] == 0x0D.toByte() && b[5] == 0x0A.toByte() && b[6] == 0x1A.toByte() && b[7] == 0x0A.toByte()
        ) return true
        // JPEG: FF D8 FF（APPn/EXIF 都在其后）
        if (b.size >= 3 &&
            b[0] == 0xFF.toByte() && b[1] == 0xD8.toByte() && b[2] == 0xFF.toByte()
        ) return true
        // GIF: "GIF8" + 第 5 字节 7a/9a（87a/89a）；不满足时交给 BitmapFactory 最终裁定
        if (b.size >= 5 && ascii(b, 0, 4) == "GIF8" &&
            (b[4] == 0x37.toByte() || b[4] == 0x39.toByte())
        ) return true
        // BMP: "BM"
        if (ascii(b, 0, 2) == "BM") return true
        // WebP: "RIFF" + 4 字节长度 + "WEBP"
        if (ascii(b, 0, 4) == "RIFF" && ascii(b, 8, 4) == "WEBP") return true
        // HEIF / AVIF: 4 字节长度 + "ftyp" + brand
        if (ascii(b, 4, 4) == "ftyp") {
            val brand = ascii(b, 8, 4)?.lowercase()
            if (brand != null && brand in ISO_IMAGE_BRANDS) return true
        }
        return false
    }

    /** 越界返回 null，不抛异常：头部不足 16 字节的文件（例如空文件）也要能安全过一遍。 */
    private fun ascii(b: ByteArray, offset: Int, length: Int): String? {
        if (offset < 0 || length <= 0 || b.size < offset + length) return null
        return String(b, offset, length, Charsets.US_ASCII)
    }
}

/**
 * 导入前的类型识别：读文件头 → 必要时扫 zip 条目 → 给出结论。
 *
 * **为什么不用扩展名**：旧实现在 UI 层用 `name.endsWith(".zip")` 分派，三处会错——
 * ① 微信/QQ 收到的模型包常被存成 `.bin` 或无扩展名，直接掉进图片分支；
 * ② 后缀被改成 `.ZIP` 的大小写变体靠 `ignoreCase` 能救，但 `.zip.1`、`.model3` 救不了；
 * ③ 一个恰好叫 `xxx.zip` 的图片会被塞进解压器，报"包里没有 .model3.json"，看似合理但说的是错话。
 * 内容嗅探三条都覆盖，且不依赖提供方声明的 MIME。
 *
 * 性能：正常路径只读 16 字节。zip 分支要顺序走一遍条目（`ZipInputStream` 没有索引，
 * 必须顺序读）——代价与随后的真实导入同量级（[PetFormStore.importLive2dZip] 也要走一遍），
 * 单个 80MB 包实测在几十毫秒到数百毫秒。条目数超 [MAX_ZIP_ENTRIES] 时截断，
 * 防止畸形/炸弹包把识别阶段拖死（截断后只要已见到 model3.json 就仍然判 Live2D）。
 */
object PetImportInspector {

    private const val TAG = "PetImportInspector"

    /** 模型清单文件名后缀。与 [PetFormStore.modelsInZip] 的判据必须一致。 */
    private const val MODEL3_SUFFIX = ".model3.json"
    private const val MOC3_SUFFIX = ".moc3"

    /** 扫描条目的硬上限：正常包几十上百条，超过这个数说明包不干净。 */
    private const val MAX_ZIP_ENTRIES = 20_000

    /**
     * 识别一个 content Uri。任何时候都返回结论，不抛异常（读不到就给 [PetImportKind.UNKNOWN]
     * 加一句原因）——导入入口不该因为识别失败而闪退。
     */
    suspend fun inspect(context: Context, uri: Uri): PetImportVerdict = withContext(Dispatchers.IO) {
        val name = displayNameOf(context, uri)
        val mime = runCatching { context.contentResolver.getType(uri) }.getOrNull()

        val head = try {
            readHead(context, uri, PetImportMagic.HEAD_BYTES)
        } catch (t: Throwable) {
            // 取消必须往上抛，不能被"识别失败而已"吞掉：吞了协程就停不下来
            if (t is CancellationException) throw t
            Log.w(TAG, "读文件头失败：$uri", t)
            return@withContext PetImportVerdict(
                kind = PetImportKind.UNKNOWN,
                displayName = name,
                mimeType = mime,
                reason = context.getString(R.string.petform_detect_unreadable_fmt, describe(t)),
            )
        }

        if (head.isEmpty()) {
            return@withContext PetImportVerdict(PetImportKind.EMPTY, name, mime)
        }

        when (PetImportMagic.classify(head)) {
            PetImportMagic.Container.ZIP -> inspectZip(context, uri, name, mime)

            // rar / 7z / gzip 系：与 zip 同一套条目扫描（ArchiveStream 统一读口）
            PetImportMagic.Container.ARCHIVE -> inspectZip(context, uri, name, mime)

            PetImportMagic.Container.IMAGE -> PetImportVerdict(PetImportKind.IMAGE, name, mime)

            // 魔数不认识时再给两次机会：① 平铺 tar 的 ustar 在偏移 257，16 字节头看不到，
            // 补读 263 字节再判一次；② 某些 OEM 的 HEIF 变体、以及被 ContentProvider
            // 包了一层的图只有解码器认得。都不是才算不认识的二进制。
            PetImportMagic.Container.UNKNOWN -> {
                val tarHead = runCatching { readHead(context, uri, 263) }.getOrNull()
                if (tarHead != null && PetImportMagic.isTar(tarHead)) {
                    inspectZip(context, uri, name, mime)
                } else if (decodable(context, uri)) {
                    PetImportVerdict(PetImportKind.IMAGE, name, mime)
                } else {
                    PetImportVerdict(
                        kind = PetImportKind.UNKNOWN,
                        displayName = name,
                        mimeType = mime,
                        reason = context.getString(R.string.settings_pet_detect_unknown),
                    )
                }
            }
        }
    }

    // ── zip 分支 ──────────────────────────────────────

    private fun inspectZip(context: Context, uri: Uri, name: String, mime: String?): PetImportVerdict {
        var entries = 0
        var models = 0
        var hasMoc3 = false
        var truncated = false

        try {
            val stream = context.contentResolver.openInputStream(uri)
                ?: throw IOException(context.getString(R.string.petform_error_read_file))
            // 统一归档读口（zip/tar/tar.gz/gz/7z/rar 通吃；GBK 条目名兜底也在里面），
            // 否则 GBK 名的包在这里认得出来、到落地那步又对不上名字，两侧判据就分叉了
            com.meapet.mobile.core.ArchiveStream.openFor(context.contentResolver, uri, stream).use { arch ->
                while (true) {
                    val entry = arch.nextEntry() ?: break
                    entries++
                    if (entries > MAX_ZIP_ENTRIES) {
                        truncated = true
                        break
                    }
                    if (!entry.isDirectory) {
                        val entryName = entry.name.replace('\\', '/')
                        if (entryName.endsWith(MODEL3_SUFFIX, ignoreCase = true)) {
                            models++
                        } else if (entryName.endsWith(MOC3_SUFFIX, ignoreCase = true)) {
                            hasMoc3 = true
                        }
                    }
                    arch.closeEntry()
                }
            }
        } catch (t: Throwable) {
            if (t is CancellationException) throw t
            Log.w(TAG, "扫描 zip 失败：$uri", t)
            return PetImportVerdict(
                kind = PetImportKind.UNKNOWN,
                displayName = name,
                mimeType = mime,
                reason = context.getString(R.string.petform_detect_broken_zip_fmt, describe(t)),
            )
        }

        Log.i(
            TAG,
            "zip 识别：$name，条目 $entries，model3 $models 套，moc3=$hasMoc3" +
                if (truncated) "（超 $MAX_ZIP_ENTRIES 条截断）" else ""
        )

        return if (models > 0) {
            PetImportVerdict(
                kind = PetImportKind.LIVE2D_ZIP,
                displayName = name,
                mimeType = mime,
                modelCount = models,
                hasMoc3 = hasMoc3,
            )
        } else {
            PetImportVerdict(
                kind = PetImportKind.ZIP_WITHOUT_MODEL,
                displayName = name,
                mimeType = mime,
                reason = context.getString(R.string.petform_error_no_model_json),
            )
        }
    }

    // ── 底层读取 ──────────────────────────────────────

    /** 读前 [count] 字节（不足则返回已有部分）。单独开流、只读不 seek，兼容管道型 Provider。 */
    private fun readHead(context: Context, uri: Uri, count: Int): ByteArray {
        val stream: InputStream = context.contentResolver.openInputStream(uri)
            ?: throw IOException(context.getString(R.string.petform_error_read_file))
        return stream.use { input ->
            val buf = ByteArray(count)
            var off = 0
            while (off < count) {
                val read = input.read(buf, off, count - off)
                if (read <= 0) break
                off += read
            }
            if (off == count) buf else buf.copyOf(off)
        }
    }

    /** 只解边界不解像素（`inJustDecodeBounds`）：判定可解码性的代价与图片尺寸无关。 */
    private fun decodable(context: Context, uri: Uri): Boolean = try {
        context.contentResolver.openInputStream(uri)?.use { input ->
            val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeStream(input, null, opts)
            opts.outWidth > 0 && opts.outHeight > 0
        } ?: false
    } catch (t: Throwable) {
        if (t is CancellationException) throw t
        Log.w(TAG, "解码探测失败：$uri", t)
        false
    }

    private fun displayNameOf(context: Context, uri: Uri): String {
        val raw = runCatching {
            context.contentResolver
                .query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }
        }.getOrNull()
        return raw?.takeIf { it.isNotBlank() }
            ?: uri.lastPathSegment?.substringAfterLast('/').orEmpty()
    }

    private fun describe(t: Throwable): String = t.message?.takeIf { it.isNotBlank() } ?: t.javaClass.simpleName
}
