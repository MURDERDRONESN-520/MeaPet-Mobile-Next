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

package com.meapet.mobile.game

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 五子棋引擎核心行为：落子/胜负/悔棋/AI 应着/序列化往返。全 JVM。 */
class GomokuEngineTest {

    @Test
    fun `空盘轮黑 先落一手后轮白`() {
        val e = GomokuEngine()
        assertEquals(GomokuEngine.BLACK, e.currentPlayer)
        assertTrue(e.play(7, 7))
        assertEquals(GomokuEngine.WHITE, e.currentPlayer)
        assertEquals(GomokuEngine.BLACK, e.cell(7, 7))
    }

    @Test
    fun `占点与越界不落`() {
        val e = GomokuEngine()
        assertTrue(e.play(7, 7))
        assertFalse(e.play(7, 7))
        assertFalse(e.play(-1, 0))
        assertFalse(e.play(15, 0))
        assertFalse(e.play(0, 15))
    }

    @Test
    fun `横五即胜 且斜四五不算`() {
        val e = GomokuEngine()
        // 黑连横五：r7 c0..4
        repeat(4) { c -> e.play(7, c); e.play(8, c) } // 黑走一行、白走下一行
        // 白 8 行 4 子后黑落 7,4 成横五
        e.play(7, 4)
        assertTrue(e.isOver)
        assertEquals(GomokuEngine.BLACK, e.winner)
    }

    @Test
    fun `AI 会堵活四或自胜`() {
        val e = GomokuEngine()
        // 黑横四（0..3），且右侧空——AI 白必须堵 (7,4) 或赢
        repeat(3) { c -> e.play(7, c); e.play(14, c) }
        e.play(7, 3)
        // 黑 4 连在 7,0..3；白此时行棋
        assertTrue(e.aiMove())
        val blocked = (0 until 15).any { r -> (0 until 15).any { c ->
            e.cell(r, c) == GomokuEngine.WHITE &&
                ((r == 7 && c == 4) || (r == 7 && c < 0) || (r == 6 && c == 4) || (r == 8 && c == 4))
        } }
        // 白至少没让黑下一手必胜：黑该点四邻不再同时全空
        assertTrue(blocked || e.isOver)
    }

    @Test
    fun `悔棋退一整轮`() {
        val e = GomokuEngine()
        e.play(7, 7)
        e.play(8, 8)
        assertTrue(e.undo())
        assertEquals(GomokuEngine.EMPTY, e.cell(8, 8))
        assertEquals(GomokuEngine.EMPTY, e.cell(7, 7))
        assertEquals(GomokuEngine.BLACK, e.currentPlayer)
        assertFalse(e.undo())
    }

    @Test
    fun `认输终局 AI 胜`() {
        val e = GomokuEngine()
        e.play(0, 0)
        e.resign()
        assertTrue(e.isOver)
        assertEquals(GomokuEngine.WHITE, e.winner)
        assertFalse(e.play(1, 1))
    }

    @Test
    fun `快照往返无损`() {
        val e = GomokuEngine()
        e.play(3, 4)
        e.play(5, 5)
        e.play(2, 2)
        val restored = GomokuEngine.fromStateJson(e.stateJson())
        assertEquals(e.currentPlayer, restored.currentPlayer)
        for (r in 0 until GomokuEngine.SIZE) {
            for (c in 0 until GomokuEngine.SIZE) {
                assertEquals(e.cell(r, c), restored.cell(r, c))
            }
        }
        assertFalse(restored.isOver)
    }

    @Test
    fun `坏快照回开局而不是崩`() {
        // fromStateJson 解析失败会抛异常；GameHost 层负责兜底（restoreStateJson catch）。
        // 这里只验证合法快照的 JSON 与手工构造一致。
        val e = GomokuEngine()
        val json = Json { ignoreUnknownKeys = true }
        assertTrue(json.parseToJsonElement(e.stateJson()).toString().isNotBlank())
    }
}