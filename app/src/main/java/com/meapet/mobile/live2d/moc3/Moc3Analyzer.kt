/*
 * Copyright (c) 2026 MURDERDRONESN-520
 *
 * SPDX-License-Identifier: MIT
 *
 * Permission is hereby granted, free of charge, to any person obtaining a copy
 * of this software and associated documentation files (the "Software"), to deal
 * in the Software without restriction, including without limitation the rights
 * to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
 * copies of the Software, and to permit persons to whom the Software is
 * furnished to do so, subject to the following conditions:
 *
 * The above copyright notice and this permission notice shall be included in all
 * copies or substantial portions of the Software.
 *
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
 * IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
 * FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
 * AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
 * LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
 * OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
 * SOFTWARE.
 */

package com.meapet.mobile.live2d.moc3

/**
 * 注入网格的指纹分析与分级。
 *
 * 逐行对照 `moc3tool.py` 的 `Model`（`_build` / `score` / `hidden`）：
 * 判据代号 A–I 与分值必须与脚本完全一致，否则同一个文件在 App 里会判出不同结果。
 *
 * 输出三级：
 * - [Finding.Tier.PRIMARY] 主犯（≥50 分）：结构指纹明确，清除后不影响正常渲染
 * - [Finding.Tier.LINKED]  连带（+35）：与主犯共用同一个孤立 part，一并清才彻底
 * - [Finding.Tier.CANDIDATE] 低分候选（35–49）：有疑点但证据不足，深度模式才会清
 */
internal object Moc3Analyzer {

    /** 主犯阈值：与脚本 `score() >= 50` 一致。 */
    private const val PRIMARY_SCORE = 50

    /** 候选区间下界：与脚本 `35 <= score < 50` 一致。 */
    private const val CANDIDATE_SCORE = 35

    enum class Tier { PRIMARY, LINKED, CANDIDATE }

    /** 单个 ArtMesh 的判定结果。 */
    data class Finding(
        val index: Int,
        val id: String,
        val score: Int,
        val tier: Tier,
        /** 命中判据的说明，如「不挂形变器(A)」「UV覆盖82%(C)」。 */
        val reasons: List<String>,
        val hidden: Boolean,
        val vertexCount: Int,
        val triangleCount: Int,
        val textureIndex: Int,
    )

    /** 一次分析的总览。 */
    data class Report(
        val size: Int,
        val version: Int,
        val meshCount: Int,
        val partCount: Int,
        val deformerCount: Int,
        val textureCount: Int,
        val parameterCount: Int,
        val canvasW: Float,
        val canvasH: Float,
        val alreadyHidden: List<Finding>,
        val primary: List<Finding>,
        val linked: List<Finding>,
        val candidates: List<Finding>,
    ) {
        /** 普通清除的目标（主犯 + 连带）。 */
        val normalTargets: List<Finding> get() = primary + linked

        /** 深度清除的目标（再并上候选）。 */
        val deepTargets: List<Finding> get() = primary + linked + candidates

        /** 没有任何可疑网格（但可能已是被修过的文件）。 */
        val isClean: Boolean get() = primary.isEmpty() && linked.isEmpty() && candidates.isEmpty()
    }

