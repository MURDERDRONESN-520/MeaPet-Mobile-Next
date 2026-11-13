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
 * TTS 模型（中文 VITS 4 个 ONNX ~73MB + 英文 Supertonic 7 件 ~263MB）的下载 / 校验 / 导入管理。
 *
 * ## 分发模型（不打进 APK，按需下载 / 本地 zip 导入以减小体积）
 * - 中文 4 个 ONNX（共 ~73MB）→ `filesDir/tts_model/`
 * - 英文 Supertonic 7 件（共 ~263MB）→ `filesDir/tts_model/supertonic/`
 *
 * ## 原生库加载
 * ONNX Runtime 原生库（libonnxruntime.so）随 AAR 打包进 APK（仅 arm64-v8a / armeabi-v7a，
 * 见 app/build.gradle.kts 的 abiFilters）。首次推理前 [ensureNativeLoaded] 经
 * `System.loadLibrary("onnxruntime")` 直接加载，无需下载。
 *
 * ## 配置
 * 远程地址经 BuildConfig 从 local.properties 注入到 AppConfig（`ttsModelBaseUrl`）。
 * 联调期可手动把文件推到 `filesDir/tts_model/` 跳过下载。
 *
 * ## 许可义务（分发方必读）
 * 英文 Supertonic 模型按 BigScience OpenRAIL-M 分发：**自托管下载目录或打 zip 导入包时，
 * 须随模型文件一并携带 `LICENSES/OpenRAIL-M.txt` 全文与 `NOTICE.md` 的署名**（Supertonic 一节）。
 */
class TtsModelManager(private val context: Context) {

    companion object {
        private const val TAG = "TtsModelManager"
        private const val MODEL_DIR = "tts_model"

        /** 必需模型文件名（4 件齐全才算中文模型就绪）。 */
        val REQUIRED_MODEL_FILES = listOf("enc_p.onnx", "dp.onnx", "flow.onnx", "dec.onnx")

        /**
         * 英文 Supertonic 包（i18n L5-G #179）：四图 ONNX + 配置/码点表/音色向量共 7 件，
         * 落在 `tts_model/supertonic/` 子目录（模型 ~263MB，许可 BigScience OpenRAIL-M，非 copyleft）。
         * 替代 piper/espeak 包以解除 GPL-3.0 依赖。
         */
        const val ST_DIR = "supertonic"
        const val ST_DURATION_PREDICTOR = "$ST_DIR/duration_predictor.onnx"
        const val ST_TEXT_ENCODER = "$ST_DIR/text_encoder.onnx"
        const val ST_VECTOR_ESTIMATOR = "$ST_DIR/vector_estimator.onnx"
        const val ST_VOCODER = "$ST_DIR/vocoder.onnx"
        const val ST_TTS_JSON = "$ST_DIR/tts.json"
        const val ST_UNICODE_INDEXER = "$ST_DIR/unicode_indexer.json"
        const val ST_VOICE_STYLE = "$ST_DIR/voice_styles/M1.json"
        const val ST_STYLE_TTL_KEY = "style_ttl"
        const val ST_STYLE_DP_KEY = "style_dp"

        /** 英文 Supertonic 包必需文件（七件齐全才算英文路线就绪）。 */
        val ST_REQUIRED_FILES = listOf(
            ST_DURATION_PREDICTOR,
            ST_TEXT_ENCODER,
            ST_VECTOR_ESTIMATOR,
            ST_VOCODER,
            ST_TTS_JSON,
            ST_UNICODE_INDEXER,
            ST_VOICE_STYLE
        )

        /** 英文包七件预期大小（字节，官方 OSS 文件实测）。 */
        val ST_EXPECTED_SIZES = mapOf(
            ST_DURATION_PREDICTOR to 1_500_789L,
            ST_TEXT_ENCODER to 27_348_373L,
            ST_VECTOR_ESTIMATOR to 132_471_364L,
            ST_VOCODER to 101_405_066L,
            ST_TTS_JSON to 8_645L,
            ST_UNICODE_INDEXER to 262_134L,
            ST_VOICE_STYLE to 421_053L
        )

        /** piper 时代遗留英文包文件（退役后一次性清理，防止 63MB 死重）。 */
        private val LEGACY_PIPER_FILES = listOf("en_us.onnx", "en_us.json")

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
        // 同一清理顺带删除已退役的 piper 英文包（en_us.*，63MB 死重；Supertonic 接管英文路线）。
        CoroutineScope(Dispatchers.IO).launch {
            runCatching { File(modelDir, "lib").deleteRecursively() }
            runCatching { LEGACY_PIPER_FILES.forEach { File(modelDir, it).delete() } }
        }
    }

    /** 中文模型 4 件是否已就绪。 */
    fun isModelReady(): Boolean = packReady(REQUIRED_MODEL_FILES)

    /** 英文 Supertonic 包（`supertonic/` 下七件）是否已就绪。 */
    fun isEnglishModelReady(): Boolean = packReady(ST_REQUIRED_FILES)

    private fun packReady(files: List<String>): Boolean =
        files.all { File(modelDir, it).let { f -> f.exists() && f.length() > 0 } }

