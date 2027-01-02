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

package com.meapet.mobile.live2d

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * 表情文件识别：model3 声明（数组/map 两种写法）与目录扫描（散装 exp3 场景）。
 * 实测依据：工作区《乐魂娘》zip 的 model3.json 没有 Expressions 段，9 个 exp3 散在 exp/ 下。
 */
@RunWith(RobolectricTestRunner::class)
class PetExpressionsTest {

    @Test
    fun fromModelJson_standard_array_form() {
        val text = """
            {"FileReferences":{"Expressions":[
              {"Name":"smile","File":"expressions/smile.exp3.json"},
              {"Name":"","File":"exp/脸红.exp3.json"},
              {"File":"exp/unnamed.exp3.json"}
            ]}}
        """.trimIndent()
        assertEquals(
            listOf(
                "smile" to "expressions/smile.exp3.json",
                "脸红" to "exp/脸红.exp3.json",
                "unnamed" to "exp/unnamed.exp3.json",
            ),
            PetExpressions.fromModelJson(text),
        )
    }

    @Test
    fun fromModelJson_legacy_map_form_and_missing_section() {
        val mapForm = """
            {"FileReferences":{"Expressions":{"Sad":[{"File":"sad.exp3.json"}],"Joy":[{"Name":"开心","File":"joy.exp3.json"}]}}}
        """.trimIndent()
        // map 形式的键序不保证（JSONObject 实现相关），按集合比
        assertEquals(
            setOf("Sad" to "sad.exp3.json", "开心" to "joy.exp3.json"),
            PetExpressions.fromModelJson(mapForm).toSet(),
        )
        // 没有 Expressions 段（《乐魂娘》那种）→ 空，交给目录扫描
        assertEquals(
            emptyList<Pair<String, String>>(),
            PetExpressions.fromModelJson("""{"FileReferences":{"Moc":"x.moc3","Textures":["t.png"]}}"""),
        )
        // 坏 JSON 不抛
        assertEquals(emptyList<Pair<String, String>>(), PetExpressions.fromModelJson("{oops"))
    }

