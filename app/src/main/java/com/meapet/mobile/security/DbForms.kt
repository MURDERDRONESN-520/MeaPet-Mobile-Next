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

package com.meapet.mobile.security

import java.io.File

/**
 * 库形态判据（加密开关库级转换的公共底座）。
 *
 * 「库头优先」：库文件在且非空时，形态由头 16 字节定——明文 SQLite 魔数即明态，
 * 否则密态（损坏档归密态处置，开库自会报错）。口令 blob 只当钥源，不再当形态信号：
 * 转换窗口的崩溃组合（blob 已落、库还明）若仍看 blob，重启会把明库带钥强开，
 * 读路静默空答——数据看起来没了。库头对一切崩溃窗口鲁棒。
 */
object DbForms {
    private val PLAINTEXT_MAGIC = "SQLite format 3\u0000".toByteArray(Charsets.US_ASCII)

    /** 在盘且头 16 字节为明文魔数。0 字节空档不算（sqlite 语义里空档 = 待建库）。 */
    fun isPlaintext(file: File): Boolean {
        if (!file.isFile || file.length() < PLAINTEXT_MAGIC.size.toLong()) return false
        val head = ByteArray(PLAINTEXT_MAGIC.size)
        file.inputStream().use { ins ->
            var read = 0
            while (read < head.size) {
                val n = ins.read(head, read, head.size - read)
                if (n < 0) return false
                read += n
            }
        }
        return head.contentEquals(PLAINTEXT_MAGIC)
    }

    /** 在盘、非空、且不是明文魔数——密态库（损坏档也归这，开库自会报错）。 */
    fun isCipherish(file: File): Boolean = file.isFile && file.length() > 0L && !isPlaintext(file)
}
