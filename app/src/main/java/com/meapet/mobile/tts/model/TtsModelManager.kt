package com.meapet.mobile.tts.model

import android.content.Context
import android.net.Uri
import android.util.Log
import com.meapet.mobile.R
import com.meapet.mobile.security.CompromisedCaTrustManager
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsChannel
import io.ktor.utils.io.readAvailable
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.zip.ZipInputStream

/**
 * TTS 模型（4 个 ONNX，共 ~73MB）的下载 / 校验 / 导入管理。
 *
 * ## 分发模型（不打进 APK，按需下载 / 本地 zip 导入以减小体积）
 * - 4 个 ONNX（共 ~73MB）→ `filesDir/tts_model/`
 *
 * ## 原生库加载
 * ONNX Runtime 原生库（libonnxruntime.so）随 AAR 打包进 APK（仅 arm64-v8a / armeabi-v7a，
 * 见 app/build.gradle.kts 的 abiFilters）。首次推理前 [ensureNativeLoaded] 经
 * `System.loadLibrary("onnxruntime")` 直接加载，无需下载。
 *
 * ## 配置
 * 远程地址经 BuildConfig 从 local.properties 注入到 AppConfig（`ttsModelBaseUrl`）。
 * 联调期可手动把文件推到 `filesDir/tts_model/` 跳过下载。
 */
class TtsModelManager(private val context: Context) {

    companion object {
        private const val TAG = "TtsModelManager"
        private const val MODEL_DIR = "tts_model"

        /** 必需模型文件名（4 件齐全才算模型就绪）。 */
        val REQUIRED_MODEL_FILES = listOf("enc_p.onnx", "dp.onnx", "flow.onnx", "dec.onnx")

        /** 英文 piper 模型文件名：整图 onnx + 同名 json（音素表/推理尺度）。 */
        const val EN_ONNX_FILE = "en_us.onnx"
        const val EN_JSON_FILE = "en_us.json"

        /** 英文 piper 包必需文件（两件齐全才算模型就绪）。 */
        val EN_REQUIRED_FILES = listOf(EN_ONNX_FILE, EN_JSON_FILE)

        /** 英文包预期大小（en_US-lessac-medium，实测）。 */
        val EN_EXPECTED_SIZES = mapOf(
            EN_ONNX_FILE to 63_201_294L,
            EN_JSON_FILE to 4_885L
        )

        /** 4 个模型的预期大小（字节），用于下载完整性粗校验。 */
        val EXPECTED_SIZES = mapOf(
            "enc_p.onnx" to 25_668_587L,
            "dp.onnx" to 2_714_999L,
            "flow.onnx" to 17_482_772L,
            "dec.onnx" to 28_977_164L
        )
    }

    /** 一个待下载文件：远程地址 + 落盘相对路径 + 预期大小（0=不校验）。 */
    data class ModelFile(val url: String, val relativePath: String, val expectedSize: Long = 0L)

    private val modelDir: File by lazy { File(context.filesDir, MODEL_DIR) }

    private val _state = MutableStateFlow<TtsModelState>(TtsModelState.NotDownloaded)
    val state: StateFlow<TtsModelState> = _state.asStateFlow()

    @Volatile
    private var nativeLoaded = false

    /** 下载重入锁：防止并发下载写同一批 .part 临时文件。 */
    private val downloadLock = kotlinx.coroutines.sync.Mutex()

    private val client = HttpClient(CIO) {
        expectSuccess = false
        engine {
            https {
                trustManager = CompromisedCaTrustManager.shared
            }
        }
        install(HttpTimeout) {
            requestTimeoutMillis = null   // 大文件不卡总时长（null = 无上限）
            connectTimeoutMillis = 30_000
            socketTimeoutMillis = 60_000
        }
    }

    init {
        refreshState()
        // 一次性迁移：旧版本把 libonnxruntime.so 下载到 filesDir/tts_model/lib/<abi>/，
        // 现改为随 APK 打包，异步清理老用户升级后的残留目录（~20MB，不阻塞启动）。
        CoroutineScope(Dispatchers.IO).launch {
            runCatching { File(modelDir, "lib").deleteRecursively() }
        }
    }

    /** 模型 4 件是否已就绪。 */
    fun isModelReady(): Boolean = packReady(REQUIRED_MODEL_FILES)

    /** 英文 piper 包（`en_us.onnx` + `en_us.json`）是否已就绪。 */
    fun isEnglishModelReady(): Boolean = packReady(EN_REQUIRED_FILES)

    private fun packReady(files: List<String>): Boolean =
        files.all { File(modelDir, it).let { f -> f.exists() && f.length() > 0 } }

