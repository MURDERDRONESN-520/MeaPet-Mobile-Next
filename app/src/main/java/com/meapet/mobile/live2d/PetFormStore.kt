package com.meapet.mobile.live2d

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.zip.ZipInputStream
import kotlin.math.min
import kotlin.math.sqrt

/**
 * 用户导入形象的落地、清点与删除（立绘线）。
 *
 * 目录约定（与 [PetFiles] 一致）：`filesDir/pet/<id>/` 放 Live2D 模型包本体，
 * `filesDir/pet/<id>/meta.json` 记显示名与导入参数。
 *
 * **纹理降采样是硬约束，不是优化**：云吞/玳瑁那类 11–13 张 4096² 的包，
 * 解码后要 700–830MB 显存（实测 5×2048² 就已经让系统开始杀进程）。
 * 导入时按「单边上限 与 单模型纹理预算 取更小者」等比缩，缩放发生在解压后原地，
 * 不额外留一份原图；用户可在设置里把上限继续调低，但不能高于默认值。
 */
class PetFormStore(private val context: Context) {

    /** 单边默认上限（用户可降低，不可提高）。 */
    companion object {
        private const val TAG = "PetFormStore"

        const val DEFAULT_MAX_EDGE = 2048

        /** 目录内元信息文件名。 */
        const val META = "meta.json"

        /** PNG 立绘在目录内的文件名。 */
        const val IMAGE = "image.png"
        const val MIN_MAX_EDGE = 512

        /** 单个模型解码后纹理总量预算（含 mipmap 约 1/3 开销）。 */
        private const val TEXTURE_BUDGET_BYTES = 120L * 1024 * 1024

        /** 每字节 RGB A 4 字节 + mipmap ~33%。 */
        private const val BYTES_PER_PIXEL_WITH_MIP = 5.32

        /** 把用户选的上限夹进合法区间：永远不许超过默认上限。 */
        fun clampMaxEdge(requested: Int): Int =
            requested.coerceIn(MIN_MAX_EDGE, DEFAULT_MAX_EDGE)

        /**
         * 按纹理张数与预算推一个"实际使用的单边"：取 [maxEdge] 与预算允许值的较小者，
         * 向下取到 2 的幂（避免 NPOT 在高版本 GL 上的采样差异），下限 [MIN_MAX_EDGE]。
         */
        fun effectiveEdge(maxEdge: Int, textureCount: Int): Int {
            val count = textureCount.coerceAtLeast(1)
            val perTexture = TEXTURE_BUDGET_BYTES / count
            val byBudget = sqrt(perTexture / BYTES_PER_PIXEL_WITH_MIP).toInt()
            val capped = min(clampMaxEdge(maxEdge), byBudget)
            var pow = MIN_MAX_EDGE
            while (pow * 2 <= capped) pow *= 2
            return pow
        }
    }

    data class Installed(val id: String, val displayName: String, val bytes: Long, val type: String)

    data class ImportReport(
        val id: String,
        val displayName: String,
        val textureEdge: Int,
        val textureCount: Int,
        val estimatedVramBytes: Long,
    )

    fun root(): File = PetFiles.root(context)

    fun dirOf(id: String): File = File(root(), id)

    /** 已导入（清点 meta.json；缺 meta 的目录一律不认，避免半成品被切过去）。 */
    fun installed(): List<Installed> = runCatching {
        root().listFiles { f -> f.isDirectory && File(f, META).isFile }
            ?.map { dir ->
                val meta = runCatching { JSONObject(File(dir, META).readText()) }.getOrNull()
                Installed(
                    id = dir.name,
                    displayName = meta?.optString("name").orEmpty().ifBlank { dir.name },
                    bytes = dir.walkTopDown().filter { it.isFile }.sumOf { it.length() },
                    type = meta?.optString("type").orEmpty().ifBlank { "live2d" },
                )
            }
            ?.sortedByDescending { it.id }
            ?: emptyList()
    }.getOrElse { emptyList() }

    fun delete(id: String): Boolean {
        val dir = dirOf(id)
        if (!dir.canonicalPath.startsWith(root().canonicalPath + File.separator)) return false
        return dir.deleteRecursively()
    }

