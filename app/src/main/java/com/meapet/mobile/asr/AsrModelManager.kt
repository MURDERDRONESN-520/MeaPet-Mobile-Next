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

package com.meapet.mobile.asr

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

/** fa-asr 端侧识别模型导入状态。 */
sealed interface AsrModelState {
    data object NotImported : AsrModelState
    data object Importing : AsrModelState
    data object Ready : AsrModelState
    data class Error(val message: String) : AsrModelState
}

/**
 * fa-asr 模型包（`DLC-ASR.zip`）的本地 zip 导入管理（口径同 SmolVlmModelManager）。
 *
 * 三件套 → `filesDir/asr_model/`：
 * `model.int8.onnx`（Paraformer 74MB）、`tokens.txt`（75KB）、
 * `silero_vad.onnx`（643KB）。VAD 与 ASR 同包——都属"端侧语音识别"，不拆两包。
 */
class AsrModelManager(private val context: Context) {

    companion object {
        private const val TAG = "AsrModelMgr"
        const val MODEL_DIR = "asr_model"
        const val ASR_MODEL = "model.int8.onnx"
        const val TOKENS = "tokens.txt"
        const val VAD_MODEL = "silero_vad.onnx"
        val REQUIRED_FILES = listOf(ASR_MODEL, TOKENS, VAD_MODEL)
    }

    private val modelDir: File by lazy { File(context.filesDir, MODEL_DIR) }

    private val _state = MutableStateFlow<AsrModelState>(AsrModelState.NotImported)
    val state: StateFlow<AsrModelState> = _state.asStateFlow()

    init { refreshState() }

    fun isModelReady(): Boolean =
        REQUIRED_FILES.all { File(modelDir, it).let { f -> f.exists() && f.length() > 0 } }

    /** 模型目录路径（交 AsrEngine / VadSegmenter）。 */
    fun modelDirPath(): String = modelDir.path

    fun refreshState() {
        _state.value = if (isModelReady()) AsrModelState.Ready else AsrModelState.NotImported
    }

    /** 同 SmolVlm：两趟解压、只取认得的文件名、缺件报错。 */
    suspend fun importFromZip(uri: Uri): Result<String> = withContext(Dispatchers.IO) {
        _state.value = AsrModelState.Importing
        try {
            val resolver = context.contentResolver
            val entries = resolver.openInputStream(uri)?.use { input ->
                val names = ArrayList<String>()
                ArchiveStream.openFor(resolver, uri, input).use { arch ->
                    while (true) {
                        val e = arch.nextEntry() ?: break
                        if (!e.isDirectory) names.add(e.name)
                        arch.closeEntry()
                    }
                }
                names
            } ?: return@withContext Result.failure(IllegalStateException("无法读取所选文件"))
            if (entries.isEmpty()) {
                return@withContext Result.failure(IllegalStateException("zip 为空或无法解析"))
            }
            val baseDir = if (entries.size == 1 && entries[0].contains("/")) "" else {
                val first = entries.first().substringBefore('/')
                if (entries.all { it.startsWith("$first/") }) first else ""
            }

            // 定 3（人裁 2026-12-15）：第一遍枚举就定包型，写盘前判，不符直接拒收，
            // 不让别家/残缺文件落盘制造「报错了却就绪」。只指认包型，不列缺件清单。
            val present = entries.mapNotNull { name ->
                val rel = name.removePrefix(if (baseDir.isEmpty()) "" else "$baseDir/")
                if (rel.contains('/')) null else rel
            }.toSet()
            val missing = REQUIRED_FILES.filterNot { it in present }
            val extra = present - REQUIRED_FILES.toSet()
            if (missing.isNotEmpty() || extra.isNotEmpty()) {
                val msg = context.getString(R.string.settings_asr_import_wrong_pack_fmt)
                _state.value = AsrModelState.Error(msg)
                return@withContext Result.failure(IllegalStateException(msg))
            }

            modelDir.mkdirs()
            modelDir.listFiles()?.forEach { if (it.isFile) it.delete() }

            val seen = mutableSetOf<String>()
            val buf = ByteArray(128 * 1024)
            val maxEntrySize = 512L * 1024 * 1024
            resolver.openInputStream(uri)?.use { input ->
                // .use 必须套上：7z/rar 的读口物化了临时文件，close 才会删——第二趟循环
                // 每轮漏一个，cache 就被导入包撑爆。zip/tar/gz 无临时文件，close 幂等无害。
                ArchiveStream.openFor(resolver, uri, input).use { arch ->
                    while (true) {
                        val e = arch.nextEntry() ?: break
                        if (e.isDirectory) { arch.closeEntry(); continue }
                        val rel = e.name.removePrefix(if (baseDir.isEmpty()) "" else "$baseDir/")
                        if (!rel.contains('/') && rel in REQUIRED_FILES) {
                            writeEntry(arch, File(modelDir, rel), maxEntrySize, buf)
                            seen.add(rel)
                        }
                        arch.closeEntry()
                    }
                }
            }
            refreshState()
            if (_state.value == AsrModelState.Ready) {
                Log.i(TAG, "ASR 模型导入完成：${seen.size} 件")
                Result.success("导入成功")
            } else {
                val msg = context.getString(R.string.screen_model_import_incomplete)
                _state.value = AsrModelState.Error(msg)
                Result.failure(IllegalStateException(msg))
            }
        } catch (e: Exception) {
            Log.e(TAG, "ASR 模型导入失败", e)
            _state.value = AsrModelState.Error(e.message ?: "ASR 模型导入失败")
            Result.failure(e)
        }
    }

    /**
     * 删除模型目录并刷新状态。引擎侧没有常驻 session（`AsrController` 按次取 `modelDirPath()`），
     * 所以不需要先释放引擎——与 OCR/VLM 那两家的差别只在引擎是否长持有。
     */
    suspend fun deleteModel(): Boolean = withContext(Dispatchers.IO) {
        val ok = modelDir.deleteRecursively()
        refreshState()
        ok
    }

    private fun writeEntry(
        arch: ArchiveStream,
        target: File,
        maxSize: Long,
        buf: ByteArray,
    ) {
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
