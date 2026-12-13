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

package com.meapet.mobile.live2d.moc3

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import kotlinx.coroutines.runBlocking
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * moc3 线口径单测：钉「同一个文件在 App 与 `moc3tool.py` 判出同一结果」。
 *
 * 人裁 2026-12-13（Athena 台账「在转换上应完全以原脚本为准」）：判据、阈值、输出方式
 * 一律以 `moc3tool.py`（VERSION 1.0）为基准。这条测试是那句裁定的机器化。
 * 断言里的每个数字都不是估的，而是先跑脚本从同一份文件读出的现值 —— 复现脚本
 * `tools/moc3-caliber/gen_fixtures.py` 会打印同一批读数。
 *
 * **为什么必须带变体**：内置 `mea.moc3` 是干净样本（主犯 0）。旧的 F 判据写法 `part >= 0`
 * 只让 114/115/116 各多得 10 分（0 → 10），**不跨分级边界**（候选 35 / 主犯 50），
 * 所以"内置上双跑一致"这件事钉不住口径。三个变体把差异推到 35 分边界上：
 * - vA：网格 114 的 UV 撑满 [0,1]²（+25 分 C），`parent_part` 保持 0（成员数 3）
 *   ⇒ 脚本判 25 分、候选 0；旧写法判 35 分、候选 1。
 * - vB：网格 115 撑满 UV，`parent_part = 252`（合法索引、成员数 1）
 *   ⇒ 脚本判 35 分、候选 1。这条是**对侧的闸**：钉"合法孤立 part 该加分"，防止把 F 判据改窄改过头。
 * - vC：网格 116 撑满 UV，`parent_part = 500`（越界，part 总数 253）
 *   ⇒ 脚本判 25 分、候选 0（脚本条件还含 `part < len(part.ids)`）。
 *
 * 变体在测试内构造（不落 6 MB 二进制进仓）；带一条"与内置只差被改的那几处"的字节级自检，
 * 防止构造走偏。真样本（带水印的第三方模型）不入仓，其判据读数在 Athena evidence。
 *
 * 有效性验证已做过（探针 05 §D）：把 F 判据临时改回旧写法，vA 与 vC 两条当场 FAILED。
 */
class Moc3CaliberTest {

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

    private fun builtin() = Moc3Analyzer.analyze(builtinBytes())

    /**
     * 在内置字节上造变体：改 `parent_part` 槽 + 把指定网格的两对 UV 端点写成 (0,0)/(1,1)。
     * 偏移一律取自 [Moc3File.sectionOffset]（与补丁走同一张段表），不硬编码字节位置。
     */
    private fun variant(partOf: Map<Int, Int>, fullUv: IntArray): ByteArray {
        val base = builtinBytes()
        val moc = Moc3File(base)
        val out = base.copyOf()
        val buf = ByteBuffer.wrap(out).order(ByteOrder.LITTLE_ENDIAN)
        val offPart = moc.sectionOffset("art_mesh.parent_part_indices")
        val offUv = moc.sectionOffset("uv.xys")
        val uvBegin = moc.ints("art_mesh.uv_begin_indices")
        for ((i, p) in partOf) buf.putInt(offPart + i * 4, p)
        for (i in fullUv) {
            val s = offUv + uvBegin[i] * 4
            buf.putFloat(s, 0f); buf.putFloat(s + 4, 0f)   // 第一个顶点
            buf.putFloat(s + 8, 1f); buf.putFloat(s + 12, 1f) // 第二个顶点 ⇒ 包围盒 1.0×1.0 ⇒ C 判据(+25)
        }
        return out
    }

    private fun diffBytes(a: ByteArray, b: ByteArray): Int =
        a.zip(b.toList()).count { (x, y) -> x != y }

    // ── 1. 内置资产：规模、画布、分级逐档对脚本 ──

    @Test
    fun `内置 mea moc3 的规模与脚本一致`() {
        val r = builtin()
        // 脚本 head()：MOC3 v5 | 148 mesh | 253 part | 113 形变器 | 纹理 [0, 1] | 参数 168
        assertEquals(5, r.version)
        assertEquals(2_091_520, r.size)
        assertEquals(148, r.meshCount)
        assertEquals(253, r.partCount)
        assertEquals(113, r.deformerCount)
        assertEquals(2, r.textureCount)
        assertEquals(168, r.parameterCount)
    }