    @Test
    fun scanDir_finds_nested_exp3_and_names_by_file() {
        val dir = File(RuntimeEnvironment.getApplication().cacheDir, "pet-exp-scan-${System.nanoTime()}")
        dir.mkdirs()
        try {
            File(dir, "exp/脸红.exp3.json").apply { parentFile!!.mkdirs(); writeText("{}") }
            File(dir, "exp/惊讶.exp3.json").apply { writeText("{}") }
            File(dir, "top.exp3.json").writeText("{}")
            File(dir, "not-exp.json").writeText("{}")
            // 扫描只认 *.exp3.json（不区分大小写），按相对路径排序稳定
            // （"exp/…" < "top"；同为 exp/ 下按码位：惊 U+60CA < 脸 U+8138）
            assertEquals(
                listOf(
                    "惊讶" to "exp/惊讶.exp3.json",
                    "脸红" to "exp/脸红.exp3.json",
                    "top" to "top.exp3.json",
                ),
                PetExpressions.scanDir(dir),
            )
            // 派生形象回源前缀
            assertEquals(
                "惊讶" to "../live2d-src/exp/惊讶.exp3.json",
                PetExpressions.scanDir(dir, prefix = "../live2d-src/").first(),
            )
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun scanDir_missing_dir_is_empty_and_nameFromPath_strips_ext() {
        assertEquals(emptyList<Pair<String, String>>(), PetExpressions.scanDir(File("/nonexistent/pet-exp")))
        assertEquals("脸红", PetExpressions.nameFromPath("exp/脸红.EXP3.JSON"))
        assertEquals("微笑", PetExpressions.nameFromPath("微笑.exp3.json"))
    }

    @Test
    fun remove_declaration_array_and_map_forms() {
        val arrText = """{"Version":3,"FileReferences":{"Moc":"x.moc3","Expressions":[
            {"Name":"脸红","File":"exp/脸红.exp3.json"},
            {"Name":"惊讶","File":"exp/惊讶.exp3.json"}
        ]}}"""
        val out = PetExpressions.removeExpressionDeclaration(arrText, "脸红")!!
        assertTrue(!out.contains("脸红"))
        assertTrue(out.contains("惊讶"))
        // 不存在的名字不改写（返回 null，免得多写盘）
        assertTrue(PetExpressions.removeExpressionDeclaration(arrText, "不存在") == null)
        // 删到空 → Expressions 段整段移除
        val out2 = PetExpressions.removeExpressionDeclaration(out, "惊讶")!!
        assertTrue(!out2.contains("Expressions"))

        val mapText = """{"FileReferences":{"Expressions":{"Sad":[{"File":"sad.exp3.json"}],"Joy":[{"File":"joy.exp3.json"}]}}}"""
        val out3 = PetExpressions.removeExpressionDeclaration(mapText, "Sad")!!
        assertTrue(!out3.contains("sad.exp3.json"))
        assertTrue(out3.contains("joy.exp3.json"))

        assertTrue(PetExpressions.removeExpressionDeclaration("{bad", "x") == null)
    }

    @Test
    fun delete_expression_removes_file_and_declaration_and_rejects_escape() {
        val root = File(RuntimeEnvironment.getApplication().cacheDir, "pet-exp-del-${System.nanoTime()}")
        val dir = File(root, "live2d-1")
        File(dir, "exp").mkdirs()
        try {
            val expFile = File(dir, "exp/脸红.exp3.json")
            expFile.writeText("{}")
            val modelJson = File(dir, "mea.model3.json")
            modelJson.writeText(
                """{"FileReferences":{"Moc":"m.moc3","Expressions":[{"Name":"脸红","File":"exp/脸红.exp3.json"}]}}"""
            )
            assertTrue(
                PetExpressions.deleteExpression(dir, modelJson, "脸红", "exp/脸红.exp3.json", root)
            )
            assertTrue(!expFile.exists())
            assertTrue(!modelJson.readText().contains("脸红"))
            // 越界路径（pet 根外）拒绝
            val outside = File(root.parentFile, "outside-${System.nanoTime()}.exp3.json")
            outside.writeText("{}")
            try {
                assertTrue(
                    !PetExpressions.deleteExpression(
                        dir, modelJson, "x", "../../../${outside.name}", root
                    )
                )
                assertTrue(outside.exists())
            } finally {
                outside.delete()
            }
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun discover_merges_declared_scan_and_derived_source() {
        val root = File(RuntimeEnvironment.getApplication().cacheDir, "pet-exp-disc-${System.nanoTime()}")
        val src = File(root, "src")
        val child = File(root, "child")
        File(src, "exp").mkdirs()
        child.mkdirs()
        try {
            File(src, "exp/来源.exp3.json").writeText("{}")
            File(src, "exp/同名的.exp3.json").writeText("{}")
            File(child, "local.exp3.json").writeText("{}")
            File(child, "meta.json").writeText("""{"derivedFrom":"src"}""")
            val refs = org.json.JSONObject(
                """{"Expressions":[
                    {"Name":"声明","File":"../src/decl.exp3.json"},
                    {"Name":"同名的","File":"../src/exp/同名的.exp3.json"}
                ]}"""
            )
            val found = PetExpressions.discover(child, refs)
            // 声明优先（同名以声明路径为准），本目录扫描 + 派生回源都并进来
            assertEquals("声明", found.keys.first())
            assertEquals("../src/exp/同名的.exp3.json", found["同名的"])
            assertEquals("local.exp3.json", found["local"])
            assertEquals("../src/exp/来源.exp3.json", found["来源"])

            // 普通（非派生）目录不回源
            val plain = File(root, "plain")
            plain.mkdirs()
            File(plain, "x.exp3.json").writeText("{}")
            assertEquals(listOf("x"), PetExpressions.discover(plain, org.json.JSONObject()).keys.toList())

            // 内置（目录传 null）只认 model3 声明
            assertEquals(listOf("声明", "同名的"), PetExpressions.discover(null, refs).keys.toList())
        } finally {
            root.deleteRecursively()
        }
    }
}
