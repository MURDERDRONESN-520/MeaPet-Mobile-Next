package com.meapet.mobile.screen.dlc

import android.content.Context
import android.net.Uri
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.util.zip.ZipInputStream

/**
 * 「本地识屏」DLC 包（`DLC-LocalScreen.zip`）的**包级导入**。
 *
 * 包形状（人 2026-11-15 裁：平铺模型文件 + 包内 manifest）：zip 里**平铺**放着两路模型文件，
 * 外加一份 `dlc.json` 声明文件。声明必须存在——后续真正意义上的 DLC 的相关代码不在本体里，
 * 包里没有声明文件就无从知道"这是什么包、该交给谁"。
 *
 * 导入本体不走这里：OCR 三件与 SmolVLM 四件各自由 [PpOcrModelManager.importFromZip] /
 * [SmolVlmModelManager.importFromZip] 落盘，语义嵌入两件（model_int8.onnx + tokenizer.json）
 * 走 [com.meapet.mobile.knowledge.embedding.EmbeddingModelManager.importFromZip]——
 * 它们都只解压自己认得的文件名、多余条目一律跳过，所以同一个 zip 喂几家各取所需，
 * 各家的落盘逻辑零改动。这里只做**包级三件事**：读 `dlc.json`、验包 id、验声明文件都在，
 * 然后按包 id 分发。
 */
class DlcPackManager(private val context: Context) {

    companion object {
        private const val TAG = "DlcPackManager"

        /** 包内声明文件名。 */
        const val MANIFEST = "dlc.json"

        /** 声明里的包 id 必须是它：内容对应本地识屏包。 */
        const val ID_LOCAL_SCREEN = "dlc-local-screen"

        /** 语义嵌入包 id（Qwen3-Embedding-0.6B int8 + tokenizer，rag-embedding-dlc-path）。 */
        const val ID_EMBEDDING = "dlc-embedding"
    }

    private val json = Json { ignoreUnknownKeys = true }

    /**
     * 包级导入是否进行中。选完文件**立刻**置位——读声明、开 SAF 流、验包到两路落盘
     * 整条链没跑完都算 busy；否则点 ＋ 到状态机进 Importing 之间有一段无反馈空窗
     * （人 2026-11-15 报：导入后加号不会立即变转圈）。
     */
    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy.asStateFlow()

    /** 各包 id 对应的"声明文件之外还应齐备的文件"。验包与 id 分发用。 */
    private val requiredByPack: Map<String, List<String>> = mapOf(
        ID_LOCAL_SCREEN to
            (com.meapet.mobile.screen.ocr.PpOcrModelManager.REQUIRED_MODEL_FILES +
                com.meapet.mobile.screen.vision.SmolVlmModelManager.REQUIRED_MODEL_FILES),
        ID_EMBEDDING to com.meapet.mobile.knowledge.embedding.EmbeddingModelManager.REQUIRED_MODEL_FILES,
    )

    /**
     * 包级导入：读声明 → 验 id 与文件齐全 → 按包 id 分发落盘。
     * [ocrImport] / [vlmImport] / [embeddingImport] 由调用方注入各模型管理器的
     * `importFromZip`，包级与模型级两层互不 import 对方。
     */
    suspend fun importPack(
        uri: Uri,
        ocrImport: suspend (Uri) -> Result<String>,
        vlmImport: suspend (Uri) -> Result<String>,
        embeddingImport: suspend (Uri) -> Result<String>,
    ): Result<String> = withContext(Dispatchers.IO) {
        _busy.value = true
        try {
            runCatching {
                val manifest = readManifest(uri)
                val required = requiredByPack[manifest.id]
                    ?: error("不是已知 DLC 包：${manifest.id}")
                val missing = required.filterNot { manifest.files.contains(it) }
                if (missing.isNotEmpty()) {
                    error("包内缺文件：${missing.joinToString("、")}")
                }
                manifest
            }.mapCatching { manifest ->
                when (manifest.id) {
                    ID_LOCAL_SCREEN -> {
                        val ocr = ocrImport(uri)
                        if (ocr.isFailure) throw ocr.exceptionOrNull() ?: error("OCR 资源导入失败")
                        val vlm = vlmImport(uri)
                        if (vlm.isFailure) throw vlm.exceptionOrNull() ?: error("识图资源导入失败")
                        manifest.title
                    }
                    ID_EMBEDDING -> {
                        val emb = embeddingImport(uri)
                        if (emb.isFailure) throw emb.exceptionOrNull() ?: error("嵌入资源导入失败")
                        manifest.title
                    }
                    else -> error("未知 DLC 包：${manifest.id}")
                }
            }.also { failureOr ->
                if (failureOr.isFailure) {
                    Log.e(TAG, "DLC 包导入失败", failureOr.exceptionOrNull())
                }
            }
        } finally {
            _busy.value = false
        }
    }

    private fun readManifest(uri: Uri): DlcManifest {
        context.contentResolver.openInputStream(uri)?.use { input ->
            ZipInputStream(input).use { zis ->
                while (true) {
                    val entry = zis.nextEntry ?: break
                    if (!entry.isDirectory && entry.name.substringAfterLast('/') == MANIFEST) {
                        val text = zis.readBytes().decodeToString()
                        zis.closeEntry()
                        return json.decodeFromString(DlcManifest.serializer(), text)
                    }
                    zis.closeEntry()
                }
            }
        } ?: error("无法读取所选文件")
        error("包内没有 $MANIFEST 声明文件")
    }
}

/** `dlc.json` 的形状。字段就这三个：是什么、叫什么、里面有什么。 */
@Serializable
data class DlcManifest(
    /** 包 id。分发按它来；未知 id 拒收。 */
    val id: String,
    /** 展示名。 */
    val title: String = "",
    /** 包内文件清单（声明文件自身除外）。 */
    val files: List<String> = emptyList(),
)
