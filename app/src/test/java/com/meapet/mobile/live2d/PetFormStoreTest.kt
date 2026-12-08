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

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 纹理档位的判据。
 *
 * 用户 2026-10-31 原裁两条铁律：① 上限可以继续调低；② 永远不许高于默认上限。
 * 2026-11-02 改判：加一档「原画质」作为 ② 的**唯一**例外（设计要随实际变化，推翻裁决正常），
 * 于是 ② 收窄成"除原画质哨兵之外，任何取值都不许高于默认上限"——随手填个大数照样被夹。
 * 另锁一条：任何档都不能高过设备单张纹理硬上限。
 */
class PetFormStoreTest {

    /** 一个常见的设备上限，用于把"档位/原画质"与"设备硬顶"两件事分开测。 */
    private val GL_MAX = 4096

    @Test
    fun arbitraryBigNumbersStillClampToDefault() {
        assertEquals(PetFormStore.DEFAULT_MAX_EDGE, PetFormStore.clampMaxEdge(4096))
        assertEquals(PetFormStore.DEFAULT_MAX_EDGE, PetFormStore.clampMaxEdge(Int.MAX_VALUE))
        assertEquals(1024, PetFormStore.clampMaxEdge(1024))
        assertEquals(PetFormStore.MIN_MAX_EDGE, PetFormStore.clampMaxEdge(64))
        assertEquals(PetFormStore.MIN_MAX_EDGE, PetFormStore.clampMaxEdge(-1))
    }

    @Test
    fun effectiveEdgeIsPowerOfTwoOnTheLive2dPath() {
        // 5 张纹理：预算允许 2048，就用满
        assertEquals(2048, PetFormStore.effectiveEdge(2048, 5, GL_MAX, pow2Floor = true))
        // 11/13 张 4K（云吞/玳瑁）：预算把单边压到 1024
        assertEquals(1024, PetFormStore.effectiveEdge(2048, 11, GL_MAX, pow2Floor = true))
        assertEquals(1024, PetFormStore.effectiveEdge(2048, 13, GL_MAX, pow2Floor = true))
        // 用户调低：以用户值为准，且仍是 2 的幂
        assertEquals(512, PetFormStore.effectiveEdge(512, 5, GL_MAX, pow2Floor = true))
        assertEquals(1024, PetFormStore.effectiveEdge(1024, 5, GL_MAX, pow2Floor = true))
        // 极端张数也不会小于下限
        assertEquals(PetFormStore.MIN_MAX_EDGE, PetFormStore.effectiveEdge(2048, 400, GL_MAX, pow2Floor = true))
    }

    @Test
    fun budgetKeepsEstimatedVramUnderControl() {
        for (count in intArrayOf(1, 2, 5, 8, 11, 13, 20)) {
            val edge = PetFormStore.effectiveEdge(2048, count, GL_MAX, pow2Floor = true)
            val vram = count.toLong() * edge.toLong() * edge * 4L * 4L / 3L
            assertTrue("$count 张 / 单边 $edge 的估算显存 $vram 超出预算", vram <= 130L * 1024 * 1024)
        }
    }

    /** 原画质那一档：预算不再参与，只有设备硬上限参与。 */
    @Test
    fun originalEdgeIgnoresBudgetButHonoursDeviceCap() {
        // 13 张 4K 走档位会被压到 1024，走原画质则保持设备上限
        assertEquals(1024, PetFormStore.effectiveEdge(2048, 13, GL_MAX, pow2Floor = true))
        assertEquals(GL_MAX, PetFormStore.effectiveEdge(PetFormStore.ORIGINAL_EDGE, 13, GL_MAX, pow2Floor = true))
        // 设备上限更低时照样夹住——那已经不是画质取舍，是超过就上传失败
        assertEquals(2048, PetFormStore.effectiveEdge(PetFormStore.ORIGINAL_EDGE, 13, 2048, pow2Floor = true))
    }

    /** 档位也不能高过设备上限：2048 档落在只能开 1024 的机器上必须降下来。 */
    @Test
    fun tierIsAlsoCappedByDevice() {
        assertEquals(1024, PetFormStore.effectiveEdge(2048, 5, 1024, pow2Floor = true))
        assertEquals(512, PetFormStore.effectiveEdge(512, 5, 1024, pow2Floor = true))
    }

    /** 问不到设备上限时退回保守值，不把猜测当设备自述。 */
    @Test
    fun unknownDeviceCapFallsBackConservatively() {
        assertEquals(2048, PetFormStore.effectiveEdge(PetFormStore.ORIGINAL_EDGE, 13, 0, pow2Floor = true))
    }

    /** 原画质是**唯一**能越过默认上限的取值；随手填个大数仍然被夹。 */
    @Test
    fun onlyTheSentinelRaisesAboveDefault() {
        assertEquals(PetFormStore.ORIGINAL_EDGE, PetFormStore.clampMaxEdge(PetFormStore.ORIGINAL_EDGE))
        assertEquals(PetFormStore.DEFAULT_MAX_EDGE, PetFormStore.clampMaxEdge(4096))
    }

