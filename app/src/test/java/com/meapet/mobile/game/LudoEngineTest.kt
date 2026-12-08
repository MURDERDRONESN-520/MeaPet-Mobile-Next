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

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random

/** 预置骰子序列的随机源：喂给引擎的是 nextInt(6) 的原生值（骰面 = 值 + 1）。 */
private class ScriptedRandom(vararg diceFaces: Int) : Random() {
    private val queue = ArrayDeque(diceFaces.toList().map { it - 1 })

    override fun nextInt(bound: Int): Int {
        val v = queue.removeFirstOrNull() ?: error("预置骰子序列已耗尽")
        check(v in 0 until bound) { "预置骰子越界: $v !in 0 until $bound" }
        return v
    }
}

private fun restoredEngine(
    dice: Int?,
    blue: List<Int>,
    yellow: List<Int> = listOf(-1, -1, -1, -1),
    player: Char = 'P',
    sixes: Int = 0,
): LudoEngine {
    fun fill(l: List<Int>): List<Int> {
        check(l.size <= 4) { "progresses 列表最多 4 枚棋子" }
        return l + List(4 - l.size) { -1 }
    }
    val b = fill(blue)
    val y = fill(yellow)
    val diceJson = dice?.toString() ?: "null"
    val progressesJson = (b + y).joinToString(prefix = "[", postfix = "]")
    return LudoEngine.fromStateJson(
        "{\"seed\":null,\"rollsConsumed\":0,\"progresses\":$progressesJson," +
            "\"currentPlayer\":\"$player\",\"currentDice\":$diceJson," +
            "\"consecutiveSixes\":$sixes,\"extraRollAwarded\":false}"
    )
}

/** 用固定策略（当前玩家掷骰后走第一枚可动棋子）推进一手；终局返回 false。 */
private fun advance(e: LudoEngine): Boolean {
    if (e.isOver) return false
    val before = e.currentPlayer
    e.roll()
    if (e.currentPlayer != before) return true
    val opts = e.movablePieces(before)
    check(opts.isNotEmpty()) { "掷骰后回合未移交却无子可动" }
    check(e.play(before, opts.first()))
    return true
}

class LudoEngineTest {

    @Test
    fun `掷6可将营地棋子放到起点`() {
        val e = LudoEngine(ScriptedRandom(6))
        assertEquals(6, e.roll())
        assertEquals(6, e.currentDice)
        assertEquals(listOf(0, 1, 2, 3), e.movablePieces('P'))
        assertTrue(e.play('P', 0))
        assertEquals(0, e.pieceProgress('P', 0))
        assertEquals(0, e.absoluteCell('P', 0))
        // 掷 6 奖励额外一掷：骰子清空但回合仍在蓝方
        assertEquals('P', e.currentPlayer)
        assertNull(e.currentDice)
        assertTrue(e.lastMoveEarnedExtraRoll)
    }

    @Test
    fun `未掷6时营地棋子不能出营`() {
        val e = restoredEngine(dice = 3, blue = listOf(10, -1, -1, -1))
        assertEquals(listOf(0), e.movablePieces('P'))
        assertFalse(e.play('P', 1))
        assertEquals(-1, e.pieceProgress('P', 1))
        assertEquals(3, e.currentDice)
    }

    @Test
    fun `目标越过H6的移动非法`() {
        val e = restoredEngine(dice = 3, blue = listOf(54, -1, -1, -1))
        assertTrue(e.movablePieces('P').isEmpty())
        assertFalse(e.play('P', 0))
        assertEquals(54, e.pieceProgress('P', 0))

        // 55+2=57 越过 HOME_GOAL=56，非法；51+2=53 未越线的情形由其他用例覆盖
        val home = restoredEngine(dice = 2, blue = listOf(55, -1, -1, -1))
        assertTrue(home.movablePieces('P').isEmpty())
        assertFalse(home.play('P', 0))
    }

    @Test
    fun `精确到达H6完成棋子并奖励额外一掷`() {
        val e = restoredEngine(dice = 4, blue = listOf(52))
        assertEquals(listOf(0), e.movablePieces('P'))
        assertTrue(e.play('P', 0))
        assertEquals(LudoEngine.FINISHED, e.pieceProgress('P', 0))
        assertNull(e.absoluteCell('P', 0))
        assertFalse(e.isOver)
        assertEquals('P', e.currentPlayer)
        assertNull(e.currentDice)
        assertTrue(e.lastMoveEarnedExtraRoll)
    }

