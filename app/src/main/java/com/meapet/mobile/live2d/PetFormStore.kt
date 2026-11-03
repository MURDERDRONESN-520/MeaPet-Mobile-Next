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

    /** 档位常量与推档算式（默认保守、双向可改，唯一能越过默认上限的是原画质哨兵）。 */
    companion object {
        private const val TAG = "PetFormStore"

        const val DEFAULT_MAX_EDGE = 2048

        /** 原画质：不按档位降采样，只受设备单张纹理硬上限约束。 */
        const val ORIGINAL_EDGE = 0

        /** 目录内元信息文件名。 */
        const val META = "meta.json"

        /**
         * 内置形象没有目录，所以给它单开一格摆位落点（用户 2026-11-04 裁）。
         * 之前内置的缩放无处存：按 ❎ 时找不到写入对象就什么都不写，
         * 重进调位态就回 1，用户读作"缩放重置"。
         */
        const val BUILTIN = "builtin"

        /**
         * 内置形象摆位的文件名（在 `filesDir` 根，**不在 [root] 里面**）。
         *
         * 放外面是有理由的：备份恢复对形象做的是**整目录替换**
         * （`AppBackupApplier` 把 `files/pet` 改名进暂存目录再解包），
         * 放进 pet 根就会被一起换走。它本来也不进备份——内置资源不在包里，缩放是这台机器上的观感微调。
         */
        private const val BUILTIN_PLACEMENT = "pet_builtin.json"

        /** PNG 立绘在目录内的文件名。 */
        const val IMAGE = "image.png"
        const val MIN_MAX_EDGE = 512

        /** 问不到设备上限时用的保守天花板（不把猜测写成"通用上限"当默认值）。 */
        private const val FALLBACK_GL_MAX_EDGE = 2048

        /** 单个模型解码后纹理总量预算（含 mipmap 约 1/3 开销）。 */
        private const val TEXTURE_BUDGET_BYTES = 120L * 1024 * 1024

        /** 每像素 RGBA 4 字节 + mipmap 约 1/3。 */
        private const val BYTES_PER_PIXEL_WITH_MIP = 5.32

        /**
         * 把用户选的档位夹进合法值。原画质是**唯一**能越过 [DEFAULT_MAX_EDGE] 的取值——
         * 它推翻的是"不许调高"那条旧裁（2026-11-02 改判：设计要随实际变化，推翻裁决正常）。
         */
        fun clampMaxEdge(requested: Int): Int =
            if (requested == ORIGINAL_EDGE) ORIGINAL_EDGE
            else requested.coerceIn(MIN_MAX_EDGE, DEFAULT_MAX_EDGE)

        /**
         * 推一个"实际使用的单边"。
         * - **原画质**：不受预算约束，只被设备单张纹理上限夹——超过硬上限是直接上传失败，
         *   那属于格式合法性，不是画质取舍。
         * - 其余档位：取档位与预算允许值的较小者，向下取 2 的幂，下限 [MIN_MAX_EDGE]，最后再被设备上限夹一次。
         *
         * 取 2 的幂是为了配合 ES2 上下文下的 mipmap 采样：`MainActivity` 要的是版本 2，
         * `Live2dTextureManager` 用 GL_REPEAT + GL_LINEAR_MIPMAP_LINEAR，规范下 NPOT 配这套是 incomplete 纹理。
         * 但这里**只夹最长边**、短边按比例算，所以非正方图集缩完仍可能是 NPOT——这道地板防不住那一格。
         * 实况与后果记在工作项 `pet-texture-npot-floor`，别把这里读成"NPOT 已规避"。
         */
        fun effectiveEdge(maxEdge: Int, textureCount: Int, glMaxEdge: Int): Int {
            val glCap = if (glMaxEdge > 0) glMaxEdge else FALLBACK_GL_MAX_EDGE
            if (maxEdge == ORIGINAL_EDGE) return glCap
            val count = textureCount.coerceAtLeast(1)
            val perTexture = TEXTURE_BUDGET_BYTES / count
            val byBudget = sqrt(perTexture / BYTES_PER_PIXEL_WITH_MIP).toInt()
            val capped = min(clampMaxEdge(maxEdge), byBudget)
            var pow = MIN_MAX_EDGE
            while (pow * 2 <= capped) pow *= 2
            return min(pow, glCap)
        }

        /**
         * 显存占用的**唯一**算式：像素数 × 每像素字节。
         * 这是算术不是设备自述，可以拿去给用户看。
         */
        fun estimatedVramForPixels(pixels: Long): Long =
            (pixels * BYTES_PER_PIXEL_WITH_MIP).toLong()

        /** 正方纹理图集的便捷写法（Live2D 那边按张数 × 边²）。 */
        fun estimatedVramBytes(textureCount: Int, edge: Int): Long =
            estimatedVramForPixels(textureCount.coerceAtLeast(1).toLong() * edge * edge)
    }

    /**
     * 一套已导入的形象。
     *
     * `scale` 是**每套自己**的（用户 2026-11-03 裁）：各形态基准范围不同，一个全局缩放服不了两边。
     * 导入形象把它存在自己的 meta.json 里，于是自动跟着 PET_FORM 的备份 bundle 走，不必动设置白名单；
     * 内置没有目录，走 [BUILTIN] 那份独立文件（不进备份）。
     * 分区交点不在这里——它恒为矩形中心（用户 2026-11-04 裁 A）。
     */
    data class Installed(
        val id: String,
        val displayName: String,
        val bytes: Long,
        val type: String,
        val scale: Float = 1f,
    )

    data class ImportReport(
        val id: String,
        val displayName: String,
        val textureEdge: Int,
        val textureCount: Int,
        val estimatedVramBytes: Long,
    )

    fun root(): File = PetFiles.root(context)

    /**
     * `meta.json` 的唯一写法。
     *
     * `edge` 记的是**实际生效的天花板**，不是文件真实尺寸——所以单看它分不出
     * "2048 档没动" 和 "原画质被设备夹到 16383"。后者另记一笔 `original: true`，
     * 将来要按原档重导时读那个字段，别去猜 edge。
     */
    private fun metaJson(name: String, type: String, edge: Int, original: Boolean): String {
        val o = JSONObject()
            .put("name", name)
            .put("type", type)
            .put("edge", edge)
        if (original) o.put("original", true)
        return o.put("importedAt", System.currentTimeMillis()).toString()
    }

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
                    // 每套形象自己的摆位；缺字段一律按默认，不要求旧导入重跑
                    scale = meta?.optDouble("scale", 1.0)?.toFloat()?.coerceIn(
                        PetPlacement.MIN_SCALE, PetPlacement.MAX_SCALE
                    ) ?: 1f,
                )
            }
            ?.sortedByDescending { it.id }
            ?: emptyList()
    }.getOrElse { emptyList() }

    /** 目录必须真的落在 pet 根里面——id 来自界面，但写路径不赌它干净。 */
    private fun insideRoot(dir: File): Boolean = try {
        dir.canonicalPath.startsWith(root().canonicalPath + File.separator)
    } catch (_: java.io.IOException) {
        false
    }

    fun delete(id: String): Boolean {
        val dir = dirOf(id)
        if (!insideRoot(dir)) return false
        return dir.deleteRecursively()
    }

    /**
     * 某套形象**现在生效的缩放**——读取的唯一出口，内置与导入走同一句。
     *
     * 内置没有 meta.json，所以它不看目录而看 [BUILTIN_PLACEMENT]；文件不存在就是默认 1。
     * 导入形象直接读自己那份 meta，不必先扫全表（`installed()` 是给界面列表用的快照，
     * 摆位要的是磁盘现值，用它反而多一格"列表没刷新"的旧账）。
     */
    fun scaleOf(id: String): Float = runCatching {
        JSONObject(placementFileOf(id).readText())
            .optDouble("scale", 1.0)
            .toFloat()
            .coerceIn(PetPlacement.MIN_SCALE, PetPlacement.MAX_SCALE)
    }.getOrDefault(1f)

    /** 摆位文件的落点。内置那份刻意在 pet 根**外面**，躲开备份的整目录替换。 */
    private fun placementFileOf(id: String): File =
        if (id == BUILTIN) File(context.filesDir, BUILTIN_PLACEMENT) else File(dirOf(id), META)

    /** 这个 id 是不是一个真的能用的导入形象（目录在、meta 在）。 */
    fun hasFormDir(id: String): Boolean = id.isNotEmpty() && File(dirOf(id), META).isFile

    /**
     * 写回某套形象**自己**的缩放。分区交点不在这里——它恒为矩形中心（用户 2026-11-04 裁 A）。
     *
     * 读改写而不是整份重建：meta 里还有 name/type/edge/original/importedAt，
     * 在这里再抄一遍字段清单就又造出第二处真值了。
     * 内置那份文件允许不存在（第一次按 ❎ 就是它诞生之时），只保证父目录在。
     * 写失败返回 false，让调用方把话说清楚——不静默吞。
     */
    fun updatePlacement(id: String, scale: Float): Boolean {
        val file = placementFileOf(id)
        if (id != BUILTIN && (!insideRoot(file.parentFile) || !file.isFile)) return false
        return runCatching {
            val o = if (file.isFile) JSONObject(file.readText()) else JSONObject()
            o.put("scale", scale.coerceIn(PetPlacement.MIN_SCALE, PetPlacement.MAX_SCALE).toDouble())
            file.parentFile?.mkdirs()
            file.writeText(o.toString())
            true
        }.getOrElse {
            Log.e(TAG, "写回摆位失败：$id", it)
            false
        }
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

                val edge = effectiveEdge(requestedMaxEdge, textures.size, PetGlLimits.maxTextureSize)
                downscaleTextures(tmp, textures, edge)

                // 统一重命名：加载端只认 mea.model3.json（内部引用都是相对路径，改名安全）
                if (modelFile.name != "mea.model3.json") {
                    val renamed = File(tmp, "mea.model3.json")
                    if (!modelFile.renameTo(renamed)) throw IOException("重命名 model3.json 失败")
                }

                val id = "live2d-${System.currentTimeMillis()}"
                val name = modelFile.name.removeSuffix(".model3.json")
                File(tmp, META).writeText(
                    metaJson(
                        name = name,
                        type = "live2d",
                        edge = edge,
                        original = requestedMaxEdge == ORIGINAL_EDGE
                    )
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
                        estimatedVramBytes = estimatedVramBytes(textures.size, edge),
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

                // 单张图走同一条推档：count=1 时预算那一侧永远不 binding（byBudget≈4743），
                // 结果就是 min(档位, 设备上限)，原画质档因此也能正确处理
                val edge = effectiveEdge(requestedMaxEdge, 1, PetGlLimits.maxTextureSize)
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
                    metaJson(
                        name = name,
                        type = "png",
                        edge = edge,
                        original = requestedMaxEdge == ORIGINAL_EDGE
                    )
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
                        // 立绘不是正方图，按真实像素算（edge 只是最长边的上限）
                        estimatedVramBytes = estimatedVramForPixels(w.toLong() * h),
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