    /** 给用户看的显存数是算术出来的，不是设备报的——这条锁量级，不锁小数尾数。 */
    @Test
    fun estimatedVramIsPlainArithmetic() {
        val mib = 1024L * 1024L
        // 白毛宝宝 5×2048：约 106 MiB，是这台机器扛得住的那一档
        assertTrue(PetFormStore.estimatedVramBytes(5, 2048) in (100L * mib)..(110L * mib))
        // 玳瑁被预算压到 1024 后：约 69 MiB
        assertTrue(PetFormStore.estimatedVramBytes(13, 1024) in (65L * mib)..(72L * mib))
        // 同一套模型走原画质：约 1.1 GB —— 远超已被 lmkd 杀过的 621 MB 同驻量级，
        // 所以原画质必须是"把数字摆出来 + 用户自己选"，不能做成默认，也不能静默生效
        assertTrue(
            "13 张 4K 走原画质应远超 1 GB，实际 ${PetFormStore.estimatedVramBytes(13, 4096) / mib} MiB",
            PetFormStore.estimatedVramBytes(13, 4096) > 1000L * mib
        )
        // 张数与边长都是线性/平方关系，改算式时这条会先响
        assertEquals(
            PetFormStore.estimatedVramBytes(2, 1024),
            PetFormStore.estimatedVramBytes(1, 1024) * 2
        )
    }

    /**
     * 地板按**采样器配置**分路（用户 2026-11-04 裁「换成零探针的」）。
     *
     * 同一组数（13 张、2048 档、预算允许到 1348）：Live2D 那一路必须落到 1024——
     * 它的采样器是 mipmap + 默认 REPEAT，ES2 下 1348 是 incomplete 纹理，不夹就是整块黑；
     * 立绘那一路的采样器是 GL_LINEAR + CLAMP_TO_EDGE，NPOT 合法，所以它拿 1348。
     */
    @Test
    fun powerOfTwoFloorAppliesOnlyToTheMipmapPath() {
        val glMax = 16383
        assertEquals(1024, PetFormStore.effectiveEdge(2048, 13, glMax, pow2Floor = true))
        assertEquals(1348, PetFormStore.effectiveEdge(2048, 13, glMax, pow2Floor = false))
    }

    /**
     * 如实记着这一格**今天一个像素都没多拿回来**：立绘在生产里恒按 count=1 推档，
     * 而 512/1024/2048 三个档位本来就是 2 的幂、单张又从不被预算夹住
     * （byBudget≈4863），所以换不换分路，立绘算出来的边长一样。
     *
     * 这条断言钉的是"我没有偷偷宣称收益"：41% 面积那一格活在 Live2D 那一路，
     * 而那里的地板有规范依据——要把它拿回来只能动采样器（B 路，缩小会走样）
     * 或升 ES3（C 路，前置实验是"ES3 下 Cubism 跑不跑"，不是 NPOT 探针）。
     */
    @Test
    fun pngPathPaysNothingToday() {
        val glMax = 16383
        for (tier in listOf(512, 1024, 2048)) {
            assertEquals(
                "档位 $tier 下两条路算出同一个边长",
                PetFormStore.effectiveEdge(tier, 1, glMax, pow2Floor = true),
                PetFormStore.effectiveEdge(tier, 1, glMax, pow2Floor = false)
            )
        }
        assertEquals(
            glMax,
            PetFormStore.effectiveEdge(PetFormStore.ORIGINAL_EDGE, 1, glMax, pow2Floor = false)
        )
    }

    // ── 多套模型包（live2d-zip-multi-model-import，用户裁 A）──────────
    // modelsInZip 是纯函数：不碰 org.json、不碰文件系统，所以这一格在 JVM 上测得成
    // （对比之下"写 meta 再读回"那类只能上机——android.jar 里 org.json 是桩）。

    /** 狐坂那个真实包的关键条目（102MB，两套：新版 8192×2、旧版 4096×2）。 */
    private val kosakaEntries = listOf(
        "Wakamo_New/新版若藻模型/若藻.model3.json",
        "Wakamo_New/新版若藻模型/若藻.moc3",
        "Wakamo_New/新版若藻模型/若藻.8192/texture_00.png",
        "Wakamo_New/新版若藻模型/1.motion3.json",
        "Wakamo_Old/旧版若藻模型/mark.model3.json",
        "Wakamo_Old/旧版若藻模型/mark.moc3",
        "Wakamo_Old/旧版若藻模型/mark.4096/texture_00.png",
    )

    @Test
    fun multiModelZipYieldsOneFormPerModel3Json() {
        val models = PetFormStore.modelsInZip(kosakaEntries)
        assertEquals(2, models.size)
        assertEquals("Wakamo_New/新版若藻模型/", models[0].prefix)
        assertEquals("新版若藻模型", models[0].dirHint)
        assertEquals("若藻.model3.json", models[0].modelFileName)
        assertEquals("Wakamo_Old/旧版若藻模型/", models[1].prefix)
        assertEquals("旧版若藻模型", models[1].dirHint)
        // 两套互不嵌套 ⇒ 谁都不该排除对方
        assertTrue(models.all { it.excludedPrefixes.isEmpty() })
    }