    @Test
    fun `吃子使对方回营并奖励额外一掷`() {
        // 蓝 10 +4 → 绝对格 14（非安全），黄进度 40 恰在同格：(26+40)%52 = 14
        val e = restoredEngine(dice = 4, blue = listOf(10), yellow = listOf(40))
        assertEquals(14, e.absoluteCell('A', 0))
        assertTrue(e.play('P', 0))
        assertEquals(14, e.pieceProgress('P', 0))
        assertEquals(-1, e.pieceProgress('A', 0))
        assertEquals('P', e.currentPlayer)
        assertNull(e.currentDice)
        assertTrue(e.lastMoveEarnedExtraRoll)
    }

    @Test
    fun `安全格上不吃子且无奖励过轮`() {
        // 蓝 9 +4 → 绝对格 13（星星安全格），黄进度 39 同格但免疫：(26+39)%52 = 13
        val e = restoredEngine(dice = 4, blue = listOf(9), yellow = listOf(39))
        assertEquals(13, e.absoluteCell('A', 0))
        assertTrue(e.play('P', 0))
        assertEquals(13, e.pieceProgress('P', 0))
        assertEquals(39, e.pieceProgress('A', 0))
        assertEquals('A', e.currentPlayer)
        assertNull(e.currentDice)
        assertFalse(e.lastMoveEarnedExtraRoll)
    }

    @Test
    fun `连续第三个6剥夺当前回合`() {
        val e = LudoEngine(ScriptedRandom(6, 6, 6))
        assertEquals(6, e.roll())
        assertTrue(e.play('P', 0))
        assertEquals(6, e.roll())
        assertTrue(e.play('P', 1))
        // 第三个 6：掷值仍返回，但不缓存骰子、不允许移动，回合直接移交
        assertEquals(6, e.roll())
        assertNull(e.currentDice)
        assertEquals('A', e.currentPlayer)
        assertTrue(e.movablePieces('P').isEmpty())
        assertFalse(e.play('P', 2))
    }

    @Test
    fun `无子可动时掷骰自动过轮`() {
        val e = LudoEngine(ScriptedRandom(2))
        assertEquals(2, e.roll())
        assertEquals('A', e.currentPlayer)
        assertNull(e.currentDice)
        assertEquals(-1, e.pieceProgress('P', 0))
    }

    @Test
    fun `四子全部完成即终局并判定赢家`() {
        val e = restoredEngine(dice = 1, blue = listOf(57, 57, 57, 55))
        assertTrue(e.play('P', 3))
        assertTrue(e.isOver)
        assertEquals('P', e.winner)
        assertFalse(e.play('P', 0))
    }

    @Test(expected = IllegalStateException::class)
    fun `终局后不可再掷骰`() {
        val e = restoredEngine(dice = 1, blue = listOf(57, 57, 57, 55))
        assertTrue(e.play('P', 3))
        e.roll()
    }

    @Test
    fun `相同种子时整局逐步可复现`() {
        val e1 = LudoEngine(Random(42))
        val e2 = LudoEngine(Random(42))
        var steps = 0
        while (!e1.isOver && steps < 20_000) {
            advance(e1)
            advance(e2)
            assertEquals("第 $steps 步后两引擎状态应一致", e1.stateJson(), e2.stateJson())
            steps++
        }
        assertTrue("固定种子对局应在步数上限内终局", e1.isOver)
        assertNotNull(e1.winner)
        assertTrue(e2.isOver)
        assertEquals(e1.winner, e2.winner)
    }

    @Test
    fun `undo回退最后一步并复原吃子`() {
        val e = restoredEngine(dice = 4, blue = listOf(10), yellow = listOf(40))
        assertTrue(e.play('P', 0))
        assertEquals(-1, e.pieceProgress('A', 0))
        assertTrue(e.undo())
        assertEquals(10, e.pieceProgress('P', 0))
        assertEquals(40, e.pieceProgress('A', 0))
        assertEquals('P', e.currentPlayer)
        assertEquals(4, e.currentDice)
        // 复原后可重新打出同一步
        assertTrue(e.play('P', 0))
        assertEquals(-1, e.pieceProgress('A', 0))
        assertEquals(14, e.pieceProgress('P', 0))

        assertFalse(LudoEngine(ScriptedRandom(6)).undo())
    }

    @Test
    fun `undo可回退过轮的一步`() {
        val e = restoredEngine(dice = 4, blue = listOf(9), yellow = listOf(39))
        assertTrue(e.play('P', 0))
        assertEquals('A', e.currentPlayer)
        assertTrue(e.undo())
        assertEquals('P', e.currentPlayer)
        assertEquals(4, e.currentDice)
        assertEquals(9, e.pieceProgress('P', 0))
        assertEquals(39, e.pieceProgress('A', 0))
    }