    /**
     * 分析一个 MOC3。解析失败抛 [Moc3Format.Error]，由调用方转成 UI 提示。
     *
     * 复杂度 O(n·v)：n 为 ArtMesh 数、v 为每网格顶点数。内置模型（148 网格）在
     * 低端机上大约 10–30ms，可放在后台线程；上千网格的模型建议加进度回调。
     */
    fun analyze(bytes: ByteArray): Report {
        val moc = Moc3File(bytes)

        val ids = moc.strings("art_mesh.ids")
        val n = ids.size
        val vertexCounts = moc.ints("art_mesh.position_index_counts")
        val indexCounts = moc.ints("art_mesh.vertex_counts")
        val kfBegin = moc.ints("art_mesh.keyform_begin_indices")
        val kfCount = moc.ints("art_mesh.keyform_counts")
        val kfPosBegin = moc.ints("art_mesh_keyform.keyform_position_begin_indices")
        val kfPos = moc.floats("keyform_position.xys")
        val uv = moc.floats("uv.xys")
        val uvBegin = moc.ints("art_mesh.uv_begin_indices")
        val textureIdx = moc.ints("art_mesh.texture_indices")
        val parentPart = moc.ints("art_mesh.parent_part_indices")
        val parentDeformer = moc.ints("art_mesh.parent_deformer_indices")
        val visibles = moc.ints("art_mesh.visibles")

        fun at(arr: IntArray, i: Int, def: Int = 0): Int = if (i < arr.size) arr[i] else def

        // ── 逐网格基础量 ──
        data class Row(
            val i: Int,
            val id: String,
            val vtx: Int,
            val tris: Int,
            val tex: Int,
            val part: Int,
            val pd: Int,
            val vis: Int,
            val uvArea: Float,
            val uvOob: Boolean,
            val dens: Float,
        ) {
            var score = 0
            val why = mutableListOf<String>()
        }

        val rows = ArrayList<Row>(n)
        for (i in 0 until n) {
            val nv = at(vertexCounts, i)
            var uvArea = 0f
            var uvOob = false
            if (nv > 0 && i < uvBegin.size) {
                val start = uvBegin[i]
                val end = start + nv * 2
                if (end <= uv.size) {
                    var minU = Float.MAX_VALUE; var maxU = -Float.MAX_VALUE
                    var minV = Float.MAX_VALUE; var maxV = -Float.MAX_VALUE
                    var k = start
                    while (k < end) {
                        val u = uv[k]; val v = uv[k + 1]
                        if (u < minU) minU = u; if (u > maxU) maxU = u
                        if (v < minV) minV = v; if (v > maxV) maxV = v
                        k += 2
                    }
                    if (maxU >= minU && maxV >= minV) {
                        uvArea = (maxU - minU) * (maxV - minV)
                        uvOob = minU < -0.01f || maxU > 1.01f || minV < -0.01f || maxV > 1.01f
                    }
                }
            }

            var w = 0f; var h = 0f
            if (nv > 0 && i < kfBegin.size && kfBegin[i] < kfPosBegin.size) {
                val s = kfPosBegin[kfBegin[i]]
                val end = s + nv * 2
                if (end <= kfPos.size) {
                    var minX = Float.MAX_VALUE; var maxX = -Float.MAX_VALUE
                    var minY = Float.MAX_VALUE; var maxY = -Float.MAX_VALUE
                    var k = s
                    while (k < end) {
                        val x = kfPos[k]; val y = kfPos[k + 1]
                        if (x < minX) minX = x; if (x > maxX) maxX = x
                        if (y < minY) minY = y; if (y > maxY) maxY = y
                        k += 2
                    }
                    if (maxX >= minX && maxY >= minY) { w = maxX - minX; h = maxY - minY }
                }
            }
            val tris = at(indexCounts, i) / 3
            val dens = if (w * h > 1e-12f) tris / (w * h) else 0f

            rows += Row(
                i = i,
                id = ids[i],
                vtx = nv,
                tris = tris,
                tex = at(textureIdx, i, -1),
                part = at(parentPart, i, -1),
                pd = at(parentDeformer, i, -1),
                vis = at(visibles, i, 1),
                uvArea = uvArea,
                uvOob = uvOob,
                dens = dens,
            )
        }

        // ── 统计量：贴图分布、part 成员数、面密度中位数 ──
        val partCount = moc.strings("part.ids").size
        val texCount = HashMap<Int, Int>()
        val partMembers = HashMap<Int, Int>()
        for (r in rows) {
            texCount[r.tex] = (texCount[r.tex] ?: 0) + 1
            partMembers[r.part] = (partMembers[r.part] ?: 0) + 1
        }
        val densValues = rows.map { it.dens }.filter { it > 0f }
        val densMedian = if (densValues.isEmpty()) 1f else median(densValues)

        // ── 打分（A–H）──
        for (r in rows) {
            if (r.vis == 0) {
                r.score = 0
                r.why += "已隐藏"
                continue
            }
            var s = 0
            if (r.pd < 0) { s += 50; r.why += "不挂形变器(A)" }
            if ((texCount[r.tex] ?: 0) <= 2 && r.pd < 0) { s += 20; r.why += "独占贴图(B)" }
            if (r.uvArea >= 0.25f) { s += 25; r.why += "UV覆盖${(r.uvArea * 100).toInt()}%(C)" }
            if (r.uvArea > 0f && r.uvArea <= 1e-4f) { s += 10; r.why += "纯色片(D)" }
            if (r.i >= n - 5) { s += 10; r.why += "位于数组尾部(E)" }
            // F 判据口径 = 脚本 `0 < part < len(part.ids)`（moc3tool.py:325）。
            // 人裁 2026-12-13「在转换上应完全以原脚本为准」：旧写法 `part >= 0` 把 part 0 也算孤立成员，
            // 内置 mea.moc3 的 114/115/116 因此在 App 侧各多得 10 分（Moc3CaliberTest 钉这条）。
            if (r.part > 0 && r.part < partCount && (partMembers[r.part] ?: 99) <= 3) {
                s += 10; r.why += "孤立part成员${partMembers[r.part]}(F)"
            }
            if (r.uvOob) { s += 5; r.why += "UV出界(G)" }
            if (densMedian > 0f && r.dens > 20f * densMedian) { s += 5; r.why += "面密度异常(H)" }
            r.score = s
        }

        // ── I：与主犯同处一个孤立 part 的连带 ──
        val primaryRows = rows.filter { it.score >= PRIMARY_SCORE }
        val primaryIdx = primaryRows.map { it.i }.toHashSet()
        val primaryByPart = primaryRows.filter { it.part >= 0 }.map { it.part }.toHashSet()
        val linkedRows = mutableListOf<Row>()
        for (r in rows) {
            if (r.i in primaryIdx || r.vis == 0) continue
            if (r.part >= 0 && (partMembers[r.part] ?: 99) <= 3 && r.part in primaryByPart) {
                r.score += 35
                r.why += "与主犯同孤立part(I)"
                linkedRows += r
            }
        }
        val linkedIdx = linkedRows.map { it.i }.toHashSet()
        val candidateRows = rows.filter {
            it.score in CANDIDATE_SCORE until PRIMARY_SCORE && it.i !in primaryIdx && it.i !in linkedIdx
        }

        fun toFinding(r: Row, tier: Tier) = Finding(
            index = r.i,
            id = r.id,
            score = r.score,
            tier = tier,
            reasons = r.why.toList(),
            hidden = r.vis == 0,
            vertexCount = r.vtx,
            triangleCount = r.tris,
            textureIndex = r.tex,
        )

        val hiddenRows = rows.filter { it.vis == 0 }

        // ── 画布（与脚本一致：所有带 keyform 的网格 bbox）──
        var minX = Float.MAX_VALUE; var maxX = -Float.MAX_VALUE
        var minY = Float.MAX_VALUE; var maxY = -Float.MAX_VALUE
        for (i in 0 until n) {
            val nv = at(vertexCounts, i)
            if (nv <= 0 || i >= kfBegin.size || kfBegin[i] >= kfPosBegin.size) continue
            val s = kfPosBegin[kfBegin[i]]
            val end = s + nv * 2
            if (end > kfPos.size) continue
            var k = s
            while (k < end) {
                val x = kfPos[k]; val y = kfPos[k + 1]
                if (x < minX) minX = x; if (x > maxX) maxX = x
                if (y < minY) minY = y; if (y > maxY) maxY = y
                k += 2
            }
        }
        val canvasW = if (maxX >= minX) maxX - minX else 0f
        val canvasH = if (maxY >= minY) maxY - minY else 0f

        return Report(
            size = moc.size,
            version = moc.version,
            meshCount = n,
            partCount = partCount,
            deformerCount = moc.strings("deformer.ids").size,
            textureCount = texCount.keys.count { it >= 0 },
            parameterCount = moc.strings("parameter.ids").size,
            canvasW = canvasW,
            canvasH = canvasH,
            alreadyHidden = hiddenRows.map { toFinding(it, Tier.CANDIDATE) },
            primary = primaryRows.map { toFinding(it, Tier.PRIMARY) },
            linked = linkedRows.map { toFinding(it, Tier.LINKED) },
            candidates = candidateRows.map { toFinding(it, Tier.CANDIDATE) },
        )
    }

    /** 与 Python `statistics.median` 同口径：偶数个取中间两数平均。 */
    private fun median(values: List<Float>): Float {
        val sorted = values.sorted()
        val mid = sorted.size / 2
        return if (sorted.size % 2 == 1) sorted[mid]
        else (sorted[mid - 1] + sorted[mid]) / 2f
    }

    /** 校验用：列出已隐藏的网格（对应脚本 `verify` 子命令）。 */
    fun hiddenMeshes(bytes: ByteArray): List<Pair<Int, String>> {
        val moc = Moc3File(bytes)
        val ids = moc.strings("art_mesh.ids")
        val visibles = moc.ints("art_mesh.visibles")
        return ids.indices
            .filter { it < visibles.size && visibles[it] == 0 }
            .map { it to ids[it] }
    }
}