    /**
     * [TtsModelState.Ready] 只看中文包（L5-G 起与英文包解耦）。
     *
     * 代价对账（禁忌 4）：旧口径"两包都齐才 Ready"在 piper 时代只多要 63MB，尚可接受；
     * Supertonic 包 263MB，若仍捆绑，纯中文用户会被挡在语音开关外——维持旧口径的拒绝理由即此。
     * 英文路线的就绪由 [isEnglishModelReady] 在 TtsManager 语种门控单独把关，UI 不受影响。
     */
    private fun allPacksReady(): Boolean = isModelReady()

    /** 模型就绪即可用（原生库随 APK 分发，无需单独下载）。 */
    fun isReady(): Boolean = isModelReady()

    /** 模型文件绝对路径（供 ONNX 引擎加载）。 */
    fun modelFile(name: String): File = File(modelDir, name)

    /** 启动/操作后按磁盘实际状态刷新状态流。 */
    fun refreshState() {
        _state.value = if (allPacksReady()) TtsModelState.Ready else TtsModelState.NotDownloaded
    }

    /**
     * 由 baseUrl 生成下载清单（中文 4 件 + 英文 Supertonic 7 件）。baseUrl 为空返回空列表（未配置）。
     * 约定：远端目录结构与本地相对路径一致（`$baseUrl/enc_p.onnx`、`$baseUrl/supertonic/vocoder.onnx` 等）。
     */
    fun buildDownloadFiles(baseUrl: String): List<ModelFile> {
        if (baseUrl.isBlank()) return emptyList()
        val base = baseUrl.trimEnd('/')
        val names = REQUIRED_MODEL_FILES + ST_REQUIRED_FILES
        val sizes = EXPECTED_SIZES + ST_EXPECTED_SIZES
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
     * 支持两类包（按条目自动识别）：
     * - 中文四件包：`enc_p.onnx` / `dp.onnx` / `flow.onnx` / `dec.onnx`
     * - 英文 Supertonic 七件包：`duration_predictor.onnx` / `text_encoder.onnx` /
     *   `vector_estimator.onnx` / `vocoder.onnx` / `tts.json` / `unicode_indexer.json` /
     *   `voice_styles/M1.json`（原生库已随 APK 分发，旧资源包里多余的 so 会被跳过）
     *
     * 条目匹配按**相对路径后缀**：zip 内平铺、带任意层目录、只带文件名均可
     * （如 `supertonic/voice_styles/M1.json`、`voice_styles/M1.json`、`M1.json` 都命中），
     * 命中后统一写到本包约定的本地相对路径。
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

            // 第一遍：列出全部条目，识别包类型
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
            val expected = detectPackFiles(entries)   // 中文四件 / 英文七件
            val matchRel = { name: String ->
                expected.firstOrNull { exp -> name == exp || name.endsWith("/$exp") || exp.endsWith("/$name") }
            }

            // 写入目标：先清理本包对应的旧文件再解压，防止残留半套模型；
            // 另一语种的包不动（中英两套模型并存，导入匆称覆盖）
            modelDir.mkdirs()
            expected.forEach { File(modelDir, it).delete() }

            val seenModels = mutableSetOf<String>()
            val maxEntrySize = 256L * 1024 * 1024   // 单条目上限（zip 炸弹粗防御）

            resolver.openInputStream(uri).use { input ->
                val zis = ZipInputStream(input)
                val buf = ByteArray(64 * 1024)
                while (true) {
                    val entry = zis.nextEntry ?: break
                    if (entry.isDirectory) { zis.closeEntry(); continue }
                    val rel = matchRel(entry.name) ?: run { zis.closeEntry(); continue }

                    if (rel !in seenModels) {
                        writeEntry(zis, File(modelDir, rel), maxEntrySize, buf)
                        seenModels.add(rel)
                    }
                    zis.closeEntry()
                }
            }

            val missing = expected.filterNot { it in seenModels }
            if (missing.isEmpty() && expected.first() == ST_DURATION_PREDICTOR) {
                validateEnglishPack()   // Supertonic 配置必须可解且采样率口径一致，坏包当导入失败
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

    /** 识别 zip 是哪类语言包：含 duration_predictor.onnx 就是英文 Supertonic 包，否则按中文四件包。 */
    private fun detectPackFiles(entries: List<String>): List<String> {
        val names = entries.map { it.substringAfterLast('/') }.toSet()
        return if (ST_DURATION_PREDICTOR.substringAfterLast('/') in names) ST_REQUIRED_FILES
        else REQUIRED_MODEL_FILES
    }

    /** 英文包就绪校验：tts.json 必须可解且 `ae.sample_rate` 为 44100（与播放器口径一致）。 */
    private fun validateEnglishPack() {
        val json = File(modelDir, ST_TTS_JSON)
        val ok = runCatching {
            val root = kotlinx.serialization.json.Json.parseToJsonElement(json.readText())
                    as kotlinx.serialization.json.JsonObject
            val ae = root["ae"] as kotlinx.serialization.json.JsonObject
            (ae["sample_rate"] as kotlinx.serialization.json.JsonPrimitive).content.toIntOrNull() == 44100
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
