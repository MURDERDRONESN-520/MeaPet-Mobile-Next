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

package com.meapet.mobile.tts.translation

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

/** fa-screen-translate 翻译模型导入状态。 */
sealed interface TranslationModelState {
    data object NotImported : TranslationModelState
    data object Importing : TranslationModelState
    data object Ready : TranslationModelState
    data class Error(val message: String) : TranslationModelState
}

/**
 * Hy-MT3 q4f16 ONNX 模型包的本地导入（口径同 PpOcrModelManager，零新依赖）。
 *
 * 五件套 → `filesDir/translation_model/`：
 * `model.onnx`（图）+ `model.onnx_data`（1.0GiB 权重）+ `tokenizer.json` +
 * `config.json` + `chat_template.jinja`（坑 #1：special token 从 tokenizer 抽）。
 *
 * DLC 包内平铺（无目录），兼容误嵌套子目录（下探 2 层）。`.part` 原子落盘、缺件报错。
 */
class TranslationModelManager(private val context: Context) {

    companion object {
        private const val TAG = "TranslationModelMgr"
        private const val MODEL_DIR = "translation_model"

        // 必须保留 HF 原始文件名：ONNX 图内记录的 external data 引用名是 model_q4f16.onnx_data，
        // 重命名会导致 ORT 加载时 "file_size: No such file or directory"（真机 2026-11-27 踩坑）。
        const val MODEL_GRAPH = "model_q4f16.onnx"
        const val MODEL_DATA = "model_q4f16.onnx_data"
        const val TOKENIZER = "tokenizer.json"
        const val CONFIG = "config.json"
        const val CHAT_TEMPLATE = "chat_template.jinja"

        val REQUIRED_MODEL_FILES = listOf(
            MODEL_GRAPH, MODEL_DATA, TOKENIZER, CONFIG, CHAT_TEMPLATE,
        )
    }

    private val modelDir: File by lazy { File(context.filesDir, MODEL_DIR) }

    private val _state = MutableStateFlow<TranslationModelState>(TranslationModelState.NotImported)
    val state: StateFlow<TranslationModelState> = _state.asStateFlow()

    init { refreshState() }

    fun isModelReady(): Boolean =
        REQUIRED_MODEL_FILES.all { File(modelDir, it).let { f -> f.exists() && f.length() > 0 } }

    fun modelFile(name: String): File = File(modelDir, name)
    fun modelDirPath(): String = modelDir.path

    fun refreshState() {
        _state.value = if (isModelReady()) TranslationModelState.Ready else TranslationModelState.NotImported
    }

    suspend fun importFromZip(uri: Uri): Result<String> = withContext(Dispatchers.IO) {
        _state.value = TranslationModelState.Importing
        try {
            val resolver = context.contentResolver
            val entries = resolver.openInputStream(uri)?.use { input ->
                buildList<String> {
                    ArchiveStream.openFor(resolver, uri, input).use { arch ->
                        while (true) {
                            val e = arch.nextEntry() ?: break
                            if (!e.isDirectory) add(e.name)
                            arch.closeEntry()
                        }
                    }
                }
            } ?: return@withContext Result.failure(IllegalStateException("无法读取所选文件"))
            if (entries.isEmpty()) {
                return@withContext Result.failure(IllegalStateException("zip 为空或无法解析"))
            }
            val baseDir = resolveBaseDir(entries)
            fun relOf(name: String): String? {
                val rel = name.removePrefix(if (baseDir.isEmpty()) "" else "$baseDir/")
                return if (rel.contains('/')) null else rel
            }

            // 定 3（人裁 2026-12-15）：第一遍枚举就定包型，写盘前判，不符直接拒收，
            // 不让别家/残缺文件落盘制造「报错了却就绪」。只指认包型，不列缺件清单。
            val present = entries.mapNotNull(::relOf).toSet()
            val missing = REQUIRED_MODEL_FILES.filterNot { it in present }
            val extra = present - REQUIRED_MODEL_FILES.toSet()
            if (missing.isNotEmpty() || extra.isNotEmpty()) {
                val msg = context.getString(R.string.settings_translation_import_wrong_pack_fmt)
                _state.value = TranslationModelState.Error(msg)
                return@withContext Result.failure(IllegalStateException(msg))
            }

            modelDir.mkdirs()
            modelDir.listFiles()?.forEach { if (it.isFile) it.delete() }

            val seen = mutableSetOf<String>()
            val maxEntrySize = 1500L * 1024 * 1024  // 1.0GiB 权重 + 余量
            resolver.openInputStream(uri).use { input ->
                // .use 套上：7z/rar 读口物化临时文件，close 才会删（见 AsrModelManager 注释）
                ArchiveStream.openFor(resolver, uri, input).use { arch ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val e = arch.nextEntry() ?: break
                        if (e.isDirectory) { arch.closeEntry(); continue }
                        val rel = relOf(e.name) ?: run { arch.closeEntry(); continue }
                        if (rel in REQUIRED_MODEL_FILES) {
                            writeEntry(arch, File(modelDir, rel), maxEntrySize, buf)
                            seen.add(rel)
                        }
                        arch.closeEntry()
                    }
                }
            }
            refreshState()
            if (_state.value == TranslationModelState.Ready) {
                Log.i(TAG, "翻译模型导入完成：${seen.size} 件")
                Result.success("导入成功")
            } else {
                val msg = context.getString(R.string.screen_model_import_incomplete)
                _state.value = TranslationModelState.Error(msg)
                Result.failure(IllegalStateException(msg))
            }
        } catch (e: Exception) {
            Log.e(TAG, "翻译模型导入失败", e)
            _state.value = TranslationModelState.Error(e.message ?: "翻译模型导入失败")
            Result.failure(e)
        }
    }

    /**
     * 删除模型目录。翻译引擎按次构造、用完即 close（`TranslationEngine.close()`），
     * 不像 OCR/VLM 那样有常驻引擎要先释放——同 ASR。
     */
    suspend fun deleteModel(): Boolean = withContext(Dispatchers.IO) {
        val ok = modelDir.deleteRecursively()
        refreshState()
        ok
    }

    private fun resolveBaseDir(entries: List<String>): String {
        if (entries.any { !it.contains('/') }) return ""
        val first = entries.first().substringBefore('/')
        return if (entries.all { it.startsWith("$first/") }) first else ""
    }

    private fun writeEntry(arch: ArchiveStream, target: File, maxSize: Long, buf: ByteArray) {
        var written = 0L
        val part = File(target.path + ".part")
        part.outputStream().use { out ->
            while (true) {
                val n = arch.read(buf)
                if (n < 0) break
                written += n
                if (written > maxSize) throw IllegalStateException("条目过大: ${target.name}")
                out.write(buf, 0, n)
            }
        }
        if (!part.renameTo(target)) throw IllegalStateException("落盘失败: ${target.name}")
    }
}
