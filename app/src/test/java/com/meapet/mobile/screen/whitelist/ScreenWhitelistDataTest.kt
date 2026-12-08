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

package com.meapet.mobile.screen.whitelist

import com.meapet.mobile.screen.ScreenNodeSignal
import com.meapet.mobile.screen.ScreenText
import java.io.File
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * 内置白名单**数据契约**测试——用与 [ScreenWhitelist] 相同的 [Json] 配置真解 `assets/screen_whitelist/entries.json`，
 * 钉死「取证出来的条目 ↔ kotlinx schema」不会因字段名/枚举名/序列化漂移而对不上（这类错误设备侧才发现代价高，
 * 纯 JVM 里用真实文件先拦）。再对首批 B站条合成一个命中信号，验判据确能选出它。
 *
 * 读的是仓库真文件（非打包 assets），故用候选路径定位；定位不到则 `assumeTrue` 跳过（不硬失败，避免绑死 gradle 工作目录）。
 */
class ScreenWhitelistDataTest {

    private fun assetFile(): File {
        val candidates = listOf(
            "src/main/assets/screen_whitelist/entries.json", // gradle 单测工作目录＝模块根
            "app/src/main/assets/screen_whitelist/entries.json", // 回退：仓根运行
        )
        return candidates.map(::File).firstOrNull { it.isFile } ?: File(candidates.first())
    }

    @Test
    fun bundledEntriesJson_decodesAndBiliCommentHits() {
        val file = assetFile()
        assumeTrue("未定位到 entries.json（工作目录异于预期），跳过数据契约测", file.isFile)

        val json = Json { ignoreUnknownKeys = true }
        val entries = json.decodeFromString<List<WhitelistEntry>>(file.readText())

        val bili = entries.firstOrNull { it.pkg == "tv.danmaku.bili" && it.formKey == "comment" }
        assertNotNull("首批应有一条 B站评论区条目", bili)
        bili!!
        // 判据必须非空（否则 isMatchWorthy=false、永远走灰带＝取证没生效）。
        assertTrue("B站评论条目判据必须已填（取证生效）", WhitelistMatch.isMatchWorthy(bili))
        assertTrue(bili.channelClass == ChannelClass.SYSTEM_FONT)
        assertTrue("评论形态走系统字体直读，不需 ROI 裁像素", bili.roi == null)

        // 合成一个"评论区已加载"的信号（真机取证里的专属 id），验能选中该条。
        val ids = setOf("cmt3_recycler", "cmt3_swipe_refresh", "comment_main")
        val signal = ScreenNodeSignal(
            texts = listOf(ScreenText("评论内容", 700, 0)),
            resourceIds = ids,
            descriptions = listOf("回复", "点赞，61"),
        )
        val picked = WhitelistMatch.pick(signal, entries.filter { it.pkg == bili.pkg })
        assertEquals("comment", picked?.formKey)
        assertTrue("命中数应达 minHit", WhitelistMatch.hitCount(signal, bili) >= bili.minHit)
    }
}
