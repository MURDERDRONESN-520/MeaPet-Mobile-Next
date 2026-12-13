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

import com.meapet.mobile.live2d.moc3.Moc3Analyzer
import com.meapet.mobile.live2d.moc3.Moc3File
import com.meapet.mobile.live2d.moc3.Moc3Patcher
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * 「去水印派生形象」的存储契约（人裁 2026-12-13：底层采纳脚本的另存、表层是新形象）。
 *
 * 钉四条，全是这条路线成立的前提：
 * ① 源形象逐字节不被改写 ——「还原 = 删派生」的依据；
 * ② 派生目录里 `mea.model3.json` 的相对引用不变、moc3 与独立走 [Moc3Patcher.hide] 的输出逐字节同
 *    ——加载端（PetRenderBackend）只在目录内解析引用，派生整套照旧可加载；
 * ③ `derivedFrom` 是唯一可信的「修过没有」判据——扫描判不出来（[Moc3CaliberTest] 已钉「修后主犯 0」）；
 * ④ 清除闸在派生路径上真的生效：9 个目标 → Refused，不落地、不留临时目录。
 *
 * 判分数字不靠推演：两个变体（p1 一个主犯 / p9 九个主犯）在脚本侧的读数——
 * p1「主犯 1 … -> 隐藏 1 个 ['ArtMesh152']，改动 2 处」、p9「主犯 9 … ! 目标 9 个 > --max-hide 8，已跳过」——
 * 与 `athena … /evidence/moc3-washmark-per-form` 的探针同源；构造自检的 diff 数（5 / 45）也是脚本 cmp 的实测值。
 * 变体沿用 [Moc3CaliberTest] 的策略：内置字节 + 现场改 parent_part / parent_deformer 槽，不落二进制进仓。
 */
@RunWith(RobolectricTestRunner::class)
class PetFormWashTest {

    private val context get() = RuntimeEnvironment.getApplication()
    private val store get() = PetFormStore(context)

    @Before
    fun cleanRoot() {
        PetFiles.root(context).deleteRecursively()
    }

    // ── 夹具：内置字节 + 变体构造（与 Moc3CaliberTest 同一策略） ──

    /** 从测试工作目录向上找出厂资产（AGP 单测的 cwd 可能是 `app/` 或仓库根）。 */
    private fun builtinBytes(): ByteArray {
        var dir: File? = File("").absoluteFile
        var hops = 0
        while (dir != null && hops < 6) {
            for (rel in listOf(
                "src/main/assets/live2d/mea_live2d/mea.moc3",
                "app/src/main/assets/live2d/mea_live2d/mea.moc3",
            )) {
                val f = File(dir, rel)
                if (f.isFile) return f.readBytes()
            }
            dir = dir.parentFile; hops++
        }
        throw IllegalStateException("找不到内置 mea.moc3（cwd=${File("").absolutePath}）")
    }

    /**
     * 造判分变体：改指定网格的 parent_part / parent_deformer 槽（偏移取自 [Moc3File.sectionOffset]）。
     *
     * - p1：网格 139 → part 244（原 0 成员）+ pd -1 ⇒ 脚本实测「主犯 1，改动 2 处」，与内置差 5 字节
     * - p9：网格 139..147 → part 244..252 各不同 + pd -1 ⇒ 脚本实测「主犯 9 … 已跳过」，与内置差 45 字节
     * （part 244..252 内置里成员数为 0，所以谁也不会触发 I 连带——判分数才干净。）
     */
    private fun variant(partOf: Map<Int, Int>, pdOf: Map<Int, Int>): ByteArray {
        val base = builtinBytes()
        val moc = Moc3File(base)
        val out = base.copyOf()
        val buf = ByteBuffer.wrap(out).order(ByteOrder.LITTLE_ENDIAN)
        val offPart = moc.sectionOffset("art_mesh.parent_part_indices")
        val offPd = moc.sectionOffset("art_mesh.parent_deformer_indices")
        for ((i, p) in partOf) buf.putInt(offPart + i * 4, p)
        for ((i, d) in pdOf) buf.putInt(offPd + i * 4, d)
        return out
    }