    /** 单套包必须与改判前逐字节同形：前缀就是它自己的目录，没有排除项。 */
    @Test
    fun singleModelZipKeepsTheOldShape() {
        val models = PetFormStore.modelsInZip(
            listOf("白毛宝宝.2048/texture_00.png", "mea.model3.json", "白毛宝宝.moc3")
        )
        assertEquals(1, models.size)
        assertEquals("", models[0].prefix)
        assertEquals("mea.model3.json", models[0].modelFileName)
    }

    /** 嵌套包：父模型不能把子模型整支拷进来，否则两套共用纹理、删一套会带走另一套的文件。 */
    @Test
    fun nestedModelDirectoriesAreExcludedFromTheParentSubtree() {
        val models = PetFormStore.modelsInZip(
            listOf(
                "A/a.model3.json",
                "A/shared/tex.png",
                "A/B/b.model3.json",
                "A/B/tex.png",
            )
        )
        assertEquals(2, models.size)
        // 顺序按路径排（"A/B/…" 排在 "A/a.…" 之前），所以按前缀取，不按下标赌顺序
        val parent = models.first { it.prefix == "A/" }
        val child = models.first { it.prefix == "A/B/" }
        assertEquals(listOf("A/B/"), parent.excludedPrefixes)
        assertTrue("子模型不该反过来排除父目录", child.excludedPrefixes.isEmpty())
        assertEquals("b.model3.json", child.modelFileName)
    }

    /** 一个 model3 都没有 ⇒ 空列表，由导入侧报"不是 Live2D 模型"，而不是在这里抛第二种异常。 */
    @Test
    fun zipWithoutModel3YieldsEmptyList() {
        assertTrue(PetFormStore.modelsInZip(listOf("readme.txt", "textures/a.png")).isEmpty())
    }

    /**
     * 条目名字符集：中文打包的模型 zip 常常是 **GBK 名 + EFS 位未置**，
     * 默认按 UTF-8 解会得到一串替换字符，落地文件名与 model3.json 内部的 UTF-8 引用对不上，
     * 症状是"缺少 moc3：若藻.moc3"（狐坂那个 102MB 包实测，raw 字节 d0c2b0e6c8f4…）。
     */
    private fun zipWith(charset: java.nio.charset.Charset, name: String): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        java.util.zip.ZipOutputStream(out, charset).use { zos ->
            zos.putNextEntry(java.util.zip.ZipEntry(name))
            zos.write("{}".toByteArray())
            zos.closeEntry()
        }
        return out.toByteArray()
    }

    private fun firstEntryName(bytes: ByteArray): String {
        var name = "<没读到条目>"
        PetFormStore.openZipStream(java.io.ByteArrayInputStream(bytes)).use { zis ->
            val e = zis.nextEntry
            if (e != null) { name = e.name; zis.closeEntry() }
        }
        return name
    }

    @Test
    fun gbkNamedEntriesDecodeToRealNames() {
        val bytes = zipWith(java.nio.charset.Charset.forName("GBK"), "新版若藻模型/若藻.moc3")
        assertEquals("新版若藻模型/若藻.moc3", firstEntryName(bytes))
    }

    /** UTF-8 命名的包（EFS 位置位）不能因为这条改动而变化——白毛宝宝那套就是这么导进来的。 */
    @Test
    fun utf8FlaggedEntriesStillDecodeAsUtf8() {
        val bytes = zipWith(Charsets.UTF_8, "白毛宝宝.2048/texture_00.png")
        assertEquals("白毛宝宝.2048/texture_00.png", firstEntryName(bytes))
    }

    /**
     * 单层目录的模型也要拿到目录名当线索。
     *
     * 探针包实测到的错：`A/a.model3.json` 与 `A/B/b.model3.json` 同包，
     * 出来却叫 "a" 和 "B"——因为 `base.substringAfterLast('/', "")` 在 base="A"（没有斜杠）时
     * 返回的是兜底值空串，于是那一套掉回"用文件名"那一支，大小写就跟着文件名走了。
     * 名字是用户在列表里唯一能分辨两套的东西，不能靠兜底值碰巧。
     */
    @Test
    fun singleSegmentDirectoryStillYieldsItsName() {
        val models = PetFormStore.modelsInZip(
            listOf("A/a.model3.json", "A/B/b.model3.json")
        )
        val byPrefix = models.associateBy { it.prefix }
        assertEquals("A", byPrefix.getValue("A/").dirHint)
        assertEquals("B", byPrefix.getValue("A/B/").dirHint)
        // 只有 model3 直接躺在包根时才没有目录线索，那时才该退回文件名
        assertTrue(PetFormStore.modelsInZip(listOf("mea.model3.json")).single().dirHint.isEmpty())
    }
}
