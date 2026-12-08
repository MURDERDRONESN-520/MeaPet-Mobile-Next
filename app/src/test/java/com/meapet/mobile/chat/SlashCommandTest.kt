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

package com.meapet.mobile.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * `/compact` 的判据（用户 2026-11-05 原话：是「/compact」，不是「*compact*」）。
 *
 * 这一格值得单独钉：判据写成"包含"也能跑通演示，但它会把正常句子吞掉——
 * 用户打「帮我 compact 一下」期望的是模型回答，结果界面只弹一句"已压缩"，
 * 那句话既没发出去也没进历史，读起来就像应用没听见。
 */
class SlashCommandTest {

    @Test
    fun `整条输入正好是命令才算命令`() {
        assertTrue(SlashCommand.isCompact("/compact"))
        assertTrue("首尾空白是输入框常态", SlashCommand.isCompact("  /compact  "))
        assertTrue("手机键盘会首字母大写", SlashCommand.isCompact("/Compact"))
    }

    @Test
    fun `句子里出现 compact 不算命令`() {
        assertFalse(SlashCommand.isCompact("帮我 compact 一下"))
        assertFalse(SlashCommand.isCompact("什么是 compact"))
        assertFalse(SlashCommand.isCompact("mycompact"))
        assertFalse(SlashCommand.isCompact("compact"))
        assertFalse("命令后面还带话，说明用户想说的不是这条命令", SlashCommand.isCompact("/compact 顺便说说天气"))
        assertFalse(SlashCommand.isCompact("请 /compact"))
    }

    @Test
    fun `未知斜杠命令不当成命令吞掉`() {
        // 打错命令时宁可当普通句子发出去，也不要静默吞掉——静默吞掉会被读成应用坏了
        assertFalse(SlashCommand.isKnownCommand("/comapct"))
        assertFalse(SlashCommand.isKnownCommand("/compact 顺便"))
        assertTrue(SlashCommand.isKnownCommand("/compact"))
    }

    @Test
    fun `新增命令按同一条精确匹配判据`() {
        assertTrue(SlashCommand.isKnownCommand("/clear"))
        assertTrue(SlashCommand.isKnownCommand("/context"))
        assertFalse("含空格就不是裸命令（除 /rewind 外无参）", SlashCommand.isKnownCommand("/context 多讲讲"))
        assertFalse(SlashCommand.isKnownCommand("/cls"))
    }

    @Test
    fun `rewind 带正整数参数也算命令`() {
        assertTrue(SlashCommand.isKnownCommand("/rewind"))
        assertTrue(SlashCommand.isKnownCommand("/rewind 3"))
        assertTrue(SlashCommand.rewindCount("/rewind") == 1)
        assertTrue(SlashCommand.rewindCount("/rewind 5") == 5)
        assertFalse("负数/非数字按「不是这条命令」发模型", SlashCommand.isKnownCommand("/rewind -1"))
        assertFalse(SlashCommand.isKnownCommand("/rewind abc"))
        assertNull(SlashCommand.rewindCount("/rewind abc"))
    }

    @Test
    fun `预览触发与过滤`() {
        assertTrue(SlashCommand.isPreviewShown("/"))
        assertTrue(SlashCommand.isPreviewShown("/rew"))
        assertFalse("命令已选定（补出空格）后收起预览", SlashCommand.isPreviewShown("/clear "))
        assertFalse("普通消息里的斜杠不触发", SlashCommand.isPreviewShown("请 /compact"))
        assertTrue("前缀过滤命中 rewind", SlashCommand.previewEntries("/r").any { it.name == SlashCommand.REWIND })
        assertTrue("命令表 17 条：11 条工具 + 5 款游戏 + /quit（/memory 随记忆系统废止，1.8.4；/notes 补于 menu-to-widget-entry）", SlashCommand.ENTRIES.size == 17)
    }

    /** 人 2026-11-15 裁：命令字面一律英文。中文写法不再当命令（照旧普通话发给模型，不静默吞）。 */
    @Test
    fun gameCommandsAreEnglishLiterals() {
        for (cmd in listOf("/gomoku", "/xiangqi", "/ludo", "/go", "/chess")) {
            assertTrue("$cmd 应是已知命令", SlashCommand.isKnownCommand(cmd))
            assertTrue("弹层该能按前缀列出 $cmd",
                SlashCommand.previewEntries(cmd).any { it.name == cmd })
        }
        assertFalse("中文命令名已不再是命令", SlashCommand.isKnownCommand("/五子棋"))
    }

    /** /diary 与 /memory 同判据：精确匹配；大小写放宽、含空格不当命令；弹层可按前缀列出。 */
    @Test
    fun diaryCommandIsBareLiteral() {
        assertTrue(SlashCommand.isKnownCommand("/diary"))
        assertTrue("手机键盘会首字母大写", SlashCommand.isKnownCommand("/Diary"))
        assertTrue("首尾空白是输入框常态", SlashCommand.isBare("  /diary  ", SlashCommand.DIARY))
        assertFalse("含空格就不是裸命令", SlashCommand.isKnownCommand("/diary 今天的"))
        assertFalse(SlashCommand.isKnownCommand("/diaries"))
        assertTrue("弹层该能按前缀列出", SlashCommand.previewEntries("/d").any { it.name == SlashCommand.DIARY })
        assertEquals("命令表 17 条：11 条工具 + 5 款游戏 + /quit（/memory 已废止；/notes 补于 menu-to-widget-entry）", 17, SlashCommand.ENTRIES.size)
    }

    /** /notes（menu-to-widget-entry 补）：与 /diary 同判据——精确匹配、大小写放宽、含空格不当命令、弹层可按前缀列出。 */
    @Test
    fun notesCommandIsBareLiteral() {
        assertTrue(SlashCommand.isKnownCommand("/notes"))
        assertTrue("手机键盘会首字母大写", SlashCommand.isKnownCommand("/Notes"))
        assertTrue("首尾空白是输入框常态", SlashCommand.isBare("  /notes  ", SlashCommand.NOTES))
        assertFalse("含空格就不是裸命令", SlashCommand.isKnownCommand("/notes 今天"))
        assertFalse("不是精确匹配就不吞", SlashCommand.isKnownCommand("/note"))
        assertTrue("弹层该能按前缀列出", SlashCommand.previewEntries("/n").any { it.name == SlashCommand.NOTES })
        assertTrue("命令表该含 /notes", SlashCommand.ENTRIES.any { it.name == SlashCommand.NOTES })
    }

    /** /quit：应用内退出（逃生通道），精确匹配 + 大小写放宽 + 弹层可按前缀列出。 */
    @Test
    fun quitCommandIsBareLiteral() {
        assertTrue(SlashCommand.isKnownCommand("/quit"))
        assertTrue("手机键盘会首字母大写", SlashCommand.isKnownCommand("/Quit"))
        assertTrue("首尾空白是输入框常态", SlashCommand.isBare("  /quit  ", SlashCommand.QUIT))
        assertFalse("含空格就不是裸命令", SlashCommand.isKnownCommand("/quit now"))
        assertFalse("不是精确匹配就不吞", SlashCommand.isKnownCommand("/quitter"))
        assertTrue("弹层该能按前缀列出", SlashCommand.previewEntries("/q").any { it.name == SlashCommand.QUIT })
        assertTrue("命令表该含 /quit", SlashCommand.ENTRIES.any { it.name == SlashCommand.QUIT })
    }

}