    /**
     * 导入一个 Live2D 模型 zip。
     *
     * 约定：包内必须**恰好一个** `*.model3.json`（允许外面套一层目录），
     * 其余资源相对它；不存在"官方格式"以外的额外命名要求——VTS 那种带
     * `待机动画/`、`按键/` 子目录的包照原样落地（动作由 Live2dModel 扫目录回收）。
     */
    suspend fun importLive2dZip(uri: Uri, requestedMaxEdge: Int): Result<ImportReport> =
        withContext(Dispatchers.IO) {
            val tmp = File(root(), ".tmp-${System.currentTimeMillis()}")
            try {
                if (!root().exists() && !root().mkdirs()) throw IOException("建目录失败")
                if (tmp.exists()) tmp.deleteRecursively()
                if (!tmp.mkdirs()) throw IOException("建临时目录失败")

                val entries = openEntries(uri)
                val models = entries.filter { it.endsWith(".model3.json", ignoreCase = true) }
                if (models.isEmpty()) throw IOException("包里没有 .model3.json，不是 Live2D 模型")
                if (models.size > 1) throw IOException("包里有 ${models.size} 个 .model3.json，无法确定用哪个")
                val modelRel = models.first()
                val base = modelRel.substringBeforeLast('/', "")
                val prefix = if (base.isEmpty()) "" else "$base/"

                extract(uri, tmp, prefix)

                val modelFile = File(tmp, modelRel.removePrefix(prefix))
                if (!modelFile.isFile) throw IOException("解压后找不到 ${modelFile.name}")

                val json = JSONObject(modelFile.readText())
                val refs = json.optJSONObject("FileReferences")
                    ?: throw IOException("model3.json 缺少 FileReferences")
                val moc = refs.optString("Moc")
                if (moc.isBlank() || !File(tmp, moc).isFile) throw IOException("缺少 moc3：$moc")

                val textures = buildList {
                    val arr = refs.optJSONArray("Textures") ?: return@buildList
                    for (i in 0 until arr.length()) {
                        val name = arr.optString(i)
                        if (name.isNotBlank()) add(name)
                    }
                }.filter { File(tmp, it).isFile }
                if (textures.isEmpty()) throw IOException("没有可用的纹理文件")

                val edge = effectiveEdge(requestedMaxEdge, textures.size)
                downscaleTextures(tmp, textures, edge)

                // 统一重命名：加载端只认 mea.model3.json（内部引用都是相对路径，改名安全）
                if (modelFile.name != "mea.model3.json") {
                    val renamed = File(tmp, "mea.model3.json")
                    if (!modelFile.renameTo(renamed)) throw IOException("重命名 model3.json 失败")
                }

                val id = "live2d-${System.currentTimeMillis()}"
                val name = modelFile.name.removeSuffix(".model3.json")
                File(tmp, META).writeText(
                    JSONObject()
                        .put("name", name)
                        .put("type", "live2d")
                        .put("edge", edge)
                        .put("importedAt", System.currentTimeMillis())
                        .toString()
                )

                val target = dirOf(id)
                if (!tmp.renameTo(target)) throw IOException("落地失败（目标已存在？）")

                val bytes = target.walkTopDown().filter { it.isFile }.sumOf { it.length() }
                Log.i(TAG, "导入 Live2D：$name → ${target.name}，纹理 ${textures.size} 张/单边 $edge，落地 ${bytes / 1024 / 1024}MB")
                Result.success(
                    ImportReport(
                        id = id,
                        displayName = name,
                        textureEdge = edge,
                        textureCount = textures.size,
                        estimatedVramBytes = textures.size.toLong() * edge.toLong() * edge * 4L * 4L / 3L,
                    )
                )
            } catch (t: Throwable) {
                Log.e(TAG, "导入失败", t)
                runCatching { tmp.deleteRecursively() }
                Result.failure(t)
            }
        }

    /**
     * 导入一张静态立绘（PNG）。
     *
     * 与 Live2D 包同一套目录约定：`pet/<id>/image.png` + `meta.json`，
     * 这样清点、删除、切形象、以后的备份 bundle 都只有一条代码路径。
     * 导入时按画质档把长边缩到上限（再大的图手机上只吃显存）。
     */
    suspend fun importPng(uri: Uri, requestedMaxEdge: Int): Result<ImportReport> =
        withContext(Dispatchers.IO) {
            val tmp = File(root(), ".tmp-${System.currentTimeMillis()}")
            try {
                if (!root().exists() && !root().mkdirs()) throw IOException("建目录失败")
                if (!tmp.mkdirs()) throw IOException("建临时目录失败")

                val name = displayNameOf(uri)
                val bytes = context.contentResolver.openInputStream(uri)
                    ?.use { it.readBytes() } ?: throw IOException("读不到所选图片")
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                if (bounds.outWidth <= 0 || bounds.outHeight <= 0) throw IOException("这不是一张能解码的图片")

                val edge = clampMaxEdge(requestedMaxEdge)
                val longest = maxOf(bounds.outWidth, bounds.outHeight)
                val decoded = if (longest <= edge) {
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size,
                        BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.ARGB_8888 })
                        ?: throw IOException("图片解码失败")
                } else {
                    var sample = 1
                    while (longest / (sample * 2) >= edge) sample *= 2
                    val sampled = BitmapFactory.decodeByteArray(bytes, 0, bytes.size,
                        BitmapFactory.Options().apply {
                            inSampleSize = sample
                            inPreferredConfig = Bitmap.Config.ARGB_8888
                        }) ?: throw IOException("图片解码失败")
                    val ratio = edge.toFloat() / maxOf(sampled.width, sampled.height)
                    Bitmap.createScaledBitmap(
                        sampled,
                        (sampled.width * ratio).toInt().coerceAtLeast(1),
                        (sampled.height * ratio).toInt().coerceAtLeast(1),
                        true,
                    ).also { if (it !== sampled) sampled.recycle() }
                }