    /** 中英两包都齐 = 全部就绪（设置页「语音已就绪」以两包都齐为准）。 */
    private fun allPacksReady(): Boolean = isModelReady() && isEnglishModelReady()

    /** 模型就绪即可用（原生库随 APK 分发，无需单独下载）。 */
    fun isReady(): Boolean = isModelReady()

    /** 模型文件绝对路径（供 ONNX 引擎加载）。 */
    fun modelFile(name: String): File = File(modelDir, name)

    /** 启动/操作后按磁盘实际状态刷新状态流。 */
    fun refreshState() {
        _state.value = if (allPacksReady()) TtsModelState.Ready else TtsModelState.NotDownloaded
    }

    /**
     * 由 baseUrl 生成下载清单（中文 4 件 + 英文 2 件）。baseUrl 为空返回空列表（未配置）。
     * 约定：远端模型与本地同名、同目录（`$baseUrl/enc_p.onnx`、`$baseUrl/en_us.onnx` 等）。
     */
    fun buildDownloadFiles(baseUrl: String): List<ModelFile> {
        if (baseUrl.isBlank()) return emptyList()
        val base = baseUrl.trimEnd('/')
        val names = REQUIRED_MODEL_FILES + EN_REQUIRED_FILES
        val sizes = EXPECTED_SIZES + EN_EXPECTED_SIZES
        return names.map { name ->
            ModelFile(url = "$base/$name", relativePath = name, expectedSize = sizes[name] ?: 0L)
        }
    }

    /**
     * 确保 APK 内嵌的 ONNX Runtime 原生库已加载（首次推理前调用）。幂等、线程安全。
     */
    @Synchronized
    fun ensureNativeLoaded() {
        if (nativeLoaded) return
        System.loadLibrary("onnxruntime")   // AAR 内嵌 so，abiFilters 仅保留 v8a / v7a
        nativeLoaded = true
        Log.i(TAG, "ONNX Runtime 原生库已从 APK 加载")
    }

    /**
     * 顺序下载一组文件，逐个流式落盘并更新进度。已存在且校验通过的文件跳过（断点续传）。
     *
     * 重入保护：正在下载时再次调用直接忽略，避免两个下载协程写同一批 .part 临时文件。
     * 用协程 [kotlinx.coroutines.sync.Mutex] 而非 `ReentrantLock`：后者是线程绑定锁，
     * 而本函数内 `downloadOne` 有挂起点（网络 IO），协程恢复可能切到另一个 IO 线程，
     * 届时 `finally { unlock() }` 会在非持锁线程执行 → `IllegalMonitorStateException`。
     */
    suspend fun download(files: List<ModelFile>) = withContext(Dispatchers.IO) {
        if (!downloadLock.tryLock()) {
            Log.w(TAG, "正在下载中，忽略重复调用")
            return@withContext
        }
        try {
            if (files.isEmpty()) {
                _state.value = TtsModelState.Error(context.getString(R.string.tts_model_no_url))
                return@withContext
            }
            modelDir.mkdirs()
            val totalBytes = files.sumOf { it.expectedSize }.takeIf { it > 0 }
            var downloaded = 0L
            try {
                for (file in files) {
                    // 跳过已下载完成的（大小校验通过），重试时不全量重下
                    if (isFileComplete(file)) {
                        Log.d(TAG, "跳过已存在：${file.relativePath}")
                        downloaded += file.expectedSize
                        continue
                    }
                    _state.value = TtsModelState.Downloading(
                        progress = if (totalBytes != null) downloaded.toFloat() / totalBytes else 0f,
                        currentFile = file.relativePath
                    )
                    downloadOne(file) { readBytes ->
                        if (totalBytes != null) {
                            _state.value = TtsModelState.Downloading(
                                progress = (downloaded + readBytes).toFloat() / totalBytes,
                                currentFile = file.relativePath
                            )
                        }
                    }
                    downloaded += file.expectedSize
                }
                refreshState()
                if (_state.value != TtsModelState.Ready) {
                    _state.value = TtsModelState.Error(context.getString(R.string.tts_model_download_incomplete))
                } else {
                    Log.i(TAG, "模型下载完成，共 ${files.size} 个文件")
                }
            } catch (e: Exception) {
                Log.e(TAG, "模型下载失败", e)
                _state.value = TtsModelState.Error(e.message ?: context.getString(R.string.tts_model_download_failed))
            }
        } finally {
            // tryLock 成功才走到这里；unlock 需持有锁（协程 Mutex 不绑定线程）
            try { downloadLock.unlock() } catch (_: IllegalStateException) {}
        }
    }

