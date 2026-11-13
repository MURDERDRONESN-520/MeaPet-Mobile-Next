package com.meapet.mobile.tts

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Supertonic 前端与 supertonic-py `UnicodeProcessor._preprocess_text` 的 parity 钉测（L5-G #179）。
 *
 * 全部期望串由 Python 参考实机生成（st_helper，lang=en），钉住移植逐字对齐：
 * NFKD、emoji 剥离、符号替换、表达式展开、标点贴边、引号去重、空白压缩、终止句点、语言标签。
 */
class SupertonicFrontendTest {

    private fun wrapped(input: String) = SupertonicFrontend.preprocess(input)

    @Test
    fun `常规句保持原样并带标签`() {
        assertEquals("<en>It costs $3.50 today.</en>", wrapped("It costs $3.50 today."))
        assertEquals("<en>Dr. Smith will see you now.</en>", wrapped("Dr. Smith will see you now."))
        assertEquals("<en>Battery is at 85 percent.</en>", wrapped("Battery is at 85 percent."))
        assertEquals("<en>Today is 2026-11-13.</en>", wrapped("Today is 2026-11-13."))
    }

    @Test
    fun `e_dot_g_g 无逗号原样保留 带逗号展开`() {
        // 参考实现只展开带逗号的 "e.g.," / "i.e.,"；"e.g. this"（无逗号）不动——与 Python 一致
        assertEquals("<en>e.g. this and i.e. that.</en>", wrapped("e.g. this and i.e. that."))
        assertEquals(
            "<en>for example, this and that is, that.</en>",
            wrapped("e.g., this and i.e., that.")
        )
    }

    @Test
    fun `连字符引号替换但 NFKD 先分解不换行连字符`() {
        // U+2011 --(NFKD)--> U+2010（替换表只含 U+2011/2013/2014，U+2010 留下）；U+2013 -> "-"
        assertEquals(
            "<en>Wi\u2010Fi - the \"smart\" quote's test.</en>",
            wrapped("Wi\u2011Fi \u2013 the \u201Csmart\u201D quote\u2019s test")
        )
    }

    @Test
    fun `emoji 整段剥离`() {
        assertEquals("<en>party sun.</en>", wrapped("\uD83C\uDF89 party \u2600 sun"))
    }

    @Test
    fun `下划线斜杠竖线井号变空格`() {
        assertEquals("<en>hello world next week.</en>", wrapped("hello_world/next|week"))
    }

    @Test
    fun `连续空白压缩且 NBSP 经 NFKD 变普通空格`() {
        assertEquals("<en>text with trailing spaces.</en>", wrapped("text with  trailing   spaces"))
        assertEquals("<en>a b.</en>", wrapped("a\u00A0b"))
    }

    @Test
    fun `缩写结尾不补句点 其余补`() {
        assertEquals("<en>Mt. Fuji.</en>", wrapped("Mt. Fuji"))
        assertEquals("<en>ends with quote\"</en>", wrapped("ends with quote\""))
    }

    @Test
    fun `标点贴边`() {
        assertEquals(
            "<en>price, please. really! yes? ok; fine: cool' dude.</en>",
            wrapped("price , please . really ! yes ? ok ; fine : cool ' dude")
        )
    }

    @Test
    fun `引号去重在反引号转单引号之后`() {
        assertEquals(
            "<en>\"double\" and'single' and'back'</en>",
            wrapped("\"\"double\"\" and ''single'' and ``back``")
        )
    }

    @Test
    fun `空输入得到仅句点`() {
        assertEquals("<en>.</en>", wrapped(""))
    }

    @Test
    fun `特殊符号与反斜杠剥离`() {
        assertEquals("<en>and backslash.</en>", wrapped("\u2665\u2606\u2661\u00A9 and back\\slash"))
    }

    @Test
    fun `箭头括号井号反引号重音符处理与参考一致`() {
        // ´(U+00B4) 先被 NFKD 分解为 空格+U+0301，替换表落空；组合符保留（查表阶段落 -1）
        assertEquals(
            "<en>left right bracket hash under'tick \u0301acute.</en>",
            wrapped("\u2192left \u2190right [bracket] #hash _under `tick \u00B4acute")
        )
    }

    @Test
    fun `at 展开与百分号保留`() {
        assertEquals("<en>email me at foo at bar.com.</en>", wrapped("email me at foo@bar.com"))
        assertEquals("<en>3rd time, 85% sure, v1.8.0.</en>", wrapped("3rd time, 85% sure, v1.8.0"))
    }

    @Test
    fun `码点查表 表外落负一 代理对单元逐个落表`() {
        val indexer = ShortArray(65536).also { table ->
            table['<'.code] = 1
            table['e'.code] = 2
            table['n'.code] = 3
            table['>'.code] = 4
            table['.'.code] = 13
            table['A'.code] = 5
            table['z'.code] = 6
            table['/'.code] = -1   // 真实表里 "/" 即表外（-1）；空格映射到 0；这里显式登记钉住表外路径
            table[0xD83D] = -1
            table[0xDE00] = -1     // 真实表代理区整段 -1
        }
        val ids = SupertonicFrontend.toCodepointIds("<en>Az.</en>", indexer)
        // 闭合标签里的 "/" 未注册 → -1，与表外字符同等待遇
        assertEquals(
            listOf(1L, 2L, 3L, 4L, 5L, 6L, 13L, 1L, -1L, 2L, 3L, 4L),
            ids.toList()
        )
        // 表外（未注册码点）= -1；代理对按两个 UTF-16 单元各自查表（emoji 已在前一步剥离）
        val astral = SupertonicFrontend.toCodepointIds("\uD83D\uDE00", indexer)
        assertEquals(listOf(-1L, -1L), astral.toList())
    }
}