    @Test
    fun `内置 mea moc3 干净且画布与脚本一致`() {
        val r = builtin()
        // 脚本画布 (-199.98, 130.36) × (-597.63, 180.41) ⇒ 330.34 × 778.03
        assertEquals(330.34f, r.canvasW, 0.01f)
        assertEquals(778.03f, r.canvasH, 0.01f)
        assertTrue("内置应判干净", r.isClean)
        assertEquals(0, r.alreadyHidden.size)
        assertEquals(0, r.primary.size)
        assertEquals(0, r.linked.size)
        assertEquals(0, r.candidates.size)
    }

    // ── 2. F 判据口径：part 0 与越界 part 都不加分，合法孤立 part 加分 ──

    @Test
    fun `vA part 0 的网格不沾 F 判据（旧写法会误判成候选）`() {
        val r = Moc3Analyzer.analyze(variant(emptyMap(), intArrayOf(114)))
        // 脚本读数：114 ArtMesh73 = 25 分（只有「UV覆盖100%(C)」）；候选 0
        assertEquals("主犯", 0, r.primary.size)
        assertEquals("连带", 0, r.linked.size)
        assertEquals("part 0 不该加分，否则 114 会以 35 分落进候选", 0, r.candidates.size)
        assertTrue(r.isClean)
    }

    @Test
    fun `vB 合法孤立 part 的网格按脚本落进候选`() {
        val r = Moc3Analyzer.analyze(variant(mapOf(115 to 252), intArrayOf(115)))
        // 脚本读数：115 ArtMesh109 = 35 分（C + 孤立part成员1(F)）；候选 1
        assertEquals(0, r.primary.size)
        assertEquals(0, r.linked.size)
        assertEquals(1, r.candidates.size)
        val c = r.candidates.single()
        assertEquals(115, c.index)
        assertEquals("ArtMesh109", c.id)
        assertEquals(35, c.score)
    }

    @Test
    fun `vC 越界 part 索引不加分`() {
        val r = Moc3Analyzer.analyze(variant(mapOf(116 to 500), intArrayOf(116)))
        // 脚本读数：116 ArtMesh110 = 25 分（只有 C；part 500 >= 253 被 `part < len(pids)` 排除）
        assertEquals(0, r.primary.size)
        assertEquals(0, r.linked.size)
        assertEquals(0, r.candidates.size)
    }

    @Test
    fun `变体只动被改的那几处（构造自检）`() {
        // 三个 diff 数与脚本侧 gen_fixtures.py 打印的读数一致：12 / 15 / 17
        assertEquals(12, diffBytes(builtinBytes(), variant(emptyMap(), intArrayOf(114))))
        assertEquals(15, diffBytes(builtinBytes(), variant(mapOf(115 to 252), intArrayOf(115))))
        assertEquals(17, diffBytes(builtinBytes(), variant(mapOf(116 to 500), intArrayOf(116))))
    }

    // ── 3. 补丁：等长、只标记、源文件不动；修完判据召回不了（反证 ⑦ 的仓内侧） ──

    @Test
    fun `hide 等长写零且源文件不动`() {
        val tmp = File.createTempFile("caliber", ".moc3")
        val src = File.createTempFile("caliber-src", ".moc3")
        try {
            src.writeBytes(builtinBytes())
            val res = runBlocking { Moc3Patcher.hide(src, tmp, listOf(114)) }
            assertTrue("回读校验应通过", res.verified)
            assertTrue("必须等长", res.sameSize)
            assertEquals(1, res.hiddenCount)
            // 脚本口径的改动处数：visibles 1 处 + 该网格那 1 个 keyform 的不透明度 1 处
            assertEquals(2, res.changedSlots)
            assertEquals(src.length(), tmp.length())
            assertArrayEquals("源文件不得被改写", builtinBytes(), src.readBytes())
            assertEquals(listOf(114 to "ArtMesh73"), Moc3Analyzer.hiddenMeshes(tmp.readBytes()))
        } finally {
            tmp.delete(); src.delete()
        }
    }

    @Test
    fun `修过的文件判据召回不了（主犯 0 已隐藏 1）`() {
        val tmp = File.createTempFile("caliber", ".moc3")
        val src = File.createTempFile("caliber-src", ".moc3")
        try {
            src.writeBytes(builtinBytes())
            runBlocking { Moc3Patcher.hide(src, tmp, listOf(114)) }
            val after = Moc3Analyzer.analyze(tmp.readBytes())
            assertTrue("修完必须判成干净：这就是为什么要靠记录/派生形象，而不是靠扫描", after.isClean)
            assertEquals(1, after.alreadyHidden.size)
            assertEquals(114, after.alreadyHidden.single().index)
        } finally {
            tmp.delete(); src.delete()
        }
    }