    /** 文件已存在且大小符合预期（配置了预期大小时）即视为已下载完成。 */
    private fun isFileComplete(file: ModelFile): Boolean {
        val target = File(modelDir, file.relativePath)
        if (!target.exists() || target.length() == 0L) return false
        // 配置了预期大小则严格比对；未配置则只要非空即视为完成
        return file.expectedSize <= 0 || target.length() == file.expectedSize
    }

    /** 流式下载单个文件到临时文件，完成后原子改名 + 大小校验。 */
    private suspend fun downloadOne(file: ModelFile, onProgress: (Long) -> Unit) {
        val target = File(modelDir, file.relativePath)
        target.parentFile?.mkdirs()
        val tmp = File(target.parentFile, target.name + ".part")

        val response = client.get(file.url)
        if (response.status.value !in 200..299) {
            throw IllegalStateException(context.getString(R.string.tts_model_http_failed_fmt, response.status.value, file.relativePath))
        }

        val channel = response.bodyAsChannel()
        val buffer = ByteArray(64 * 1024)
        tmp.outputStream().buffered().use { out ->
            while (!channel.isClosedForRead) {
                val read = channel.readAvailable(buffer, 0, buffer.size)
                if (read > 0) {
                    out.write(buffer, 0, read)
                    onProgress(read.toLong())
                }
            }
        }

        if (file.expectedSize > 0 && tmp.length() != file.expectedSize) {
            tmp.delete()
            throw IllegalStateException(
                context.getString(R.string.tts_model_size_mismatch_fmt, file.relativePath, file.expectedSize, tmp.length())
            )
        }
        if (target.exists()) target.delete()
        if (!tmp.renameTo(target)) throw IllegalStateException(context.getString(R.string.tts_model_write_failed_fmt, file.relativePath))
    }

