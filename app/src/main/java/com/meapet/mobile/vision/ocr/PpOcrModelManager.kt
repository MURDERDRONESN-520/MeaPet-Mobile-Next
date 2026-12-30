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

package com.meapet.mobile.vision.ocr

import android.content.Context
import android.net.Uri
import android.util.Log
import com.meapet.mobile.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.io.File
import com.meapet.mobile.core.ArchiveStream

/**
 * PP-OCRv4 模型（det / rec / 字符字典三件）的**本地导入**管理。
 *
 * ## 分发口径（用户已裁：仅本地导入）
 * - 三件资源 → `filesDir/ocr_model/`：`ch_PP-OCRv4_det_infer.onnx`、
 *   `ch_PP-OCRv4_rec_infer.onnx`、`ppocr_keys_v1.txt`。
 * - **不做下载 URL、不打进 APK**——与 [com.meapet.mobile.tts.model.TtsModelManager] 的 zip 导入同一形状。
 *
 * ## 原生库加载
 * ONNX Runtime 原生库随 AAR 打进 APK（与 TTS 共享同一份 `libonnxruntime.so`）。首次推理前
 * [ensureNativeLoaded] 经 `System.loadLibrary("onnxruntime")` 加载；与 TTS 各调各的，第二次
 * `loadLibrary` 对同一库是幂等 no-op，互不干扰。
 *
 * 形状对齐 TTS：[state] 供设置页渲染，[importFromZip] 两趟解压、`.part` 原子落盘、缺件报错。
 */
class PpOcrModelManager(private val context: Context) {

    companion object {
        private const val TAG = "PpOcrModelManager"
        private const val MODEL_DIR = "ocr_model"

        /** 必需资源文件名（三件齐全才算模型就绪）。 */
        val REQUIRED_MODEL_FILES = listOf(
            "ch_PP-OCRv4_det_infer.onnx",
            "ch_PP-OCRv4_rec_infer.onnx",
            "ppocr_keys_v1.txt"
        )
    }

    private val modelDir: File by lazy { File(context.filesDir, MODEL_DIR) }

    private val _state = MutableStateFlow<PpOcrModelState>(PpOcrModelState.NotImported)
    val state: StateFlow<PpOcrModelState> = _state.asStateFlow()

    @Volatile
    private var nativeLoaded = false

    init {
        refreshState()
    }

    /** 三件资源是否都已落盘且非空。 */
    fun isModelReady(): Boolean =
        REQUIRED_MODEL_FILES.all { File(modelDir, it).let { f -> f.exists() && f.length() > 0 } }

    fun isReady(): Boolean = isModelReady()

    /** 资源绝对路径（供引擎加载）。 */
    fun modelFile(name: String): File = File(modelDir, name)

    /** 按磁盘实际状态刷新状态流。 */
    fun refreshState() {
        _state.value = if (isReady()) PpOcrModelState.Ready else PpOcrModelState.NotImported
    }

    /**
     * 确保 ONNX Runtime 原生库已加载（首次推理前调用）。幂等、线程安全。
     * 与 TTS 各自持有一份 `nativeLoaded` 标志，但底层 `loadLibrary` 全局幂等。
     */
    @Synchronized
    fun ensureNativeLoaded() {
        if (nativeLoaded) return
        System.loadLibrary("onnxruntime")
        nativeLoaded = true
        Log.i(TAG, "ONNX Runtime 原生库已从 APK 加载（OCR）")
    }