    private val p1Bytes get() = variant(mapOf(139 to 244), mapOf(139 to -1))
    private val p9Bytes get() = variant(
        (139..147).map { it to (244 + (it - 139)) }.toMap(),
        (139..147).associateWith { -1 },
    )

    private fun diffBytes(a: ByteArray, b: ByteArray): Int =
        a.zip(b.toList()).count { (x, y) -> x != y }

    @Test
    fun `变体只动被改的那几处（构造自检，diff 数为脚本 cmp 实测）`() {
        assertEquals(5, diffBytes(builtinBytes(), p1Bytes))
        assertEquals(45, diffBytes(builtinBytes(), p9Bytes))
        // 判分本身也在 Kotlin 侧复现一遍（口径测试在 Moc3CaliberTest，这里只钉"夹具确实是脏的"）
        assertEquals(1, Moc3Analyzer.analyze(p1Bytes).primary.size)
        assertEquals(9, Moc3Analyzer.analyze(p9Bytes).primary.size)
    }

    /** 造一套已导入的 Live2D 形象：meta + mea.model3.json + moc3 + 一张贴图 + 一个子目录文件。 */
    private fun materializeSource(id: String, mocBytes: ByteArray, type: String = "live2d") {
        val dir = File(store.root(), id)
        dir.mkdirs()
        File(dir, PetFormStore.META).writeText(
            """{"name":"测试形象","type":"$type","edge":1024,"original":true}"""
        )
        File(dir, PetFormStore.MODEL_JSON).writeText(
            """{"FileReferences":{"Moc":"mea.moc3","Textures":["texture_00.png"],"Motions":[],"Physics":""}}"""
        )
        File(dir, "mea.moc3").writeBytes(mocBytes)
        File(dir, "texture_00.png").writeBytes(byteArrayOf(1, 2, 3, 4))
        val sub = File(dir, "motions"); sub.mkdirs()
        File(sub, "idle.motion3.json").writeText("{}")
    }

    private fun sourceMoc(id: String) = File(store.root(), "$id/mea.moc3")

    /**
     * Athena 状态根的 reference 目录（真样本所在地，不在 git 仓里）。
     * 可用 `MEAPET_REFERENCE` 指到别处；找不到就跳过这一格——"缺装置"不等于失败。
     */
    private fun referenceFile(vararg rel: String): File? {
        val home = System.getProperty("user.home") ?: return null
        val candidates = listOfNotNull(
            System.getenv("MEAPET_REFERENCE")?.let { File(it) },
            File(home, ".Athena/projects/mea-pet-mobile-fork-fo-pr/reference"),
        )
        return candidates.map { File(it, rel.joinToString("/")) }.firstOrNull { it.isFile }
    }

    /**
     * 派生显示名由调用侧传入（后缀是本地化串，归 SettingsViewModel 从 strings.xml 取）。
     * 这里给一个字面串——存储层只负责把它原样写进 meta.json，不猜 locale。
     */
    private fun washName() = "测试形象（去水印）"

    // ── 1. Done：派生落地，且源逐字节不动 ──

