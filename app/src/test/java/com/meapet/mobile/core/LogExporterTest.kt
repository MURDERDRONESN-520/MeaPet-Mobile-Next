/*
 * Copyright (c) 2026 llz121517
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

import org.junit.Assert.assertArrayEquals
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

/**
 * LogExporter 的纯 JVM 单测（不依赖 Android 运行时）。
 *
 * 核心断言：tombstone protobuf 含 ≥0x80 的高位字节与内嵌换行符，写出后必须逐字节一致。
 * 历史上 writeTombstones() 经 BufferedWriter（字符流）写出，高位字节被替换成
 * U+FFFD（ef bf bd），解出的 pid/tid 全是垃圾值——此测试防止该回归。
 */
class LogExporterTest {

    @Test
    fun `tombstone protobuf 高位字节逐字节原样写出`() {
        // 伪造一段 tombstone proto：0x0A 是 field tag，高位字节与内嵌换行都要保住
        val proto = byteArrayOf(
            0x0A, 0x04, 0x80.toByte(), 0xFF.toByte(), 0xFE.toByte(), 0x0A,
            0x0A, 0x02, 0xEF.toByte(), 0xBF.toByte(), 0xBD.toByte(),
        )
        val out = ByteArrayOutputStream()
        writeTombstoneBytes(ByteArrayInputStream(proto), out)
        assertArrayEquals("protobuf 字节被改写", proto, out.toByteArray())
    }
}