    /**
     * 从本地 zip 资源包导入三件 PP-OCRv4 资源。
     *
     * 约定：zip 内**平铺**（无目录）只含 `REQUIRED_MODEL_FILES`；兼容误嵌套子目录（最多下探 2 层，
     * 取首个命中资源所在目录为基准）。逐文件 `.part` 临时写盘后原子改名；完成后 [refreshState]，
     * 缺件/失败进 [PpOcrModelState.Error] 并列出缺项。多余条目（so、其它 onnx 等）一律跳过不解压。
     */
    suspend fun importFromZip(uri: Uri): Result<String> = withContext(Dispatchers.IO) {
        _state.value = PpOcrModelState.Importing
        try {
            val resolver = context.contentResolver
            val stream = resolver.openInputStream(uri)
                ?: return@withContext Result.failure(IllegalStateException("无法读取所选文件"))

            // 第一遍：枚举条目，确定资源所在基准目录（根级优先，最多下探 2 层）
            val entries = ArchiveStream.openFor(resolver, uri, stream).use { arch ->
                buildList {
                    while (true) {
                        val entry = arch.nextEntry() ?: break
                        if (!entry.isDirectory) add(entry.name)
                        arch.closeEntry()
                    }
                }
            }
            if (entries.isEmpty()) {
                return@withContext Result.failure(IllegalStateException("zip 为空或无法解析"))
            }
            val baseDir = resolveBaseDir(entries)
            val resolve = { name: String ->
                val rel = name.removePrefix(if (baseDir.isEmpty()) "" else "$baseDir/")
                if (rel.contains('/')) null else rel
            }

            // 定 3（人裁 2026-12-15）：第一遍枚举就能定包型——只在写盘**之前**判，不符就直接
            // 拒收，绝不让别家/残缺文件落盘制造「报错了却就绪」的假象。present = 包内平铺文件全集。
            val present = entries.mapNotNull(resolve).toSet()
            val missing = REQUIRED_MODEL_FILES.filterNot { it in present }
            val extra = present - REQUIRED_MODEL_FILES.toSet()
            if (missing.isNotEmpty() || extra.isNotEmpty()) {
                // 只指认包型，不列缺件清单（列文件名是 DLC「按包内容认能力」的残留）。
                val msg = context.getString(R.string.settings_ocr_import_wrong_pack_fmt)
                _state.value = PpOcrModelState.Error(msg)
                return@withContext Result.failure(IllegalStateException(msg))
            }

            // 包型合格才清旧文件再解压，防止残留半套模型
            modelDir.mkdirs()
            modelDir.listFiles()?.forEach { if (it.isFile) it.delete() }

            val seen = mutableSetOf<String>()
            val maxEntrySize = 256L * 1024 * 1024   // 单条目上限（zip 炸弹粗防御）

            resolver.openInputStream(uri).use { input ->
                // .use 套上：7z/rar 读口物化临时文件，close 才会删（见 AsrModelManager 注释）
                ArchiveStream.openFor(resolver, uri, input).use { arch ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val entry = arch.nextEntry() ?: break
                        if (entry.isDirectory) { arch.closeEntry(); continue }
                        val rel = resolve(entry.name) ?: run { arch.closeEntry(); continue }
                        if (rel in REQUIRED_MODEL_FILES) {
                            writeEntry(arch, File(modelDir, rel), maxEntrySize, buf)
                            seen.add(rel)
                        }
                        arch.closeEntry()
                    }
                }
            }

            refreshState()
            if (_state.value == PpOcrModelState.Ready) {
                Log.i(TAG, "zip 导入完成：${seen.size} 件资源")
                Result.success("导入成功")
            } else {
                val msg = context.getString(R.string.screen_model_import_incomplete)
                _state.value = PpOcrModelState.Error(msg)
                Result.failure(IllegalStateException(msg))
            }
        } catch (e: Exception) {
            Log.e(TAG, "zip 导入失败", e)
            _state.value = PpOcrModelState.Error(e.message ?: context.getString(R.string.screen_model_import_failed))
            Result.failure(e)
        }
    }

    /** 基准目录：根级有资源用 ""，否则从第一层子目录起最多下探 2 层，取首个命中；找不到返回 ""。 */
    private fun resolveBaseDir(entries: List<String>): String {
        val candidates = mutableListOf("")
        entries.map { it.substringBefore('/') }.filter { it.isNotEmpty() }.distinct()
            .forEach { candidates.add(it) }
        entries.mapNotNull { e ->
            val parts = e.split('/')
            if (parts.size >= 3 && parts[0].isNotEmpty()) parts[0] + "/" + parts[1] else null
        }.distinct().forEach { candidates.add(it) }

        for (dir in candidates) {
            val prefix = if (dir.isEmpty()) "" else "$dir/"
            val hit = entries.any { name ->
                val rel = name.removePrefix(prefix)
                !rel.contains('/') && rel in REQUIRED_MODEL_FILES
            }
            if (hit) return dir
        }
        return ""
    }

    /** 把当前归档 entry 逐块写入目标文件（`.part` 临时 + 原子改名）。 */
    private fun writeEntry(arch: ArchiveStream, target: File, maxSize: Long, buf: ByteArray) {
        target.parentFile?.mkdirs()
        val tmp = File(target.parentFile, target.name + ".part")
        tmp.outputStream().buffered().use { out ->
            var total = 0L
            while (true) {
                val n = arch.read(buf, 0, buf.size)
                if (n < 0) break
                total += n
                if (total > maxSize) throw IllegalStateException("文件过大：${target.name}")
                out.write(buf, 0, n)
            }
        }
        if (target.exists()) target.delete()
        if (!tmp.renameTo(target)) throw IllegalStateException("落盘失败：${target.name}")
    }

    /** 逐行读字符字典。**必须收进末行**（该字典末行无换行符）。 */
    fun readDict(): List<String> =
        REQUIRED_MODEL_FILES.last().let { name ->
            val f = modelFile(name)
            if (!f.isFile) emptyList() else f.readLines()
        }

    /** 删除模型资源，释放空间。 */
    suspend fun deleteModel() = withContext(Dispatchers.IO) {
        modelDir.deleteRecursively()
        refreshState()
        Log.i(TAG, "已删除 OCR 模型")
    }
}

/** OCR 模型导入状态（对齐 TTS 的 sealed 形态，去掉下载态）。 */
sealed interface PpOcrModelState {
    /** 未导入三件资源。 */
    data object NotImported : PpOcrModelState

    /** 正在从本地 zip 导入。 */
    data object Importing : PpOcrModelState

    /** 三件齐备，可用。 */
    data object Ready : PpOcrModelState

    /** 导入失败。 */
    data class Error(val message: String) : PpOcrModelState
}
