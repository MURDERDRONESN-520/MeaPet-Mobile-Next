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
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 区划表纯逻辑测试：小裁剪 JSON 三省形状直喂 [DivisionTable.parse]，
 * 覆盖直辖市假层级、省直辖县级市、街道级与脏 code；无 Android 依赖。
 */
class DivisionTableTest {

    private val sample = """
        [
          {"code":"11","name":"北京市","children":[
            {"code":"1101","name":"市辖区","children":[
              {"code":"110101","name":"东城区","children":[
                {"code":"110101001","name":"东华门街道"},
                {"code":"110101002","name":"景山街道"}
              ]},
              {"code":"110105","name":"朝阳区","children":[
                {"code":"110105014","name":"三里屯街道"}
              ]}
            ]}
          ]},
          {"code":"22","name":"吉林省","children":[
            {"code":"2201","name":"长春市","children":[
              {"code":"220105","name":"朝阳区","children":[]}
            ]}
          ]},
          {"code":"46","name":"海南省","children":[
            {"code":"469001","name":"五指山市","children":[]},
            {"code":"4690","name":"省直辖县级行政区划","children":[
              {"code":"469001x","name":"不应被上级档盖住"}
            ]}
          ]}
        ]
    """.trimIndent()

    private fun table() = DivisionTable.parse(sample)

    @Test
    fun `树与平表都建立`() {
        val t = table()
        assertEquals(3, t.roots.size)
        assertEquals("北京市", t.roots[0].name)
        assertEquals("北京市", t.labelOf("11"))
    }

    @Test
    fun `labelOf 取路径末段`() {
        val t = table()
        assertEquals("北京市", t.labelOf("11"))
        assertEquals("东城区", t.labelOf("110101"))
        assertEquals("东华门街道", t.labelOf("110101001"))
        assertEquals("朝阳区", t.labelOf("110105"))
        assertEquals("朝阳区", t.labelOf("220105"))
    }

    @Test
    fun `未知 code 返回 null`() {
        assertNull(table().labelOf("999999"))
        assertNull(table().pathOf("999999"))
    }

    @Test
    fun `查询串跳过假层级`() {
        val t = table()
        // 直辖市「市辖区」不进查询；上级前缀消歧（北京/长春同名朝阳区）
        assertEquals("北京市 东城区", t.weatherQuery("110101"))
        assertEquals("北京市 朝阳区", t.weatherQuery("110105"))
        assertEquals("吉林省 长春市 朝阳区", t.weatherQuery("220105"))
        assertEquals("北京市 东城区 东华门街道", t.weatherQuery("110101001"))
    }

    @Test
    fun `省直辖县级档跳过后查询仍成立`() {
        val t = table()
        assertEquals("海南省 五指山市", t.weatherQuery("469001"))
    }

    @Test
    fun `street 档级联 initial 反推`() {
        val t = table()
        // depth 0-3 对应省/市/区县/街道
        assertEquals("北京市", t.pathOf("110101001")!![0])
        assertEquals(4, t.pathOf("110101001")!!.size)
        assertNull(t.pathOf("110105000"))
    }

    @Test
    fun `空表与坏输入回空而不崩`() {
        val t = DivisionTable.parse("[]")
        assertEquals(0, t.roots.size)
        assertNull(t.weatherQuery("anything"))
    }

    // ── 级联档位（人测 2026-12-06「街道/乡镇的选项形同虚设」）──────────
    // 钉的是「穿透 dummy 后真实链出几档、每档是什么种类」——原固定四档 + filter{!dummy}
    // 把直辖市三档滤空、把省直辖县级市连带滤掉，这里逐个形状钉死。