    @Test
    fun `stateJson往返保持进度轮次与骰子`() {
        val e = LudoEngine(ScriptedRandom(6, 3))
        e.roll()
        assertTrue(e.play('P', 0))
        assertEquals(3, e.roll())
        val r = LudoEngine.fromStateJson(e.stateJson())
        assertEquals('P', r.currentPlayer)
        assertEquals(3, r.currentDice)
        assertEquals(0, r.pieceProgress('P', 0))
        assertEquals(-1, r.pieceProgress('P', 1))
        assertEquals(-1, r.pieceProgress('A', 0))
        assertNull(r.winner)
        assertFalse(r.isOver)
        // 往返后按同一骰子继续行棋，结果与原局一致；原局也先打同一手再比
        assertTrue(e.play('P', 0))
        assertTrue(r.play('P', 0))
        assertEquals(3, r.pieceProgress('P', 0))
        assertEquals(e.pieceProgress('P', 0), r.pieceProgress('P', 0))
        assertEquals('A', r.currentPlayer)
    }

    @Test
    fun `携带种子的快照续局骰子流一致`() {
        val e1 = LudoEngine(Random(11), 11L)
        repeat(3) { advance(e1) }
        val r = LudoEngine.fromStateJson(e1.stateJson())
        var steps = 0
        while (!e1.isOver && steps < 50) {
            advance(e1)
            advance(r)
            assertEquals("续局第 $steps 步后应仍一致", e1.stateJson(), r.stateJson())
            steps++
        }
        assertEquals(e1.isOver, r.isOver)
    }

    @Test
    fun `aiMove在需要时自行掷骰`() {
        val e = LudoEngine(ScriptedRandom(1, 6))
        e.roll() // 蓝掷 1，全在营 → 自动过轮到 AI
        assertEquals('A', e.currentPlayer)
        assertNull(e.currentDice)
        assertTrue(e.aiMove())
        assertEquals(0, e.pieceProgress('A', 0))
        // 掷 6 奖励：回合仍在 AI，等待下一次 roll
        assertEquals('A', e.currentPlayer)
        assertNull(e.currentDice)
    }

    @Test
    fun `ai回合无合法移动时返回false并移交回合`() {
        val e = LudoEngine(ScriptedRandom(1, 2))
        e.roll() // 蓝掷 1 自动过轮
        assertEquals('A', e.currentPlayer)
        assertFalse(e.aiMove())
        assertEquals('P', e.currentPlayer)
    }

    @Test
    fun `aiMove在非AI回合返回false`() {
        val e = LudoEngine(ScriptedRandom(6))
        assertFalse(e.aiMove())
    }

    @Test
    fun `ai启发式优先吃子其次完成再次出营`() {
        // 骰 6：黄0/黄2 在营（可出）、黄1 在 50（+6=56 完成）、黄3 在 10（+6 → 格42 吃蓝）
        // 蓝0 进度 42 → 绝对格 42，非安全
        val e = restoredEngine(
            dice = 6,
            blue = listOf(42, -1, -1, -1),
            yellow = listOf(-1, 50, -1, 10),
            player = 'A',
        )
        assertTrue(e.aiMove())
        assertEquals(16, e.pieceProgress('A', 3))
        assertEquals(-1, e.pieceProgress('P', 0))
        // 完成与出营的机会被放弃，证明优先级次序
        assertEquals(50, e.pieceProgress('A', 1))
        assertEquals(-1, e.pieceProgress('A', 0))
        assertEquals('A', e.currentPlayer)
    }

    @Test
    fun `ai无吃子完成出营时推进最远的棋子`() {
        // 骰 4：无子在营外可吃（蓝全在营）、无完成机会 → 选进度最远的黄1（10 > 2）
        val e = restoredEngine(
            dice = 4,
            blue = listOf(-1, -1, -1, -1),
            yellow = listOf(2, 10, -1, -1),
            player = 'A',
        )
        assertEquals(listOf(0, 1), e.movablePieces('A'))
        assertTrue(e.aiMove())
        assertEquals(14, e.pieceProgress('A', 1))
        assertEquals(2, e.pieceProgress('A', 0))
        // 普通移动无奖励，回合移交蓝方
        assertEquals('P', e.currentPlayer)
    }

    @Test
    fun `非当前玩家或无骰时不能落子`() {
        val wrongTurn = restoredEngine(dice = 4, blue = listOf(10))
        assertFalse(wrongTurn.play('A', 0))
        assertTrue(wrongTurn.movablePieces('A').isEmpty())

        val noDice = restoredEngine(dice = null, blue = listOf(10))
        assertFalse(noDice.play('P', 0))
        assertTrue(noDice.movablePieces('P').isEmpty())

        val badArgs = restoredEngine(dice = 4, blue = listOf(10))
        assertFalse(badArgs.play('X', 0))
        assertFalse(badArgs.play('P', 4))
    }
}