    @Test
    fun `派生形象落地且源形象逐字节不变`() = runBlocking {
        materializeSource("live2d-src", p1Bytes)
        val srcMocBefore = sourceMoc("live2d-src").readBytes()

        val outcome = store.washMark("live2d-src", derivedName = washName())
        val done = outcome as? PetFormStore.WashOutcome.Done
        assertNotNull("p1 源应产出派生形象", done)
        val report = done!!.report

        // 脚本 dry-run 读数：隐藏 1 个、改动 2 处
        assertEquals(1, report.hiddenMeshes)
        assertEquals(2, report.changedSlots)
        assertEquals("live2d-src", report.sourceId)

        val derivedDir = store.dirOf(report.id)
        assertTrue("派生目录存在", derivedDir.isDirectory)
        assertTrue("源目录还在（还原=删派生，源本体不被动）", File(store.root(), "live2d-src").isDirectory)
        assertArrayEqualsCompat("源 moc3 逐字节未被改写", srcMocBefore, sourceMoc("live2d-src").readBytes())

        // 派生里的 moc3 = 独立走补丁的那份输出（逐字节同），且确实隐藏了 139
        val refSrc = File.createTempFile("wash-ref-src", ".moc3")
        val refOut = File.createTempFile("wash-ref-out", ".moc3")
        try {
            refSrc.writeBytes(p1Bytes)
            val ref = Moc3Patcher.hide(refSrc, refOut, listOf(139))
            assertTrue("独立补丁的回读校验", ref.verified)
            assertEquals("独立补丁的改动处数", 2, ref.changedSlots)
            assertArrayEqualsCompat(
                "派生目录里的 moc3 必须与独立补丁输出逐字节同",
                refOut.readBytes(),
                File(derivedDir, "mea.moc3").readBytes(),
            )
        } finally { refSrc.delete(); refOut.delete() }
        assertEquals(listOf(139 to "ArtMesh152"), Moc3Analyzer.hiddenMeshes(File(derivedDir, "mea.moc3").readBytes()))

        // 仅存差异：派生目录只放三件（补丁 moc3 + 改写引用的 model3.json + meta）
        val derivedNames = derivedDir.walkTopDown().filter { it.isFile }.map { it.relativeTo(derivedDir).path }.sorted().toList()
        assertEquals("派生目录只放 moc3/model3/meta 三件", listOf("mea.moc3", "mea.model3.json", "meta.json"), derivedNames)

        // Moc 引用不动（补丁 moc3 就在派生目录内）；贴图引用改写成 ../源id/xxx 指回源（人裁 2026-12-13）
        val derivedRefs = JSONObjectOf(File(derivedDir, PetFormStore.MODEL_JSON)).getJSONObject("FileReferences")
        assertEquals("Moc 保持本地相对名", "mea.moc3", derivedRefs.getString("Moc"))
        assertEquals("贴图引用改写成 ../源id/", "../live2d-src/texture_00.png", derivedRefs.getJSONArray("Textures").getString(0))
        // 改写后的跨目录引用经 canonicalFile 消解 .. 后仍落在 pet 根内，能解析到源文件
        val resolvedTex = PetFiles.resolveInside(
            store.root(),
            File(derivedDir, derivedRefs.getJSONArray("Textures").getString(0)).absolutePath,
        )
        assertNotNull("派生贴图引用必须能解析到源目录那个文件", resolvedTex)
        assertArrayEqualsCompat(
            "解析到的就是源文件本体",
            File(store.root(), "live2d-src/texture_00.png").readBytes(),
            resolvedTex!!.readBytes(),
        )
        // 派生目录内没有贴图副本
        assertFalse("贴图不再复制进派生目录", File(derivedDir, "texture_00.png").exists())
        assertFalse("motion 不再复制进派生目录", File(derivedDir, "motions/idle.motion3.json").exists())

        // report.bytes = 派生目录全部文件字节和
        assertEquals(derivedDir.walkTopDown().filter { it.isFile }.sumOf { it.length() }, report.bytes)

        // 没有 .tmp 残留
        assertTrue(
            "落地后不留临时目录",
            (PetFiles.root(context).listFiles { f -> f.name.startsWith(".tmp") }?.toList() ?: emptyList()).isEmpty(),
        )
    }

    // ── 2. derivedFrom 是唯一判据，installed() 读得出 ──

    @Test
    fun `派生的 meta 记 derivedFrom，源的不记`() {
        runBlocking {
            materializeSource("live2d-src2", p1Bytes)
            val done = store.washMark("live2d-src2", derivedName = washName()) as PetFormStore.WashOutcome.Done
            val meta = File(store.dirOf(done.report.id), PetFormStore.META).readText()
            assertTrue("meta.json 必须带 derivedFrom：$meta", meta.contains("\"derivedFrom\":\"live2d-src2\""))

            val byId = store.installed().associateBy { it.id }
            assertEquals("派生行的 derivedFrom", "live2d-src2", byId.getValue(done.report.id).derivedFrom)
            assertNull("源行没有 derivedFrom（修过没有 = 看有没有派生行，不是扫描）", byId.getValue("live2d-src2").derivedFrom)
            // 显示名就是调用侧传入的那串（存储层不改写、不加后缀）；edge/original 沿用源
            assertEquals("派生显示名 = 调用侧传入值", washName(), byId.getValue(done.report.id).displayName)
            val derivedMeta = JSONObjectOf(File(store.dirOf(done.report.id), PetFormStore.META))
            assertEquals(1024, derivedMeta.optInt("edge"))
            assertTrue("原画质旗沿用源", derivedMeta.optBoolean("original"))
        }
    }