    /**
     * 从本地 zip 资源包手动导入（绕过 GitHub 下载，供网络受限用户使用）。
     *
     * 约定格式：zip 内**平铺无目录**，只含 4 个 ONNX：`enc_p.onnx` / `dp.onnx` / `flow.onnx` /
     * `dec.onnx`（原生库已随 APK 分发，资源包不再携带 so；旧资源包里多余的 so 会被跳过）。
     *
     * 兼容打包时误嵌套子文件夹的情况：根级没有资源文件时，自动到子目录查找
     * （最多 2 层），取第一个命中的资源所在目录作为基准，其余目录忽略。
     *
     * 逐文件 `.part` 临时写盘后原子改名（与 [download] 一致，中断不留半文件）；
     * 完成后 [refreshState]，缺件/失败进 [TtsModelState.Error] 并列出缺项。
     */
    suspend fun importFromZip(uri: Uri): Result<String> = withContext(Dispatchers.IO) {
        _state.value = TtsModelState.Importing
        try {
            val resolver = context.contentResolver
            val stream = resolver.openInputStream(uri)
                ?: return@withContext Result.failure(IllegalStateException("无法读取所选文件"))

            // 第一遍：列出全部条目，确定资源所在基准目录（根级优先，最多下探 2 层）
            val entries = ZipInputStream(stream).use { zis ->
                buildList {
                    while (true) {
                        val entry = zis.nextEntry ?: break
                        if (!entry.isDirectory) add(entry.name)
                        zis.closeEntry()
                    }
                }
            }
            if (entries.isEmpty()) {
                return@withContext Result.failure(IllegalStateException("zip 为空或无法解析"))
            }
            val expected = detectPackFiles(entries)   // 识别包格式（zh 四件 / en 两件）
            val baseDir = resolveBaseDir(entries, expected)   // "" = 根级平铺
            val resolve = { name: String ->
                val rel = name.removePrefix(if (baseDir.isEmpty()) "" else "$baseDir/")
                if (rel.contains('/')) null else rel
            }

            // 写入目标：先清理本包对应的旧文件再解压，防止残留半套模型；
            // 另一语种的包不动（中英两套模型并存，导入匆称覆盖）
            modelDir.mkdirs()
            modelDir.listFiles()?.forEach { if (it.isFile && it.name in expected) it.delete() }

            val seenModels = mutableSetOf<String>()
            val maxEntrySize = 256L * 1024 * 1024   // 单条目上限（zip 炸弹粗防御）

            resolver.openInputStream(uri).use { input ->
                val zis = ZipInputStream(input)
                val buf = ByteArray(64 * 1024)
                while (true) {
                    val entry = zis.nextEntry ?: break
                    val name = entry.name
                    if (entry.isDirectory) { zis.closeEntry(); continue }
                    val rel = resolve(name) ?: run { zis.closeEntry(); continue }

                    if (rel in expected) {
                        writeEntry(zis, File(modelDir, rel), maxEntrySize, buf)
                        seenModels.add(rel)
                    }
                    // 其他条目（旧资源包里多余的 so 等）：跳过不解压
                    zis.closeEntry()
                }
            }

            val missing = expected.filterNot { it in seenModels }
            if (missing.isEmpty() && expected.first() == EN_ONNX_FILE) {
                validateEnglishPack()   // piper json 必须能解出音素表，坏包当导入失败
            }
            refreshState()
            when {
                missing.isNotEmpty() -> {
                    val msg = context.getString(
                        R.string.tts_model_zip_missing_fmt,
                        missing.joinToString(context.getString(R.string.common_list_separator))
                    )
                    _state.value = TtsModelState.Error(msg)
                    Result.failure(IllegalStateException(msg))
                }
                else -> {
                    Log.i(TAG, "zip 导入完成：${seenModels.size} 个文件")
                    Result.success(context.getString(R.string.tts_model_import_ok))
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "zip 导入失败", e)
            _state.value = TtsModelState.Error(e.message ?: context.getString(R.string.tts_model_import_failed))
            Result.failure(e)
        }
    }

    /**
     * 从全部条目里确定资源所在基准目录：根级有模型文件就用 ""，
     * 否则从第一层子目录开始，最多下探 2 层，取第一个命中的目录；找不到返回 ""。
     */
    /** 识别 zip 是哪类语言包：含 en_us.onnx 就是英文 piper 包，否则按中文四件包。 */
    private fun detectPackFiles(entries: List<String>): List<String> {
        val names = entries.map { it.substringAfterLast('/') }.toSet()
        return if (EN_ONNX_FILE in names) EN_REQUIRED_FILES else REQUIRED_MODEL_FILES
    }

    private fun resolveBaseDir(entries: List<String>, resourceFiles: List<String> = REQUIRED_MODEL_FILES): String {
        val candidateDirs = mutableListOf("")
        entries.map { it.substringBefore('/') }.filter { it.isNotEmpty() }.toSet()
            .forEach { candidateDirs.add(it) }
        // 第一层子目录的子目录（最多 2 层）
        entries.mapNotNull { e ->
            val parts = e.split('/')
            if (parts.size >= 3 && parts[0].isNotEmpty()) parts[0] + "/" + parts[1] else null
        }.toSet().forEach { candidateDirs.add(it) }

        for (dir in candidateDirs) {
            val prefix = if (dir.isEmpty()) "" else "$dir/"
            val hasResource = entries.any { name ->
                val rel = name.removePrefix(prefix)
                !rel.contains('/') && rel in resourceFiles
            }
            if (hasResource) return dir
        }
        return ""
    }

    /** 英文包就绪校验：json 必须含 phoneme_id_map 且 pad 为 id 0（与 piper 推理口径一致）。 */
    private fun validateEnglishPack() {
        val json = File(modelDir, EN_JSON_FILE)
        val ok = runCatching {
            val map = (kotlinx.serialization.json.Json.parseToJsonElement(json.readText())
                    as kotlinx.serialization.json.JsonObject)["phoneme_id_map"]
                    as kotlinx.serialization.json.JsonObject
            val pad = map["_"] as kotlinx.serialization.json.JsonArray
            (pad.first() as kotlinx.serialization.json.JsonPrimitive).content.toIntOrNull() == 0
        }.getOrDefault(false)
        if (!ok) throw IllegalStateException(context.getString(R.string.tts_model_zip_invalid_en))
    }

    /** 把当前 zip entry 逐块写入目标文件（`.part` 临时文件 + 原子改名）。 */
    private fun writeEntry(zis: ZipInputStream, target: File, maxSize: Long, buf: ByteArray) {
        target.parentFile?.mkdirs()
        val tmp = File(target.parentFile, target.name + ".part")
        tmp.outputStream().buffered().use { out ->
            var total = 0L
            while (true) {
                val n = zis.read(buf, 0, buf.size)
                if (n < 0) break
                total += n
                if (total > maxSize) throw IllegalStateException(context.getString(R.string.tts_model_file_too_large_fmt, target.name))
                out.write(buf, 0, n)
            }
        }
        if (target.exists()) target.delete()
        if (!tmp.renameTo(target)) throw IllegalStateException(context.getString(R.string.tts_model_write_failed_fmt, target.name))
    }

    /** 删除模型文件，释放空间；调用方负责随后关闭语音开关。 */
    suspend fun deleteModel() = withContext(Dispatchers.IO) {
        modelDir.deleteRecursively()
        refreshState()
        Log.i(TAG, "已删除 TTS 模型")
    }

    fun close() = client.close()
}
