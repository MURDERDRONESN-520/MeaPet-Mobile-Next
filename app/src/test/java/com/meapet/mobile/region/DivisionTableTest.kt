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
}