    private fun JSONObjectOf(f: File) = org.json.JSONObject(f.readText())

    // ── 3. NothingToWash：干净源不派生、不留残骸 ──

    @Test
    fun `干净源返回 NothingToWash 且不落地`() {
        runBlocking {
            materializeSource("live2d-clean", builtinBytes())
            val outcome = store.washMark("live2d-clean", derivedName = washName())
            assertTrue("内置字节判干净", outcome is PetFormStore.WashOutcome.NothingToWash)
            assertEquals("目录里只有源这一套", listOf("live2d-clean"),
                PetFiles.root(context).listFiles()?.map { it.name }?.sorted())
        }
    }

    /** 派生形象自身是"修过的"：再洗它判不出目标（这就是为什么 UI 不给派生行入口）。 */
    @Test
    fun `派生形象再派生判无目标（修后召回不了）`() {
        runBlocking {
            materializeSource("live2d-src3", p1Bytes)
            val done = store.washMark("live2d-src3", derivedName = washName()) as PetFormStore.WashOutcome.Done
            val again = store.washMark(done.report.id, derivedName = washName())
            assertTrue("对派生调 washMark 应 NothingToWash：$again",
                again is PetFormStore.WashOutcome.NothingToWash)
        }
    }

    // ── 4. 清除闸：9 个目标硬拒，脚本立场是"跳过不修"，App 不得更宽 ──

    @Test
    fun `9 个目标被清除闸拒绝且源不动不落地`() {
        runBlocking {
            materializeSource("live2d-many", p9Bytes)
            val before = sourceMoc("live2d-many").readBytes()
            val outcome = store.washMark("live2d-many", derivedName = washName())
            val refused = outcome as? PetFormStore.WashOutcome.Refused
            assertNotNull("p9 源必须被拒（脚本侧同样 skipped）", refused)
            assertEquals(9, refused!!.targets)
            assertEquals("不得出现派生目录", listOf("live2d-many"),
                PetFiles.root(context).listFiles()?.map { it.name }?.sorted())
            assertArrayEqualsCompat("被拒时源 moc3 逐字节不动", before, sourceMoc("live2d-many").readBytes())
            assertFalse(store.installed().any { it.derivedFrom != null })
        }
    }

    // ── 5. 非 Live2D / 缺失件 / 不存在的源：Failed 且类别分得清，目录不动 ──

    @Test
    fun `PNG 形象与不存在的 id 都 Failed 且类别正确`() {
        runBlocking {
            materializeSource("png-form", ByteArray(8), type = "png")
            val png = store.washMark("png-form", derivedName = washName()) as PetFormStore.WashOutcome.Failed
            assertEquals("PNG 归 NOT_LIVE2D", PetFormStore.WashFailure.NOT_LIVE2D, png.failure)

            val ghost = store.washMark("live2d-不存在", derivedName = washName()) as PetFormStore.WashOutcome.Failed
            assertEquals("目录不在归 SOURCE_MISSING", PetFormStore.WashFailure.SOURCE_MISSING, ghost.failure)

            assertEquals("Failed 分支不落地任何东西", listOf("png-form"),
                PetFiles.root(context).listFiles()?.map { it.name }?.sorted())
        }
    }

