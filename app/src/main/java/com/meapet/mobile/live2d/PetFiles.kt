package com.meapet.mobile.live2d

import android.content.Context
import android.util.Log
import java.io.File
import java.io.IOException

/**
 * 形象文件的落地点与来源解析（用户导入形象这一片的地基）。
 *
 * 内置 Live2D 模型在 assets 里，用户导入的形象在 App 私有目录 `filesDir/pet/`。
 * Cubism 的加载回调只给一个**路径字符串**（见 [Live2dPal.loadFileAsBytes]），
 * `Live2dModel` 又把它原样当 `modelHomeDirectory` 去拼纹理路径 ——
 * 所以"导入的模型能不能加载"，全看这两条读取能否安全地放行绝对路径。
 */
object PetFiles {
    private const val TAG = "PetFiles"

    /** 导入形象的根目录（相对 filesDir）。绝对路径只允许落在这里面。 */
    const val ROOT_DIR = "pet"

    /** 前置实测开关文件：存在即让本次进程改用文件系统里的探针模型。 */
    const val PROBE_FLAG = "pet_probe.flag"

    fun root(context: Context): File = File(context.filesDir, ROOT_DIR)

    /**
     * 绝对路径是否落在 [root] 之内（canonical 判，`..` 与符号链接都逃不出去）。
     * 抽成纯函数是为了能直接单测钉住这条越界红线。
     */
    fun resolveInside(root: File, path: String): File? {
        if (!path.startsWith("/")) return null
        return try {
            val rootCanon = root.canonicalFile
            val target = File(path).canonicalFile
            val prefix = rootCanon.path + File.separator
            target.takeIf { it.path.startsWith(prefix) && it.isFile }
        } catch (e: IOException) {
            Log.w(TAG, "canonical 解析失败: $path", e)
            null
        }
    }

    fun readBytesInside(context: Context, path: String): ByteArray? =
        resolveInside(root(context), path)?.readBytes()

    // ── 当前形象来源（内置 assets / 导入目录）─────────────────

    /** 非空 = 用文件系统上的目录（绝对路径，带尾斜杠）；null = 走内置 assets 目录。 */
    @Volatile
    private var overrideDir: String? = null

    /** Cubism 侧一律 `dir + fileName` 拼路径，所以统一补尾斜杠。 */
    fun modelDir(assetsDir: String): String = overrideDir ?: assetsDir

    fun hasOverride(): Boolean = overrideDir != null

    fun setOverride(dir: String?) {
        overrideDir = dir?.let { if (it.endsWith("/")) it else "$it/" }
    }

    /**
     * 把 assets 下的一个目录整棵拷到 [target]（前置实测用；导入管线将来复用同一套目录约定）。
     * @return 拷贝的文件数
     */
    fun copyAssetDir(context: Context, assetDir: String, target: File): Int {
        var count = 0
        fun walk(dir: String, out: File) {
            val names = context.assets.list(dir) ?: return
            if (!out.exists() && !out.mkdirs()) throw IOException("建目录失败: $out")
            for (name in names) {
                val childAsset = if (dir.isEmpty()) name else "$dir/$name"
                val childOut = File(out, name)
                // assets 对目录 open 会抛 FileNotFoundException，借此区分文件与目录
                val isFile = runCatching { context.assets.open(childAsset).close() }.isSuccess
                if (isFile) {
                    context.assets.open(childAsset).use { input ->
                        childOut.outputStream().use { input.copyTo(it) }
                    }
                    count++
                } else {
                    walk(childAsset, childOut)
                }
            }
        }
        walk(assetDir, target)
        return count
    }
}
