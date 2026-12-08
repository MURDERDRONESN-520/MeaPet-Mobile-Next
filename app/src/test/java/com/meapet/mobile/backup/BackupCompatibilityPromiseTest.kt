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

package com.meapet.mobile.backup

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 数据兼容承诺：1.9.0 必须能导入对外承诺的全部历史版本包。
 *
 * 承诺两层制（data-forward-conversion-module）：
 * - 覆盖安装：只做最近一次改动的转换（单向向前链）；
 * - 导入：兼容以往所有导出包——本测试钉死这一层。
 *
 * 对外承诺的七源 + 本版：
 * - llz 1.9.0（appVersion=1.9.0-*，compaction 类，chat/memory schema=1）
 * - 我方 1.8.0 / 1.8.1-beta.1 / 1.8.1（无 appVersion，chat/memory schema 1 或 2）
 * - 我方 1.8.2 / 1.8.3 / 1.8.4（schema=2，NATIVE 直通）
 * - 我方 1.9.0（当前，schema=2，NATIVE 直通）
 *
 * 1.8.1→1.9.0 交换格式 schema 无变化——本版包是 NATIVE、天然能读六源（映射表 + 单向链现成）。
 * 1.9.0 新增 `attachments` 备份类别（schema 1）与 Room chat 6→7（attachment 列）：
 * 旧包无该条目/列 → 导入天然兼容；新版带附件的包旧版读不了，属既有「降级无路径」口径。
 */
class BackupCompatibilityPromiseTest {

    /** 每条是"源版本 → 它的源签名 + 条目 schema"。 */
    private data class PromisedSource(
        val label: String,
        val manifest: BackupManifest,
        val expected: BackupContentMapper.Source,
    )

    private fun manifestOf(appVersion: String, vararg entries: ManifestEntry) =
        BackupManifest(format = 1, createdAt = "2026-11-28T00:00:00Z", appVersion = appVersion, entries = entries.toList())

    private val promised = listOf(
        PromisedSource(
            "llz 1.9.0",
            manifestOf(
                "1.9.0-468caef8c",
                ManifestEntry("settings", 1, 100, "files/settings"),
                ManifestEntry("chat", 1, 100, "files/chat"),
                ManifestEntry("memory", 1, 100, "files/memory"),
                ManifestEntry("compaction", 1, 100, "files/compaction"),
            ),
            BackupContentMapper.Source.LLZ_1_9_0,
        ),
        PromisedSource(
            "1.8.0",
            manifestOf(
                "",
                ManifestEntry("settings", 1, 100, "files/settings"),
                ManifestEntry("chat", 1, 100, "files/chat"),
                ManifestEntry("memory", 1, 100, "files/memory"),
            ),
            BackupContentMapper.Source.LEGACY_NATIVE,
        ),
        PromisedSource(
            "1.8.1-beta.1",
            manifestOf("", ManifestEntry("chat", 2, 100, "files/chat"), ManifestEntry("memory", 2, 100, "files/memory")),
            BackupContentMapper.Source.NATIVE,
        ),
        PromisedSource(
            "1.8.1",
            manifestOf("", ManifestEntry("chat", 2, 100, "files/chat"), ManifestEntry("memory", 2, 100, "files/memory")),
            BackupContentMapper.Source.NATIVE,
        ),
        PromisedSource(
            "1.8.2",
            manifestOf("", ManifestEntry("chat", 2, 100, "files/chat"), ManifestEntry("memory", 2, 100, "files/memory")),
            BackupContentMapper.Source.NATIVE,
        ),
        PromisedSource(
            "1.8.3",
            manifestOf("", ManifestEntry("chat", 2, 100, "files/chat"), ManifestEntry("memory", 2, 100, "files/memory")),
            BackupContentMapper.Source.NATIVE,
        ),
        PromisedSource(
            "1.8.4",
            manifestOf("", ManifestEntry("chat", 2, 100, "files/chat"), ManifestEntry("memory", 2, 100, "files/memory")),
            BackupContentMapper.Source.NATIVE,
        ),
        PromisedSource(
            "1.9.0 (current)",
            manifestOf("", ManifestEntry("chat", 2, 100, "files/chat"), ManifestEntry("memory", 2, 100, "files/memory")),
            BackupContentMapper.Source.NATIVE,
        ),
    )

    @Test
    fun `承诺的每个源都被正确识别`() {
        promised.forEach { src ->
            assertEquals("${src.label} 源签名", src.expected, BackupContentMapper.detect(src.manifest))
        }
    }

    @Test
    fun `承诺的每个源的条目都被当前格式接受`() {
        promised.forEach { src ->
            src.manifest.entries.forEach { entry ->
                // compaction 是 llz 外部类别，走显式忽略路径，不进 entrySupported
                if (entry.name == "compaction") {
                    assertTrue("compaction 应是可忽略外部路径", BackupCategory.isIgnorableExternalPath("files/compaction"))
                } else {
                    assertTrue("${src.label} 的 ${entry.name} schema=${entry.schema} 应可导入",
                        BackupFormat.entrySupported(entry))
                }
            }
        }
    }

    @Test
    fun `过新的schema仍被拒`() {
        // 承诺只覆盖"旧"，不承诺读未来版本：schema=3 高于当前 2 必须拒
        val tooNew = ManifestEntry("chat", 3, 100, "files/chat")
        assertTrue(!BackupFormat.entrySupported(tooNew))
    }

    @Test
    fun `承诺清单正好八源`() {
        assertEquals(8, promised.size)
    }
}