    @Test
    fun `model3 缺 FileReferences 与 moc3 不在目录都 Failed 且源不动`() {
        runBlocking {
            // 没有 mea.model3.json
            materializeSource("live2d-nojson", p1Bytes)
            File(store.root(), "live2d-nojson/${PetFormStore.MODEL_JSON}").delete()
            val noJson = store.washMark("live2d-nojson", derivedName = washName()) as PetFormStore.WashOutcome.Failed
            assertEquals(PetFormStore.WashFailure.MODEL_JSON_MISSING, noJson.failure)

            // model3 指的 moc3 名字不对（MOC_MISSING 的 detail 就是那个相对路径）
            materializeSource("live2d-badmoc", p1Bytes)
            File(store.root(), "live2d-badmoc/mea.moc3").delete()
            val badMoc = store.washMark("live2d-badmoc", derivedName = washName()) as PetFormStore.WashOutcome.Failed
            assertEquals(PetFormStore.WashFailure.MOC_MISSING, badMoc.failure)
            assertEquals("detail 是给日志用的相对路径", "mea.moc3", badMoc.detail)

            // 坏字节：解析失败归 PARSE（不是抛出来让用户看到崩溃）
            materializeSource("live2d-corrupt", byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8))
            val corrupt = store.washMark("live2d-corrupt", derivedName = washName()) as PetFormStore.WashOutcome.Failed
            assertEquals(PetFormStore.WashFailure.PARSE, corrupt.failure)
            assertTrue("PARSE 必须带诊断串（给用户的是类别文案，这条进日志）：${corrupt.detail}",
                !corrupt.detail.isNullOrBlank())

            assertEquals("三种失败都不落地", listOf("live2d-badmoc", "live2d-corrupt", "live2d-nojson"),
                PetFiles.root(context).listFiles()?.map { it.name }?.sorted())
        }
    }

    // ── 6. 同一源反复派生：幂等复用，不新建第二行（人裁 2026-12-13 禁止同母多派生） ──

    @Test
    fun `同一源派生两次幂等返回同一个且仍只有一行`() {
        runBlocking {
            materializeSource("live2d-src4", p1Bytes)
            val before = sourceMoc("live2d-src4").readBytes()
            val a = store.washMark("live2d-src4", derivedName = washName()) as PetFormStore.WashOutcome.Done
            val b = store.washMark("live2d-src4", derivedName = washName()) as PetFormStore.WashOutcome.Done
            assertFalse("首次派生不是复用", a.report.reused)
            assertTrue("第二次必须标记 reused", b.report.reused)
            assertEquals("第二次返回同一个 id（不新建）", a.report.id, b.report.id)
            assertEquals("live2d-src4", a.report.sourceId)
            assertEquals("live2d-src4", b.report.sourceId)
            assertArrayEqualsCompat("派生多少次源都不动", before, sourceMoc("live2d-src4").readBytes())
            val washRows = store.installed().filter { it.derivedFrom == "live2d-src4" }
            assertEquals("只留一行派生", 1, washRows.size)
        }
    }

    @Test
    fun `内置形象不派生`() = runBlocking {
        // 内置无水印、不在 pet 目录；washMark 传空 id → SOURCE_MISSING，不落地（人裁 2026-12-13 §7 第1格）
        val outcome = store.washMark("", derivedName = washName())
        assertTrue(outcome is PetFormStore.WashOutcome.Failed)
        assertEquals(
            PetFormStore.WashFailure.SOURCE_MISSING,
            (outcome as PetFormStore.WashOutcome.Failed).failure,
        )
        assertEquals("没有落地任何目录", 0, PetFiles.root(context).listFiles()?.size ?: 0)
    }

    // ── 7. 真样本：派生出来的 moc3 必须与脚本 fix 的产物逐字节同 ──

    /**
     * 人裁 2026-12-13「都不能完全采信」——只在干净样本/构造变体上跑通不算数。
     * 这一格用真带水印的样本（Athena reference `lehun-markmodel/2026-12-12/`）走完整派生路：
     * 源目录按导入约定布局（`mea.model3.json` 指 `乐魂.moc3`，moc3 文件名保留），
     * 派生出来的那份 moc3 必须与 `乐魂.fixed.moc3`（脚本 fix 的产物，当年那份）逐字节同。
     *
     * 脚本侧现值（`moc3tool.py scan/fix 乐魂.moc3`）：主犯 1（210 ArtMesh185 = 50）、
     * 「-> 隐藏 1 个 ['ArtMesh185']，改动 2 处」、等长 5,468,224 字节、回读通过。
     */
    @Test
    fun `真样本派生出的 moc3 与乐魂 fixed 逐字节同`() {
        val srcMoc = referenceFile("lehun-markmodel", "2026-12-12", "乐魂.moc3")
        val fixedMoc = referenceFile("lehun-markmodel", "2026-12-12", "乐魂.fixed.moc3")
        assumeTrue(
            "缺真样本（reference 未就位），跳过真样本派生格",
            srcMoc != null && fixedMoc != null && srcMoc.isFile && fixedMoc.isFile,
        )
        runBlocking {
            val dir = File(store.root(), "live2d-lehun")
            dir.mkdirs()
            File(dir, PetFormStore.META).writeText("""{"name":"乐魂娘","type":"live2d","edge":2048}""")
            // model3 用 reference 里那份原文：Moc = "乐魂.moc3"（真样本的 moc3 文件名不是 mea.moc3）
            referenceFile("lehun-markmodel", "2026-12-12", "乐魂.model3.json")
                ?.copyTo(File(dir, PetFormStore.MODEL_JSON), overwrite = true)
            srcMoc!!.copyTo(File(dir, "乐魂.moc3"), overwrite = true)
            // 贴图不进 reference（27 MB 二进制）；放一个占位贴图源文件，验证派生靠 ../ 引用它而非复制
            File(dir, "乐魂.8192").mkdirs()
            File(dir, "乐魂.8192/texture_00.png").writeBytes(byteArrayOf(9, 9, 9))
            val srcBytesBefore = File(dir, "乐魂.moc3").readBytes()

            val done = store.washMark("live2d-lehun", derivedName = "乐魂娘（去水印）")
                as PetFormStore.WashOutcome.Done
            assertEquals("脚本读数：隐藏 1 个网格", 1, done.report.hiddenMeshes)
            assertEquals("脚本读数：改动 2 处", 2, done.report.changedSlots)

            val derivedMoc = File(store.dirOf(done.report.id), "乐魂.moc3")
            assertTrue("派生目录里的 moc3 用的还是源那个文件名", derivedMoc.isFile)
            assertArrayEqualsCompat(
                "派生件必须与脚本 fix 产出的 乐魂.fixed.moc3 逐字节同",
                fixedMoc!!.readBytes(),
                derivedMoc.readBytes(),
            )
            assertArrayEqualsCompat("源那一份逐字节不动", srcBytesBefore, File(dir, "乐魂.moc3").readBytes())
            // 仅存差异：派生目录不复制贴图，model3.json 引用改写成 ../live2d-lehun/乐魂.8192/texture_00.png
            val derivedDir = store.dirOf(done.report.id)
            assertFalse("真样本贴图不复制进派生目录", File(derivedDir, "乐魂.8192/texture_00.png").exists())
            val derivedRefs = JSONObjectOf(File(derivedDir, PetFormStore.MODEL_JSON)).getJSONObject("FileReferences")
            val texRef = derivedRefs.getJSONArray("Textures").getString(0)
            assertEquals("贴图引用写成 ../源id/ 且保留子目录", "../live2d-lehun/乐魂.8192/texture_00.png", texRef)
            val resolved = PetFiles.resolveInside(store.root(), File(derivedDir, texRef).absolutePath)
            assertNotNull("跨目录引用能解析到源那张贴图", resolved)
            assertArrayEqualsCompat("解析到的是源文件本体", byteArrayOf(9, 9, 9), resolved!!.readBytes())
            assertEquals("派生件已隐藏 210", listOf(210 to "ArtMesh185"),
                Moc3Analyzer.hiddenMeshes(derivedMoc.readBytes()))
        }
    }

    // ── 8. 落地失败的两类：类别在抛出点就定好，不被 catch 猜成 INTERNAL ──

    /**
     * pet 根不可写 ⇒ `mkdirs()` 建不出临时目录 ⇒ 必须是 MKDIR。
     *
     * 这条钉的是"类别可达"：先前 catch 按异常类型猜（`is FileSystemException`），
     * 而 `mkdirs()` 返回 false 时抛的是普通 IOException，MKDIR / LANDING / VERIFY 三个类别其实不可达。
     */
    @Test
    fun `pet 根不可写时归 MKDIR 而不是 INTERNAL`() {
        runBlocking {
            materializeSource("live2d-ro", p1Bytes)
            val root = PetFiles.root(context)
            val srcMocBefore = sourceMoc("live2d-ro").readBytes()
            assertTrue("夹具应能把根目录设为不可写", root.setWritable(false))
            val outcome = try {
                store.washMark("live2d-ro", derivedName = washName())
            } finally {
                root.setWritable(true)
            }
            val failed = outcome as? PetFormStore.WashOutcome.Failed
            assertNotNull("不可写根必须给 Failed", failed)
            assertEquals("类别必须是 MKDIR（不是被猜成 INTERNAL）",
                PetFormStore.WashFailure.MKDIR, failed!!.failure)
            assertArrayEqualsCompat("失败时源不动", srcMocBefore, sourceMoc("live2d-ro").readBytes())
            assertEquals("不得留下半截派生目录", listOf("live2d-ro"),
                root.listFiles()?.map { it.name }?.sorted())
        }
    }

    // ── 9. 派生形象是"一套普通形象"：可被切过去，且不依赖源存在 ──

    /**
     * 派生路线表层是新形象，那它必须能过 `PetFormApplier.resolve` 那一关——
     * 否则列表里多一行却切不过去（回落内置），本案的表层主张就不成立。
     * 走的是 `applyInitialForm` → `PetFiles.modelDir`，不碰 JNI。
     */
    @Test
    fun `派生形象可被切过去且不回落内置`() {
        runBlocking {
            PetFormApplier.resetForTest()
            materializeSource("live2d-sel", p1Bytes)
            val done = store.washMark("live2d-sel", derivedName = washName()) as PetFormStore.WashOutcome.Done
            val derivedDir = store.dirOf(done.report.id)

            PetFormApplier.applyInitialForm(context, "live2d:${done.report.id}")
            assertTrue("切派生形象必须产生 override（不是回落内置）", PetFiles.hasOverride())
            assertEquals("渲染侧用的目录必须是派生那一套",
                derivedDir.absolutePath + "/", PetFiles.modelDir("assets/live2d/mea_live2d/"))
        }
    }

    /**
     * 仅存差异后，派生靠 `../源id/` 引用源贴图——删源必须先 [PetFormStore.deleteSourceWithDerivative]
     * 把派生补完为完全体：复制被引用文件进派生、引用改回本地名、清 derivedFrom，再真删源。
     */
    @Test
    fun `删源时派生被补完为完全体且可切`() {
        runBlocking {
            PetFormApplier.resetForTest()
            materializeSource("live2d-del", p1Bytes)
            val srcModelBytes = File(store.root(), "live2d-del/mea.model3.json").readBytes()
            val done = store.washMark("live2d-del", derivedName = washName()) as PetFormStore.WashOutcome.Done
            val derivedId = done.report.id
            val derivedDir = store.dirOf(derivedId)

            // 派生前是仅存差异：目录里只有三件、贴图引用 ../live2d-del/
            val beforeNames = derivedDir.walkTopDown().filter { it.isFile }.map { it.name }.sorted().toList()
            assertEquals("补完前派生只三件", listOf("mea.moc3", "mea.model3.json", "meta.json"), beforeNames)

            val outcome = store.deleteSourceWithDerivative("live2d-del")
            assertTrue("删源成功", outcome is PetFormStore.DeleteOutcome.Deleted)
            assertEquals("返回被补完的派生 id", derivedId,
                (outcome as PetFormStore.DeleteOutcome.Deleted).completedDerivedId)

            assertFalse("源已删", File(store.root(), "live2d-del").exists())
            assertTrue("派生目录仍在", derivedDir.isDirectory)
            // 补完 = 贴图回本地、model3.json 引用回到本地相对名（与源逐字节同）
            assertTrue("贴图已复制进派生", File(derivedDir, "texture_00.png").isFile)
            assertArrayEqualsCompat(
                "补完后 model3.json 引用改回本地（与源同）",
                srcModelBytes, File(derivedDir, PetFormStore.MODEL_JSON).readBytes(),
            )
            val meta = JSONObjectOf(File(derivedDir, PetFormStore.META))
            assertFalse("完全体不再带 derivedFrom", meta.has("derivedFrom"))
            assertEquals("installed() 里只剩派生这一套、且 derivedFrom=null", 1, store.installed().size)
            assertNull(store.installed().single().derivedFrom)

            // 补丁 moc3 没被源的覆盖（仍是隐藏态）
            assertEquals("补丁版没被源覆盖", listOf(139 to "ArtMesh152"),
                Moc3Analyzer.hiddenMeshes(File(derivedDir, "mea.moc3").readBytes()))

            PetFormApplier.applyInitialForm(context, "live2d:$derivedId")
            assertTrue("补完后可切到派生", PetFiles.hasOverride())
            assertEquals(derivedDir.absolutePath + "/", PetFiles.modelDir("assets/live2d/mea_live2d/"))
        }
    }

    @Test
    fun `补完失败时源不删派生不动`() = runBlocking {
        materializeSource("live2d-fail", p1Bytes)
        val done = store.washMark("live2d-fail", derivedName = washName()) as PetFormStore.WashOutcome.Done
        val derivedDir = store.dirOf(done.report.id)
        val childMetaBefore = File(derivedDir, PetFormStore.META).readBytes()
        // 破坏源里被引用的贴图 → 补完校验失败
        File(store.root(), "live2d-fail/texture_00.png").delete()

        val outcome = store.deleteSourceWithDerivative("live2d-fail")
        assertTrue("补完失败", outcome is PetFormStore.DeleteOutcome.CompletionFailed)
        assertTrue("源保留", File(store.root(), "live2d-fail").isDirectory)
        assertArrayEqualsCompat("派生 meta 未动", childMetaBefore, File(derivedDir, PetFormStore.META).readBytes())
        assertEquals("没有留下 .tmp/.bak 残骸", 0,
            PetFiles.root(context).listFiles { f -> f.name.startsWith(".tmp") || f.name.startsWith(".bak") }?.size ?: 0)
    }

    @Test
    fun `源带运行时不读的悬空可选引用不影响补完`() = runBlocking {
        // 源 model3.json 带 DisplayInfo/Pose/Expressions 引用，但文件并不在目录里（运行时不读它们）。
        // 补完校验只覆盖运行时实读键（Moc/Textures/Physics/Motions），不得因这些可选悬空引用误判失败。
        val dir = File(store.root(), "live2d-optional").apply { mkdirs() }
        File(dir, PetFormStore.META).writeText("""{"name":"测试形象","type":"live2d","edge":1024}""")
        File(dir, PetFormStore.MODEL_JSON).writeText(
            """{"FileReferences":{"Moc":"mea.moc3","Textures":["texture_00.png"],"DisplayInfo":"missing.cdi3.json","Pose":"missing.pose.json","Expressions":{"Sad":[{"File":"missing.exp3.json"}]}}}""",
        )
        File(dir, "mea.moc3").writeBytes(p1Bytes)
        File(dir, "texture_00.png").writeBytes(byteArrayOf(1, 2, 3, 4))

        val done = store.washMark("live2d-optional", derivedName = washName()) as PetFormStore.WashOutcome.Done
        // 改写时仍把这些可选引用写全（保持 model3 完整），但补完校验不该要求它们存在
        val derivedModel = File(store.dirOf(done.report.id), PetFormStore.MODEL_JSON).readText()
        // org.json 把 / 转义成 \/，只断言文件名与源 id（转义在运行时解析回 /，不影响加载）
        assertTrue("改写保留 DisplayInfo 引用：$derivedModel",
            derivedModel.contains("live2d-optional") && derivedModel.contains("missing.cdi3.json"))

        val outcome = store.deleteSourceWithDerivative("live2d-optional")
        assertTrue("含可选悬空引用的源照样能补完删源：$outcome", outcome is PetFormStore.DeleteOutcome.Deleted)
        assertFalse("源已删", dir.exists())
    }

    private fun assertArrayEqualsCompat(message: String, expected: ByteArray, actual: ByteArray) {
        if (!expected.contentEquals(actual)) {
            val firstDiff = expected.zip(actual.toList()).indexOfFirst { (x, y) -> x != y }
            throw AssertionError("$message（首个差异字节 @$firstDiff，expected ${expected.size}B actual ${actual.size}B）")
        }
    }
}