    // ── 4. 真样本（带水印的第三方模型）：判分必须在真问题实例上也对得上 ──

    /**
     * Athena 状态根的 reference 目录（真样本所在地）。
     * 可用 `MEAPET_REFERENCE` 指到别处；找不到就跳过这一格，不把"缺装置"写成失败。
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
     * 人裁 2026-12-13：「都不能完全采信」——判分结论必须落在真带水印的样本上。
     * 脚本读数（`moc3tool.py scan 乐魂.moc3`）：
     * MOC3 v5 | 217 mesh | 69 part | 100 形变器 | 纹理 [0, 1] | 已隐藏 0，
     * 主犯 1（210 ArtMesh185 = 50 分「不挂形变器(A)」）/ 连带 0 / 候选 0。
     */
    @Test
    fun `真样本乐魂原始件判出主犯 1 且逐量与脚本一致`() {
        val f = referenceFile("lehun-markmodel", "2026-12-12", "乐魂.moc3")
        assumeTrue("缺真样本（reference 未就位），跳过真样本判分格", f != null && f.isFile)
        val r = Moc3Analyzer.analyze(f!!.readBytes())
        assertEquals(5, r.version)
        assertEquals(5_468_224, r.size)
        assertEquals(217, r.meshCount)
        assertEquals(69, r.partCount)
        assertEquals(100, r.deformerCount)
        assertEquals(2, r.textureCount)
        assertEquals(0, r.alreadyHidden.size)
        assertEquals("连带", 0, r.linked.size)
        assertEquals("候选", 0, r.candidates.size)
        val p = r.primary.single()
        assertEquals(210, p.index)
        assertEquals("ArtMesh185", p.id)
        assertEquals(50, p.score)
        // 内置上判干净 ≠ 真样本上也对：这一条才是"口径可用"的证据
        assertEquals(1, r.normalTargets.size)
    }

    /**
     * 真样本修完的样子：脚本 fix 的产物与当年那份 `乐魂.fixed.moc3` 逐字节同，
     * 且修完判成干净、只剩 1 个已隐藏（反证 ⑦ 的真样本侧）。
     */
    @Test
    fun `真样本修完判干净且与脚本补丁产物逐字节同`() {
        val src = referenceFile("lehun-markmodel", "2026-12-12", "乐魂.moc3")
        val fixed = referenceFile("lehun-markmodel", "2026-12-12", "乐魂.fixed.moc3")
        assumeTrue("缺真样本（原始件或 .fixed），跳过", src != null && fixed != null && src.isFile && fixed.isFile)
        val tmp = File.createTempFile("caliber-lehun", ".moc3")
        try {
            val res = runBlocking { Moc3Patcher.hide(src!!, tmp, listOf(210)) }
            assertTrue(res.verified)
            assertTrue(res.sameSize)
            assertEquals("脚本 fix 的读数：隐藏 1 个、改动 2 处", 2, res.changedSlots)
            assertArrayEquals("Kotlin 侧补丁必须与脚本 fix 产物逐字节同", fixed!!.readBytes(), tmp.readBytes())
            val after = Moc3Analyzer.analyze(tmp.readBytes())
            assertTrue("修完判干净（这就是要靠 derivedFrom 而不是扫描的原因）", after.isClean)
            assertEquals(listOf(210 to "ArtMesh185"), Moc3Analyzer.hiddenMeshes(tmp.readBytes()))
        } finally { tmp.delete() }
    }

    // ── 5. 清除闸：上限 8 = 脚本 --max-hide 默认值，超过就拒 ──

    @Test
    fun `清除闸上限 8 与脚本一致`() {
        assertEquals(8, Moc3FixGate.MAX_HIDE)
        assertTrue(Moc3FixGate.decide(0) is Moc3FixGate.Decision.Allowed)
        assertTrue(Moc3FixGate.decide(8) is Moc3FixGate.Decision.Allowed)
        val nine = Moc3FixGate.decide(9)
        assertTrue("9 个目标必须硬拒（脚本批量路径是跳过不修，App 不得更宽）", nine is Moc3FixGate.Decision.Refused)
        assertEquals(9, (nine as Moc3FixGate.Decision.Refused).targets)
    }
}
