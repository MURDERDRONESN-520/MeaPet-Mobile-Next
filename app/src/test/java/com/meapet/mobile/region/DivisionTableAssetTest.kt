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

package com.meapet.mobile.region

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 跑**实际出厂的 pcas.json 资产**（不是合成样本）——钉「级联修复对真数据生效」。
 *
 * 为什么不走 Robolectric 的 assets：实测（AssetProbeTest 那轮）Robolectric 的 asset manager
 * 列不出也开不了这个资产（`assets.list("region")` 空、`open` FileNotFoundException）——
 * 它只挂了合成占位。但同一份文件在测试 cwd（模块目录 `app/`）下从磁盘可达，
 * 与打包进 APK 的是同字节（`app/src/main/assets/region/pcas.json`，1,926,845 字节）。
 * 磁盘直读喂 [DivisionTable.parse] 与运行时 `load` 走的是同一条解析路，故足以钉真数据。
 *
 * 断言里的数字都是先跑脚本从资产读出的现值（2026-12-06），不是估的。
 */
class DivisionTableAssetTest {

    /** 从测试工作目录向上找真实资产；找不到即失败（环境变了要看得见）。 */
    private fun assetText(): String {
        var dir: File? = File("").absoluteFile
        var hops = 0
        while (dir != null && hops < 6) {
            for (rel in listOf("src/main/assets/region/pcas.json", "app/src/main/assets/region/pcas.json")) {
                val f = File(dir, rel)
                if (f.isFile) return f.readText()
            }
            dir = dir.parentFile; hops++
        }
        throw IllegalStateException("找不到真实 pcas.json 资产（cwd=${File("").absolutePath}）")
    }

    private fun table(): DivisionTableData = DivisionTable.parse(assetText())

    /** 修复前的症状：北京用户选不到区县也选不到街道（cities 被 dummy 滤空 → 三档全灭）。 */
    @Test
    fun `北京穿透后可选到街道`() {
        val t = table()
        val bj = t.roots.first { it.name == "北京市" }
        assertEquals("北京直接子级只有 dummy 市辖区", listOf("市辖区"), bj.children.map { it.name })
        assertEquals("穿透后 16 个区县可达", 16, bj.realChildren.size)

        val cyq = bj.realChildren.first { it.name == "朝阳区" }
        val levels = cascadeLevels(t.roots, listOf(bj, cyq))
        assertEquals(listOf(CascadeKind.PROVINCE, CascadeKind.DISTRICT, CascadeKind.STREET), levels.map { it.kind })
        assertEquals("朝阳区 43 个街道", 43, levels[2].options.size)
        assertTrue("街道档给不选", levels[2].allowNone)
    }

    /** 修复前的症状二：河南「省直辖县级行政区划」整档被滤掉，济源市连带不可选。 */
    @Test
    fun `河南济源市可达其街道`() {
        val t = table()
        val hn = t.roots.first { it.name == "河南省" }
        assertEquals("河南二级 18 个", 18, hn.children.size)
        // 穿透后 dummy 档的真实下级（济源市等）上提进城市档
        assertEquals("穿透后 18 个候选", 18, hn.realChildren.size)
        val jiyuan = hn.realChildren.first { it.name == "济源市" }
        assertEquals(CascadeKind.CITY, cascadeKindOf(hn.realChildren))
        val levels = cascadeLevels(t.roots, listOf(hn, jiyuan))
        assertEquals(listOf(CascadeKind.PROVINCE, CascadeKind.CITY, CascadeKind.STREET), levels.map { it.kind })
        assertEquals("济源市 16 个下级", 16, levels[2].options.size)
    }

    /** 全表街道条目数（资产完整性：修复没把任何真实条目弄丢）。 */
    @Test
    fun `全表四万一千余街道条目都在`() {
        val t = table()
        val streets = t.roots.sumOf { countStreets(it) }
        assertEquals(41352, streets)
    }

    private fun countStreets(node: DivisionNode): Int =
        (if (node.code.length == DivisionTableData.STREET_CODE_DIGITS) 1 else 0) +
            node.children.sumOf { countStreets(it) }
}
