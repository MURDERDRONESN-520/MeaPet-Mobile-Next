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

package com.meapet.mobile.vision.engine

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

/** 本地识图模型（SmolVLM2-256M int8 三件套 + 词表）的导入状态。 */
sealed interface SmolVlmModelState {
    data object NotImported : SmolVlmModelState
    data object Importing : SmolVlmModelState
    data object Ready : SmolVlmModelState
    data class Error(val message: String) : SmolVlmModelState
}

/**
 * 本地识图模型的**本地 zip 导入**管理（口径同 PP-OCR：不下载、不打进 APK）。
 *
 * 四件资源 → `filesDir/vision_model/`：
 * `vision_encoder_int8.onnx`（94MB）、`decoder_model_merged_int8.onnx`（137MB）、
 * `embed_tokens_int8.onnx`（28MB）、`tokenizer.json`（3.5MB）。合计约 262MB。
 */
class SmolVlmModelManager(private val context: Context) {

    companion object {
        private const val TAG = "SmolVlmModelMgr"
        private const val MODEL_DIR = "vision_model"

        const val VISION_ENCODER = "vision_encoder_int8.onnx"
        const val DECODER = "decoder_model_merged_int8.onnx"
        const val EMBED_TOKENS = "embed_tokens_int8.onnx"
        const val TOKENIZER = "tokenizer.json"

        val REQUIRED_MODEL_FILES = listOf(VISION_ENCODER, DECODER, EMBED_TOKENS, TOKENIZER)
    }

    private val modelDir: File by lazy { File(context.filesDir, MODEL_DIR) }

    private val _state = MutableStateFlow<SmolVlmModelState>(SmolVlmModelState.NotImported)
    val state: StateFlow<SmolVlmModelState> = _state.asStateFlow()

    @Volatile
    private var nativeLoaded = false

    init {
        refreshState()
    }

    fun isModelReady(): Boolean =
        REQUIRED_MODEL_FILES.all { File(modelDir, it).let { f -> f.exists() && f.length() > 0 } }

    fun modelFile(name: String): File = File(modelDir, name)

    fun refreshState() {
        _state.value = if (isModelReady()) SmolVlmModelState.Ready else SmolVlmModelState.NotImported
    }

    @Synchronized
    fun ensureNativeLoaded() {
        if (nativeLoaded) return
        System.loadLibrary("onnxruntime")
        nativeLoaded = true
        Log.i(TAG, "ONNX Runtime 原生库已加载（本地识图）")
    }

    /** 同 [com.meapet.mobile.vision.ocr.PpOcrModelManager.importFromZip]：两趟解压、`.part` 原子落盘、缺件报错。 */
    suspend fun importFromZip(uri: Uri): Result<String> = withContext(Dispatchers.IO) {
        _state.value = SmolVlmModelState.Importing
        try {
            val resolver = context.contentResolver
            val entries: List<String> = resolver.openInputStream(uri)?.use { input ->
                val names = ArrayList<String>()
                ArchiveStream.openFor(resolver, uri, input).use { arch ->
                    while (true) {
                        val entry = arch.nextEntry() ?: break
                        if (!entry.isDirectory) names.add(entry.name)
                        arch.closeEntry()
                    }
                }
                names
            } ?: return@withContext Result.failure(IllegalStateException("无法读取所选文件"))

            if (entries.isEmpty()) {
                return@withContext Result.failure(IllegalStateException("zip 为空或无法解析"))
            }
            val baseDir = resolveBaseDir(entries)

            // 定 3（人裁 2026-12-15）：第一遍枚举就定包型，写盘前判，不符直接拒收，
            // 不让别家/残缺文件落盘制造「报错了却就绪」。只指认包型，不列缺件清单。
            val present = entries.mapNotNull { name ->
                val rel = name.removePrefix(if (baseDir.isEmpty()) "" else "$baseDir/")
                if (rel.contains('/')) null else rel
            }.toSet()
            val missing = REQUIRED_MODEL_FILES.filterNot { it in present }
            val extra = present - REQUIRED_MODEL_FILES.toSet()
            if (missing.isNotEmpty() || extra.isNotEmpty()) {
                val msg = context.getString(R.string.settings_vision_import_wrong_pack_fmt)
                _state.value = SmolVlmModelState.Error(msg)
                return@withContext Result.failure(IllegalStateException(msg))
            }

            modelDir.mkdirs()
            modelDir.listFiles()?.forEach { if (it.isFile) it.delete() }

            val seen = mutableSetOf<String>()
            val maxEntrySize = 512L * 1024 * 1024
            resolver.openInputStream(uri)?.use { input ->
                // .use 套上：7z/rar 读口物化临时文件，close 才会删（见 AsrModelManager 注释）
                ArchiveStream.openFor(resolver, uri, input).use { arch ->
                    val buf = ByteArray(128 * 1024)
                    while (true) {
                        val entry = arch.nextEntry() ?: break
                        if (entry.isDirectory) { arch.closeEntry(); continue }
                        val rel = entry.name.removePrefix(if (baseDir.isEmpty()) "" else "$baseDir/")
                        if (!rel.contains('/') && rel in REQUIRED_MODEL_FILES) {
                            writeEntry(arch, File(modelDir, rel), maxEntrySize, buf)
                            seen.add(rel)
                        }
                        arch.closeEntry()
                    }
                }
            }

            refreshState()
            if (_state.value == SmolVlmModelState.Ready) {
                    Log.i(TAG, "识图模型导入完成：${seen.size} 件")
                    Result.success("导入成功")
            } else {
                val msg = context.getString(R.string.screen_model_import_incomplete)
                _state.value = SmolVlmModelState.Error(msg)
                Result.failure(IllegalStateException(msg))
            }
        } catch (e: Exception) {
            Log.e(TAG, "识图模型导入失败", e)
            _state.value = SmolVlmModelState.Error(e.message ?: context.getString(R.string.screen_model_import_failed))
            Result.failure(e)
        }
    }

    fun deleteModel(): Boolean {
        val ok = modelDir.deleteRecursively()
        refreshState()
        return ok
    }

    private fun resolveBaseDir(entries: List<String>): String {
        val candidates = mutableListOf("")
        entries.map { it.substringBefore('/') }.filter { it.isNotEmpty() }.distinct().forEach { candidates.add(it) }
        for (dir in candidates) {
            val prefix = if (dir.isEmpty()) "" else "$dir/"
            if (entries.any { name -> name.removePrefix(prefix).let { !it.contains('/') && it in REQUIRED_MODEL_FILES } }) {
                return dir
            }
        }
        return ""
    }

    private fun writeEntry(arch: ArchiveStream, target: File, maxBytes: Long, buf: ByteArray) {
        val part = File(target.parentFile, "${target.name}.part")
        var total = 0L
        part.outputStream().use { out ->
            while (true) {
                val n = arch.read(buf)
                if (n <= 0) break
                total += n
                if (total > maxBytes) throw IllegalStateException("条目过大：${target.name}")
                out.write(buf, 0, n)
            }
        }
        if (!part.renameTo(target)) {
            part.copyTo(target, overwrite = true)
            part.delete()
        }
    }
}
