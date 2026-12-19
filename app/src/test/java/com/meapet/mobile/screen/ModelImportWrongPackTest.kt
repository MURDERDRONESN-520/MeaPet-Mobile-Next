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

package com.meapet.mobile.screen

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import com.meapet.mobile.R
import com.meapet.mobile.asr.AsrModelManager
import com.meapet.mobile.asr.AsrModelState
import com.meapet.mobile.knowledge.embedding.EmbeddingModelManager
import com.meapet.mobile.knowledge.embedding.EmbeddingModelState
import com.meapet.mobile.screen.ocr.PpOcrModelManager
import com.meapet.mobile.screen.ocr.PpOcrModelState
import com.meapet.mobile.screen.vision.SmolVlmModelManager
import com.meapet.mobile.screen.vision.SmolVlmModelState
import com.meapet.mobile.tts.translation.TranslationModelManager
import com.meapet.mobile.tts.translation.TranslationModelState
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.mockito.Answers
import org.mockito.kotlin.any
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever
import java.io.File
import java.io.FileInputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * 定 3（dlc-as-plain-import）的报错口径（人裁 2026-12-15 终版）：包型不符时**只说
 * 「这个 zip 不是〈功能名〉模型包」，不列缺件清单**——列文件名正是 DLC「按包内容认能力」
 * 的残留，用户也不需要靠一串文件名自己猜该导哪种。两种不符都走这一句：
 * ① 缺件（OCR 包喂识图入口）；② 件齐但混进别家文件（旧 `DLC-LocalScreen.zip` 的形状，
 * OCR 3 + VLM 4 混一包，喂任一家都「不缺件」、必须靠 `extra` 才能拒收）。
 *
 * 分两层钉，各自用仓内既有手法：
 *
 * 1. 分支层（纯 JVM mock Context + 真 zip，照 `TtsModelManagerTest`）：钉两种不符都走专用
 *    wrong_pack 串、不是兜底 `screen_model_import_incomplete`，状态落 Error、失败不留半套。
 * 2. 文案层（读 res 源文件，照 `BackupImportEggTest.stringsOf`）：钉三语五条串的形状——
 *    只指认包型、无占位符、不带缺件清单。
 *
 * 为什么不用 Robolectric 真资源（实测过，2026-12-15）：本仓 `app/build.gradle.kts` 的
 * `testOptions.unitTests` 有意不开 `isIncludeAndroidResources`（那里记着 2026-12-13 的
 * 实测依据：开了之后 Robolectric 改读真 manifest，`MeaPetApplication.onCreate` 在单测里真跑，
 * 当场弄红 3 条 `Knowledge*MigrationTest` 与 `PetFormApplierTimingTest`）。探针读数：
 * `packageName=org.robolectric.default`，任何 `getString` 都抛 `NotFoundException`——manager
 * 的 `catch` 会把这句接住当成 Error.message，「报错口径」这一格就测不到。所以给 manager 喂
 * mock Context：`filesDir` 指临时目录、resolver 开真 zip 流、`getString` 从 res 源文件查表。
 */
class ModelImportWrongPackTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val zhStrings by lazy { stringsOf("values") }

    /** R 常量 → 串名，供 mock 的 getString 查表；同时钉 manager 用的是哪条串。 */
    private val stringIds: Map<Int, String> = mapOf(
        R.string.settings_ocr_import_wrong_pack_fmt to "settings_ocr_import_wrong_pack_fmt",
        R.string.settings_vision_import_wrong_pack_fmt to "settings_vision_import_wrong_pack_fmt",
        R.string.settings_embedding_import_wrong_pack_fmt to "settings_embedding_import_wrong_pack_fmt",
        R.string.settings_asr_import_wrong_pack_fmt to "settings_asr_import_wrong_pack_fmt",
        R.string.settings_translation_import_wrong_pack_fmt to "settings_translation_import_wrong_pack_fmt",
        R.string.screen_model_import_incomplete to "screen_model_import_incomplete",
        R.string.screen_model_import_failed to "screen_model_import_failed",
        R.string.common_list_separator to "common_list_separator",
    )

    /** 纯 JVM Context：getString 读真 res 文案并做 %1$s 格式化，resolver 每次开一份新 zip 流。 */
    private fun contextFor(zip: File): Context {
        val resolver = mock<ContentResolver>()
        whenever(resolver.openInputStream(any())).thenAnswer { FileInputStream(zip) }
        val ctx = mock<Context>(
            defaultAnswer = { inv ->
                if (inv.method.name == "getString") {
                    val id = inv.getArgument<Int>(0)
                    val name = stringIds[id]
                        ?: error("manager 用了预期之外的资源 id ${Integer.toHexString(id)}")
                    val template = zhStrings[name]
                        ?: error("values/strings.xml 里没有 $name（测试映射与资源不同步）")
                    val args = inv.arguments.drop(1).toTypedArray()
                    if (args.isEmpty()) template else String.format(template, *args)
                } else {
                    Answers.RETURNS_DEFAULTS.answer(inv)
                }
            },
        )
        whenever(ctx.filesDir).thenReturn(tmp.root)
        whenever(ctx.contentResolver).thenReturn(resolver)
        return ctx
    }

    private fun makeZip(name: String, entries: Map<String, String>): File {
        val f = File(tmp.root, "$name.zip")
        ZipOutputStream(f.outputStream()).use { zos ->
            entries.forEach { (entryName, content) ->
                zos.putNextEntry(ZipEntry(entryName))
                zos.write(content.toByteArray())
                zos.closeEntry()
            }
        }
        return f
    }

    /** 按 res 源文件算出「这家该报的那句」——只指认包型，不列缺件清单。 */
    private fun expectedMsg(key: String): String = zhStrings.getValue(key)

    // ── 1. 分支层：缺件必须走专用串，不能落兜底 ──────────────────────────

    /** ASR 包少一件 VAD：走 ASR 专用串，不是 `screen_model_import_incomplete`。 */
    @Test
    fun `ASR 包缺一件时报错只说这不是语音识别包`() {
        val zip = makeZip("asr_partial", mapOf("model.int8.onnx" to "m", "tokens.txt" to "t"))
        val manager = AsrModelManager(contextFor(zip))
        val result = runBlocking { manager.importFromZip(mock<Uri>()) }
        assertTrue("缺件必须失败", result.isFailure)
        val state = manager.state.value
        assertTrue("状态必须落 Error", state is AsrModelState.Error)
        val msg = (state as AsrModelState.Error).message
        assertEquals("要说清这不是语音识别的包", expectedMsg("settings_asr_import_wrong_pack_fmt"), msg)
        assertTrue("失败后不能谎称就绪", !manager.isModelReady())
    }

    /** 拿一份 ASR 包喂 OCR 入口（拆包后最常见的选错）：报错只指认「不是识字包」。 */
    @Test
    fun `ASR 包喂进识字入口时报错指认包型`() {
        val zip = makeZip(
            "asr_pack_fed_to_ocr",
            mapOf("model.int8.onnx" to "m", "tokens.txt" to "t", "silero_vad.onnx" to "v"),
        )
        val manager = PpOcrModelManager(contextFor(zip))
        val result = runBlocking { manager.importFromZip(mock<Uri>()) }
        assertTrue("喂错包必须失败", result.isFailure)
        val state = manager.state.value
        assertTrue("状态必须落 Error", state is PpOcrModelState.Error)
        val msg = (state as PpOcrModelState.Error).message
        assertEquals("要说清这不是本地识字的包", expectedMsg("settings_ocr_import_wrong_pack_fmt"), msg)
        // 导入失败不许留下半套模型（先清后解压、缺件即 Error，模型目录不该有 Ready 假象）
        assertTrue("失败后不能谎称就绪", !manager.isModelReady())
    }

    /** 另三家（识图 / 嵌入 / 翻译）同口径：缺件走各家专用串。 */
    @Test
    fun `另三家缺件也走各家专用串`() {
        runBlocking {
            val vision = SmolVlmModelManager(
                contextFor(makeZip("vision_wrong", mapOf("tokenizer.json" to "t"))),
            )
            vision.importFromZip(mock<Uri>())
            assertEquals(
                expectedMsg("settings_vision_import_wrong_pack_fmt"),
                (vision.state.value as SmolVlmModelState.Error).message,
            )

            val embedding = EmbeddingModelManager(
                contextFor(makeZip("embedding_wrong", mapOf("tokenizer.json" to "t"))),
            )
            embedding.importFromZip(mock<Uri>())
            assertEquals(
                expectedMsg("settings_embedding_import_wrong_pack_fmt"),
                (embedding.state.value as EmbeddingModelState.Error).message,
            )

            val translation = TranslationModelManager(
                contextFor(makeZip("translation_wrong", mapOf("config.json" to "c"))),
            )
            translation.importFromZip(mock<Uri>())
            assertEquals(
                expectedMsg("settings_translation_import_wrong_pack_fmt"),
                (translation.state.value as TranslationModelState.Error).message,
            )
        }
    }

    /**
     * 旧合包（OCR 3 件 + VLM 4 件混在一起，即旧 `DLC-LocalScreen.zip` 的形状）**必须拒收**——
     * 这才是要素②真正要防的：一个包同时供多家能力。件虽然齐，但混进别家的文件，
     * `extra = present − 本家必需清单` 非空 ⇒ 报「不是本家包」，不许「选两次就两家都成」。
     * 识字入口与识图入口各测一遍。
     */
    @Test
    fun `件齐但混进别家文件的合包被拒收`() {
        val mixed = mapOf(
            "ch_PP-OCRv4_det_infer.onnx" to "d", "ch_PP-OCRv4_rec_infer.onnx" to "r", "ppocr_keys_v1.txt" to "k",
            "vision_encoder_int8.onnx" to "v", "decoder_model_merged_int8.onnx" to "m",
            "embed_tokens_int8.onnx" to "e", "tokenizer.json" to "t",
        )
        runBlocking {
            val ocr = PpOcrModelManager(contextFor(makeZip("mixed_to_ocr", mixed)))
            val r1 = ocr.importFromZip(mock<Uri>())
            assertTrue("混包喂识字入口必须失败", r1.isFailure)
            assertEquals(
                "件齐但混别家 → 报不是识字包，不许成功",
                expectedMsg("settings_ocr_import_wrong_pack_fmt"),
                (ocr.state.value as PpOcrModelState.Error).message,
            )
            assertTrue("拒收后不能就绪", !ocr.isModelReady())

            val vlm = SmolVlmModelManager(contextFor(makeZip("mixed_to_vlm", mixed)))
            val r2 = vlm.importFromZip(mock<Uri>())
            assertTrue("混包喂识图入口必须失败", r2.isFailure)
            assertEquals(
                "件齐但混别家 → 报不是识图包，不许成功",
                expectedMsg("settings_vision_import_wrong_pack_fmt"),
                (vlm.state.value as SmolVlmModelState.Error).message,
            )
            assertTrue("拒收后不能就绪", !vlm.isModelReady())
        }
    }

    // ── 2. 文案层：三语五条串的形状与措辞本体 ────────────────────────────

    private val wrongPackKeys = listOf(
        "settings_ocr_import_wrong_pack_fmt",
        "settings_vision_import_wrong_pack_fmt",
        "settings_embedding_import_wrong_pack_fmt",
        "settings_asr_import_wrong_pack_fmt",
        "settings_translation_import_wrong_pack_fmt",
    )

    /** 中文措辞本体逐字钉：都是「这个 zip 不是〈功能名〉模型包」，只指认包型、不列缺件。 */
    @Test
    fun `五条中文串都是这个 zip 不是功能名模型包这一形状`() {
        val zh = zhStrings
        wrongPackKeys.forEach {
            val s = zh[it] ?: error("values/strings.xml 缺 $it")
            assertTrue("要指认包型且不列缺件清单：$s", s.startsWith("这个 zip 不是") && s.endsWith("模型包") && !s.contains("%"))
        }
        // 功能名必须各不相同——同名的话「指认包型」等于没指认
        val names = wrongPackKeys.map { zh.getValue(it).removePrefix("这个 zip 不是").substringBefore("模型包") }
        assertEquals("五家功能名要互不相同：$names", names.size, names.toSet().size)
    }

    /** 三语都要有这五条（缺任一格编译期回落成别的语言）。 */
    @Test
    fun `五条串三语都在`() {
        for (dir in listOf("values", "values-en", "values-ja")) {
            val s = stringsOf(dir)
            wrongPackKeys.forEach { assertTrue("$dir 缺 $it", s.containsKey(it)) }
        }
    }

    /**
     * 泛化的 `screen_model_missing_fmt` 已随三家改专用串而删除：留着它，各家就会继续共用
     * 一句不带包型的「模型包缺文件」，定 3 的口径就没了落点。
     */
    @Test
    fun `泛化缺件串已退役`() {
        for (dir in listOf("values", "values-en", "values-ja")) {
            assertFalse("$dir 里还留着 screen_model_missing_fmt", stringsOf(dir).containsKey("screen_model_missing_fmt"))
        }
    }

    /** 兜底串仍在：它是「件都齐了但落盘不完整」那一支的话，跟包型无关。 */
    @Test
    fun `兜底串仍在且与包型串不混用`() {
        val zh = zhStrings
        assertTrue(zh.containsKey("screen_model_import_incomplete"))
        assertFalse("兜底串不该带包型措辞", zh.getValue("screen_model_import_incomplete").contains("这个 zip 不是"))
    }

    private fun stringsOf(dir: String): Map<String, String> {
        val candidates = listOf("src/main/res/$dir/strings.xml", "app/src/main/res/$dir/strings.xml")
        val file = candidates.map(::File).firstOrNull { it.isFile }
            ?: error("找不到 strings.xml，候选路径均不存在：$candidates")
        return Regex("""<string name="([^"]+)">(.*?)</string>""", RegexOption.DOT_MATCHES_ALL)
            .findAll(file.readText())
            .associate { it.groupValues[1] to it.groupValues[2] }
    }
}
