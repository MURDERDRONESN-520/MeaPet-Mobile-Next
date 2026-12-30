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

package com.meapet.mobile.knowledge.embedding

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

/** 语义嵌入模型（Qwen3-Embedding-0.6B int8 + 词表）的导入状态。 */
sealed interface EmbeddingModelState {
    data object NotImported : EmbeddingModelState
    data object Importing : EmbeddingModelState
    data object Ready : EmbeddingModelState
    data class Error(val message: String) : EmbeddingModelState
}

/**
 * 语义嵌入模型的**本地 zip 导入**管理（口径同 PP-OCR / SmolVLM：不下载、不打进 APK、永不出端）。
 *
 * 两件资源 → `filesDir/embedding_model/`：
 * `model_int8.onnx`（613MB，int8 档单文件、无外部数据——探针轮裁决，fp16 出局不回头）、
 * `tokenizer.json`（11.4MB，词表与预切分正则都从它解析，也是 BpeTokenizer 的唯一装置）。
 *
 * zip 形状与识屏包一致：平铺模型文件，只解压自己认得的文件名、多余条目一律跳过
 * （各家各导各的，同一个 zip 喂多家各取所需也仍能落对——包级容器已随 dlc-as-plain-import 退役）。
 * 落盘 `.part` 原子改名、缺件报错，照 [com.meapet.mobile.vision.engine.SmolVlmModelManager]。
 * 条目上限提到 1GiB：613MB 的模型过不了识屏包那顶 512MB 的帽。
 */
class EmbeddingModelManager(private val context: Context) {

    companion object {
        private const val TAG = "EmbeddingModelMgr"
        private const val MODEL_DIR = "embedding_model"

        const val MODEL = "model_int8.onnx"
        const val TOKENIZER = "tokenizer.json"

        val REQUIRED_MODEL_FILES = listOf(MODEL, TOKENIZER)
    }

    private val modelDir: File by lazy { File(context.filesDir, MODEL_DIR) }

    private val _state = MutableStateFlow<EmbeddingModelState>(EmbeddingModelState.NotImported)
    val state: StateFlow<EmbeddingModelState> = _state.asStateFlow()

    @Volatile
    private var nativeLoaded = false

    init {
        refreshState()
    }

    fun isModelReady(): Boolean =
        REQUIRED_MODEL_FILES.all { File(modelDir, it).let { f -> f.exists() && f.length() > 0 } }

    fun modelFile(name: String): File = File(modelDir, name)

    fun refreshState() {
        _state.value = if (isModelReady()) EmbeddingModelState.Ready else EmbeddingModelState.NotImported
    }

    @Synchronized
    fun ensureNativeLoaded() {
        if (nativeLoaded) return
        System.loadLibrary("onnxruntime")
        nativeLoaded = true
        Log.i(TAG, "ONNX Runtime 原生库已加载（语义嵌入）")
    }

    /** 照 SmolVlmModelManager.importFromZip：两趟解压、`.part` 原子落盘、缺件报错。 */
    suspend fun importFromZip(uri: Uri): Result<String> = withContext(Dispatchers.IO) {
        _state.value = EmbeddingModelState.Importing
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
                val msg = context.getString(R.string.settings_embedding_import_wrong_pack_fmt)
                _state.value = EmbeddingModelState.Error(msg)
                return@withContext Result.failure(IllegalStateException(msg))
            }

            modelDir.mkdirs()
            modelDir.listFiles()?.forEach { if (it.isFile) it.delete() }

            val seen = mutableSetOf<String>()
            val maxEntrySize = 1024L * 1024 * 1024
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
            if (_state.value == EmbeddingModelState.Ready) {
                    Log.i(TAG, "嵌入模型导入完成：${seen.size} 件")
                    Result.success("导入成功")
            } else {
                val msg = context.getString(R.string.screen_model_import_incomplete)
                _state.value = EmbeddingModelState.Error(msg)
                Result.failure(IllegalStateException(msg))
            }
        } catch (e: Exception) {
            Log.e(TAG, "嵌入模型导入失败", e)
            _state.value = EmbeddingModelState.Error(e.message ?: context.getString(R.string.screen_model_import_failed))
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