    /** 直辖市：省直接子级全是 dummy（市辖区），穿透后真实链是 省→区县→街道 三档。 */
    @Test
    fun `直辖市穿透后三档可选到街道`() {
        val t = table()
        val bj = t.roots.first { it.name == "北京市" }
        // 直接 children 只有一个 dummy「市辖区」——原实现 filter 后 cities 空，三档全灭
        assertEquals(1, bj.children.size)
        assertTrue("北京市直接子级是 dummy", bj.children[0].name in DivisionTableData.DUMMY_NAMES)
        // realChildren 穿透：dummy 的真实下级（区县）上提
        assertEquals(listOf("东城区", "朝阳区"), bj.realChildren.map { it.name })

        // 只选省 → 省档 + 区县档（穿透后的），不该再有街道档（还没选区县）
        val afterProvince = cascadeLevels(t.roots, listOf(bj))
        assertEquals(listOf(CascadeKind.PROVINCE, CascadeKind.DISTRICT), afterProvince.map { it.kind })
        assertTrue("区县档不给不选", afterProvince[1].options.none { it.name in DivisionTableData.DUMMY_NAMES })

        // 选到区县 → 省 + 区县 + 街道（带不选）三档齐全
        val dongcheng = bj.realChildren.first { it.name == "东城区" }
        val afterDistrict = cascadeLevels(t.roots, listOf(bj, dongcheng))
        assertEquals(listOf(CascadeKind.PROVINCE, CascadeKind.DISTRICT, CascadeKind.STREET), afterDistrict.map { it.kind })
        assertTrue("街道档给不选", afterDistrict[2].allowNone)
        assertEquals(listOf("东华门街道", "景山街道"), afterDistrict[2].options.map { it.name })
    }

    /** 普通省辖市：真实链 省→市→区县→街道 四档，中间那档是 CITY。 */
    @Test
    fun `省辖市四档中间是城市`() {
        val t = DivisionTable.parse("""
            [{"code":"13","name":"河北省","children":[
              {"code":"1301","name":"石家庄市","children":[
                {"code":"130102","name":"长安区","children":[
                  {"code":"130102001","name":"建北街道"}]}]}]}]
        """.trimIndent())
        val hb = t.roots[0]
        val sjz = hb.realChildren[0]
        val levels = cascadeLevels(t.roots, listOf(hb, sjz, sjz.realChildren[0]))
        assertEquals(listOf(CascadeKind.PROVINCE, CascadeKind.CITY, CascadeKind.DISTRICT, CascadeKind.STREET),
            levels.map { it.kind })
    }

    /** 混合档（实测 4 例：河南城市档里混 6 位济源市）按最浅位数归 CITY，济源市仍可达其街道。 */
    @Test
    fun `混合档按最浅位数归类`() {
        val t = DivisionTable.parse("""
            [{"code":"41","name":"河南省","children":[
              {"code":"4101","name":"郑州市","children":[
                {"code":"410102","name":"中原区","children":[{"code":"410102001","name":"庙街街道"}]}]},
              {"code":"4190","name":"省直辖县级行政区划","children":[
                {"code":"419001","name":"济源市","children":[
                  {"code":"419001001","name":"济源市沁园街道"}]}]}]}]
        """.trimIndent())
        val hn = t.roots[0]
        // 穿透后城市档候选：郑州市 + 济源市（dummy「省直辖…」的真实下级上提，不再被整档滤掉）
        val cityCandidates = hn.realChildren
        assertEquals(listOf("郑州市", "济源市"), cityCandidates.map { it.name })
        // 混合（4 位 + 6 位）按最浅 → CITY
        assertEquals(CascadeKind.CITY, cascadeKindOf(cityCandidates))
        // 选济源市 → 下一档就是它的街道，链路完整
        val jiyuan = cityCandidates.first { it.name == "济源市" }
        val afterJiyuan = cascadeLevels(t.roots, listOf(hn, jiyuan))
        assertEquals(listOf(CascadeKind.PROVINCE, CascadeKind.CITY, CascadeKind.STREET), afterJiyuan.map { it.kind })
    }

    /** realChainOf：街道 code 反推真实节点链（直辖市三层、dummy 不在链内）。 */
    @Test
    fun `realChainOf 反推真实节点链`() {
        val t = table()
        val chain = t.realChainOf("110101001")!! // 北京市 市辖区 东城区 东华门街道
        assertEquals(listOf("北京市", "东城区", "东华门街道"), chain.map { it.name })
        // 区县 code → 两层
        assertEquals(listOf("北京市", "东城区"), t.realChainOf("110101")!!.map { it.name })
        // 省直辖县级市的街道（dummy 在中间）：河南省 → 济源市 → 街道，dummy 不进链
        val hn = DivisionTable.parse("""
            [{"code":"41","name":"河南省","children":[
              {"code":"4190","name":"省直辖县级行政区划","children":[
                {"code":"419001","name":"济源市","children":[{"code":"419001001","name":"济源市沁园街道"}]}]}]}]
        """.trimIndent())
        assertEquals(listOf("河南省", "济源市", "济源市沁园街道"), hn.realChainOf("419001001")!!.map { it.name })
        assertNull(t.realChainOf(""))
        assertNull(t.realChainOf("999999"))
    }
}
