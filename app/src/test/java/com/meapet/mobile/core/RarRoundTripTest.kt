/*
 * Copyright (c) 2026 FlexiAtom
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

package com.meapet.mobile.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * RAR 往返测试——六种格式里唯一没法现场构建的（junrar 只读不写，JVM 造不出 rar），
 * 改用 junrar 官方测试套的真样本当 fixture。
 *
 * fixture 来源：junrar 测试套件
 * （https://github.com/junrar/junrar 的 src/test/resources/com/github/junrar/），
 * 纯测试数据文件（RAR4×3 + RAR5×2，合计不足 1KB），不是 UnRAR 程序代码——
 * UnRAR 许可证约束的是 UnRAR 程序本身，不延伸到归档数据。
 *
 * 断言刻意宽松：验的是「统一读口对真 rar 文件走得通」——魔数识别 → 物化临时文件 →
 * junrar 顺序迭代 → 逐条读到 EOF → close 清理临时文件；不验 junrar 解码正确性。
 * 2026-12-26 用户报「7z 好了 rar 还不行」时 rar 路径零测试覆盖，这次补上。
 */
class RarRoundTripTest {

    @get:Rule
    val tmp = TemporaryFolder()

    @Before
    fun setUp() {
        // 物化目录指到测试临时目录：顺带验证 close 后临时文件被清掉
        ArchiveStream.tempDir = tmp.root
    }

    private fun fixtureStream(name: String) =
        checkNotNull(javaClass.classLoader.getResourceAsStream("junrar-fixtures/$name")) {
            "测试 fixture 缺失：junrar-fixtures/$name"
        }

    /** 走一遍统一读口：返回条目数与读到的总字节数；任何一步抛错测试即挂。 */
    private fun roundTrip(name: String): Pair<Int, Long> {
        var entries = 0
        var bytes = 0L
        ArchiveStream.open(fixtureStream(name), name).use { arch ->
            while (true) {
                val e = arch.nextEntry() ?: break
                entries++
                if (!e.isDirectory) {
                    val buf = ByteArray(8192)
                    while (true) {
                        val n = arch.read(buf)
                        if (n < 0) break
                        bytes += n
                    }
                }
                arch.closeEntry()
            }
        }
        assertTrue("$name 应至少有一个条目", entries >= 1)
        // close 后物化的临时文件必须被清掉（不堆 cache）
        val left = tmp.root.listFiles { x -> x.name.startsWith("meapet-archive-") }?.size ?: 0
        assertEquals("$name 的临时文件没清干净", 0, left)
        return entries to bytes
    }

    @Test
    fun rar4_roundTrip() {
        val (entries, _) = roundTrip("rar4.rar")
        assertTrue("RAR4 样本应有内容", entries >= 1)
    }

    @Test
    fun rar5_roundTrip() {
        roundTrip("rar5.rar")
    }

    @Test
    fun rar5NoChecksum_roundTrip() {
        roundTrip("rar5-nochecksum.rar")
    }

    @Test
    fun basicFixture_roundTrip() {
        roundTrip("test.rar")
    }

    @Test
    fun unicodeNames_roundTrip() {
        // 非 ASCII 条目名（RAR4 unicode 名路径）——落地文件名对不上的老毛病别在这复发
        roundTrip("unicode.rar")
    }
}