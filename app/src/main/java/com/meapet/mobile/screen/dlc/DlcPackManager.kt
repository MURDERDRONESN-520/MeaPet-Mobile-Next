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
 * **分类判据（新增外部资源包先读）**：`docs/dlc/package-classification.md` 是本仓
 * DLC 包 vs 模型包的分类权威——DLC（可选能力、有 dlc.json、须有 DLC 页装载开关、
 * 可带 capabilities）vs 模型包（基础功能拆分、无声明、无 capabilities、导入即用）。
 * 本类只服务 DLC 包；模型包不走这里。
 *
 * 包形状（人 2026-11-15 裁：平铺模型文件 + 包内 manifest）：zip 里**平铺**放着两路模型文件，
 * 外加一份 `dlc.json` 声明文件。声明必须存在——后续真正意义上的 DLC 的相关代码不在本体里，
 * 包里没有声明文件就无从知道"这是什么包、该交给谁"。
 *
 * 导入本体不走这里：OCR 三件与 SmolVLM 四件各自由 [PpOcrModelManager.importFromZip] /
 * [SmolVlmModelManager.importFromZip] 落盘，语义嵌入两件（model_int8.onnx + tokenizer.json）
 * 走 [com.meapet.mobile.knowledge.embedding.EmbeddingModelManager.importFromZip]——
 * 它们都只解压自己认得的文件名、多余条目一律跳过，所以同一个 zip 喂几家各取所需，
 * 各家的落盘逻辑零改动。这里只做**包级四件事**：读 `dlc.json`、验版本、验包 id、验声明文件都在，
 * 然后按包 id 分发。
 *
 * ## 声明文件契约（data-forward-conversion-module · 人裁 2026-11-23「声明文件要包含什么须文档开明」）
 * `dlc.json` 是 zip 内平铺的一份 JSON 声明，四字段：
 * | 字段 | 型 | 必填 | 语义 |
 * |---|---|---|---|
 * | `version` | Int | **是（无默认值）** | 包格式版本。读侧：不高于 [DLC_MANIFEST_VERSION] 放行，更高版本拒收并明说（与备份 manifest 同口径）；缺字段解析即败、不猜 |
 * | `id` | String | 是 | 包 id，分发键；未知 id 拒收（现值 `dlc-local-screen` / `dlc-embedding`） |
 * | `title` | String | 否 | 展示名 |
 * | `files` | List&lt;String&gt; | 是 | 包内应齐备的文件清单（声明文件自身除外）；缺文件拒收 |
 *
 * 包格式演进沿单向链补步（同数据前进承诺）；DLC 包 1.8.1 首次出端，生而干净，无旧包兼容负担。
 * 模型文件本身不在格式演进范围——那是装载校验，不是数据转换。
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

        /** 小工具声明包 id（toolbox-dlc-pack：轻量声明包，导入即注册能力，无大模型文件）。 */
        const val ID_TOOLBOX = "dlc-toolbox"

        /** fa-asr 端侧语音识别模型包 id（Paraformer-zh-small， sherpa-onnx OfflineRecognizer 用）。 */
        const val ID_ASR = "dlc-asr"

        /** fa-screen-translate 端侧翻译模型包 id（Hy-MT3 q4f16 ONNX）。 */
        const val ID_TRANSLATION = "dlc-translation"

        /**
         * ASR 模型包必需文件（fa-asr，对齐 FloatingAssistant 实测选型）：
         * 两档权重均名 `model.int8.onnx`，配 `tokens.txt`；目录名区分档位。
         * 具体落盘布局在 AsrModelManager 落地时按 reference 核对后再定——此处仅占位防误用。
         */
        val ASR_REQUIRED_FILES = listOf(
            "model.int8.onnx", "tokens.txt",
            "silero_vad.onnx",   // 步骤4 VAD 判停用（643,854 B）
        )

        /** 当前读侧支持的 `dlc.json` 包格式版本（写侧同值）。 */
        const val DLC_MANIFEST_VERSION = 1

        /** 版本闸（纯函数便于 JVM 单测）：不高于支持值放行，更高拒收并明说。 */
        internal fun checkManifestVersion(version: Int) {
            if (version > DLC_MANIFEST_VERSION) {
                error(
                    "DLC 包格式版本 $version 比本应用支持的最高版本 " +
                        "$DLC_MANIFEST_VERSION 新，请升级应用后再导入"
                )
            }
        }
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
    /** 已知包 id → 必需文件清单。新增 id 必须同时登记常量、本表与分发分支（契约测试钉死）。 */
    internal val requiredByPack: Map<String, List<String>> = mapOf(
        ID_LOCAL_SCREEN to
            (com.meapet.mobile.screen.ocr.PpOcrModelManager.REQUIRED_MODEL_FILES +
                com.meapet.mobile.screen.vision.SmolVlmModelManager.REQUIRED_MODEL_FILES),
        ID_EMBEDDING to com.meapet.mobile.knowledge.embedding.EmbeddingModelManager.REQUIRED_MODEL_FILES,
        // 小工具是声明包：复用人已有引擎、无模型文件，required 为空（仅凭 dlc.json 注册能力）
        ID_TOOLBOX to emptyList(),
        // fa-asr：Paraformer + VAD 三件套（model.int8.onnx / tokens.txt / silero_vad.onnx）
        ID_ASR to ASR_REQUIRED_FILES,
        ID_TRANSLATION to com.meapet.mobile.tts.translation.TranslationModelManager.REQUIRED_MODEL_FILES,
    )

    /**
     * 包级导入：读声明 → 验 id 与文件齐全 → 按包 id 分发落盘。
     * [ocrImport] / [vlmImport] / [embeddingImport] 由调用方注入各模型管理器的
     * `importFromZip`，包级与模型级两层互不 import 对方；[toolboxImport] 由调用方注入
     * 能力注册动作（小工具声明包，无模型文件）。
     */
    suspend fun importPack(
        uri: Uri,
        ocrImport: suspend (Uri) -> Result<String>,
        vlmImport: suspend (Uri) -> Result<String>,
        embeddingImport: suspend (Uri) -> Result<String>,
        toolboxImport: (List<String>) -> Result<Unit> = { Result.success(Unit) },
        asrImport: suspend (Uri) -> Result<String> = { Result.failure(IllegalStateException("ASR 导入回调未接")) },
        translationImport: suspend (Uri) -> Result<String> = { Result.failure(IllegalStateException("翻译导入回调未接")) },
    ): Result<String> = withContext(Dispatchers.IO) {
        _busy.value = true
        try {
            runCatching {
                val manifest = readManifest(uri)
                checkManifestVersion(manifest.version)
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
                    ID_TOOLBOX -> {
                        // 声明包：无模型文件，只把声明的能力 id 注册进能力表
                        val reg = toolboxImport(manifest.capabilities)
                        if (reg.isFailure) throw reg.exceptionOrNull() ?: error("小工具能力注册失败")
                        manifest.title
                    }
                    ID_ASR -> {
                        val asr = asrImport(uri)
                        if (asr.isFailure) throw asr.exceptionOrNull() ?: error("ASR 资源导入失败")
                        manifest.title
                    }
                    ID_TRANSLATION -> {
                        val tr = translationImport(uri)
                        if (tr.isFailure) throw tr.exceptionOrNull() ?: error("翻译资源导入失败")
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

/**
 * `dlc.json` 的形状。四字段：第几版、是什么、叫什么、里面有什么。
 * [version] 必填无默认——包里没写版本就无从按契约升级，解析当场失败，不猜。
 */
@Serializable
data class DlcManifest(
    /** 包格式版本。读侧：不高于支持值放行、更高拒收（口径见 [DlcPackManager] 类注）。 */
    val version: Int,
    /** 包 id。分发按它来；未知 id 拒收。 */
    val id: String,
    /** 展示名。 */
    val title: String = "",
    /** 包内文件清单（声明文件自身除外）。 */
    val files: List<String> = emptyList(),
    /** 小工具声明包专用：包内声明的能力 id 列表（只注册 app 认识的 id，见 ToolboxCapabilityCatalog）。 */
    val capabilities: List<String> = emptyList(),
)