                File(tmp, IMAGE).outputStream().use { out ->
                    decoded.compress(Bitmap.CompressFormat.PNG, 100, out)
                }
                val w = decoded.width
                val h = decoded.height
                decoded.recycle()

                File(tmp, META).writeText(
                    JSONObject()
                        .put("name", name)
                        .put("type", "png")
                        .put("edge", edge)
                        .put("importedAt", System.currentTimeMillis())
                        .toString()
                )

                val id = "png-${System.currentTimeMillis()}"
                val target = dirOf(id)
                if (!tmp.renameTo(target)) throw IOException("落地失败（目标已存在？）")

                Log.i(TAG, "导入立绘：$name ${w}x$h → ${target.name}")
                Result.success(
                    ImportReport(
                        id = id,
                        displayName = name,
                        textureEdge = edge,
                        textureCount = 1,
                        estimatedVramBytes = w.toLong() * h * 4L,
                    )
                )
            } catch (t: Throwable) {
                Log.e(TAG, "导入立绘失败", t)
                runCatching { tmp.deleteRecursively() }
                Result.failure(t)
            }
        }

    /** 从 content Uri 取显示名（去掉扩展名）；取不到就给个时间戳名。 */
    private fun displayNameOf(uri: Uri): String {
        val raw = runCatching {
            context.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
        }.getOrNull()
        val base = raw?.substringBeforeLast('.')?.trim().orEmpty()
        return base.ifBlank { "立绘 ${System.currentTimeMillis() % 100000}" }
    }

    // ── zip 读取 ──────────────────────────────────────

    private fun openEntries(uri: Uri): List<String> {
        val stream = context.contentResolver.openInputStream(uri)
            ?: throw IOException("读不到所选文件")
        return ZipInputStream(stream).use { zis ->
            buildList {
                while (true) {
                    val e = zis.nextEntry ?: break
                    if (!e.isDirectory) add(sanitizeEntry(e.name))
                    zis.closeEntry()
                }
            }
        }
    }

    /** 条目名安全化：反斜杠归一、拒绝绝对路径/`..`/空段（zip-slip）。 */
    private fun sanitizeEntry(raw: String): String {
        val name = raw.replace('\\', '/')
        require(!name.startsWith("/")) { "非法条目（绝对路径）：$raw" }
        val parts = name.split('/')
        require(parts.none { it == ".." || it.isEmpty() }) { "非法条目（越界）：$raw" }
        return name
    }

    private fun extract(uri: Uri, outDir: File, prefix: String) {
        val outRoot = outDir.canonicalFile
        val stream = context.contentResolver.openInputStream(uri)
            ?: throw IOException("读不到所选文件")
        ZipInputStream(stream).use { zis ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val e = zis.nextEntry ?: break
                if (e.isDirectory) { zis.closeEntry(); continue }
                val name = sanitizeEntry(e.name)
                if (!name.startsWith(prefix)) { zis.closeEntry(); continue }
                val rel = name.removePrefix(prefix)
                if (rel.isEmpty()) { zis.closeEntry(); continue }
                val target = File(outDir, rel)
                require(target.canonicalPath.startsWith(outRoot.path + File.separator)) {
                    "非法条目（越界）：${e.name}"
                }
                target.parentFile?.mkdirs()
                target.outputStream().use { out ->
                    while (true) {
                        val n = zis.read(buf)
                        if (n <= 0) break
                        out.write(buf, 0, n)
                    }
                }
                zis.closeEntry()
            }
        }
    }

    // ── 纹理降采样 ──────────────────────────────────────

    private fun downscaleTextures(dir: File, textures: List<String>, edge: Int) {
        for (rel in textures) {
            val file = File(dir, rel)
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.absolutePath, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) continue
            val longest = maxOf(bounds.outWidth, bounds.outHeight)
            if (longest <= edge) continue

            var sample = 1
            while (longest / (sample * 2) >= edge) sample *= 2
            val decoded = BitmapFactory.decodeFile(
                file.absolutePath,
                BitmapFactory.Options().apply {
                    inSampleSize = sample
                    inPreferredConfig = Bitmap.Config.ARGB_8888
                }
            ) ?: continue
            val ratio = edge.toFloat() / maxOf(decoded.width, decoded.height)
            val w = (decoded.width * ratio).toInt().coerceAtLeast(1)
            val h = (decoded.height * ratio).toInt().coerceAtLeast(1)
            val scaled = Bitmap.createScaledBitmap(decoded, w, h, true)
            if (scaled !== decoded) decoded.recycle()
            file.outputStream().use { scaled.compress(Bitmap.CompressFormat.PNG, 100, it) }
            scaled.recycle()
            Log.d(TAG, "纹理降采样：$rel → ${w}x$h（上限 $edge）")
        }
    }
}
