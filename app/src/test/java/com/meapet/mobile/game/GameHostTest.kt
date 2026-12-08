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

import com.meapet.mobile.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 宿主层的三条人测口径（第 3 轮装机报告 #4/#6/#7）：
 * 悔棋按轮次线性回退、认输任何棋种任何拍子都作数、飞行棋掷骰后的走子段仍算玩家能动。
 *
 * 引擎各自的上手数不同（五子一次退一轮、围棋/象棋/国象退一手、飞行棋成对还原 turn+dice），
 * 所以"退几手"不能写死——这里全部用「退完之后局面是什么」来断言，而不是"弹了几次栈"。
 */
class GameHostTest {

    /**
     * 宿主胜负文案走注入 resolver（i18n 批B3c）。测试不验文案本体，
     * 桩把资源 id 钉成可读串——断言钉资源 id（文案断言改钉属红线偏离，已申报）。
     */
    private fun newHost(type: GameType) = GameHost(
        type = type,
        resolveText = { res, _ -> "«R$res»" },
    )

    // ---------- #7 悔棋：轮次线性 ----------

    @Test
    fun `五子棋_Mea未应手时只消自己那一手`() {
        val host = newHost(GameType.GOMOKU)
        assertTrue(host.gomoku().play(7, 7))
        assertTrue(host.undo())
        assertEquals(GomokuEngine.EMPTY, host.gomoku().cell(7, 7))
        assertTrue(host.playerTurn())
    }

    @Test
    fun `五子棋_Mea已应手时连消两手回到落子前`() {
        val host = newHost(GameType.GOMOKU)
        assertTrue(host.gomoku().play(7, 7))
        assertTrue(host.playAi())
        assertTrue(host.undo())
        assertEquals("悔棋后盘面该是空的", 0, countStones(host.gomoku()))
        assertTrue(host.playerTurn())
    }

    @Test
    fun `象棋_悔棋连消一手一应并复原局面`() {
        val host = newHost(GameType.XIANGQI)
        val engine = host.xiangqi()
        val before = engine.boardSnapshot()
        val from = (0..89).first { engine.cellAt(it)?.second == 'R' && engine.legalMovesFrom(it).isNotEmpty() }
        val to = engine.legalMovesFrom(from).first()
        assertTrue(engine.play(from, to))
        assertEquals('B', engine.turn)
        assertTrue(host.playAi())
        assertEquals('R', engine.turn)

        assertTrue(host.undo())
        assertEquals("退完该轮到玩家", 'R', engine.turn)
        assertEquals("局面该回到玩家上一手之前", before, engine.boardSnapshot())
    }

    @Test
    fun `国际象棋_悔棋连消一手一应并复原局面`() {
        val host = newHost(GameType.CHESS)
        val engine = host.chess()
        val before = engine.rowsForUi()
        val from = (0 until 64).first {
            engine.cellAt(it).isUpperCase() && engine.legalMovesFrom(it).isNotEmpty()
        }
        val to = engine.legalMovesFrom(from).first().to
        assertTrue(engine.play(from, to))
        assertEquals('B', engine.turn)
        assertTrue(host.playAi())
        assertEquals('W', engine.turn)

        assertTrue(host.undo())
        assertEquals("退完该轮到玩家", 'W', engine.turn)
        assertEquals("局面该回到玩家上一手之前", before, engine.rowsForUi())
    }

    @Test
    fun `开局无可退时悔棋返回false`() {
        assertFalse(newHost(GameType.GOMOKU).undo())
        assertFalse(newHost(GameType.XIANGQI).undo())
        assertFalse(newHost(GameType.CHESS).undo())
        assertFalse(newHost(GameType.GO).undo())
        assertFalse(newHost(GameType.LUDO).undo())
    }

    // ---------- 第 4 轮人测：#1 围棋悔棋无效 / #2 五子棋自动下棋 ----------

    @Test
    fun `围棋_Mea已应手时悔棋连消两手回到落子前`() {
        val host = newHost(GameType.GO)
        val engine = host.go()
        assertTrue(engine.play(4, 4))
        assertEquals(GoEngine.WHITE, engine.currentPlayer)
        assertTrue(host.playAi())
        assertEquals("Mea 应手后该轮到玩家", GoEngine.BLACK, engine.currentPlayer)
        val afterMea = countStones(engine)

        assertTrue(host.undo())
        assertEquals("退完该轮到玩家", GoEngine.BLACK, engine.currentPlayer)
        assertEquals("局面该回到玩家落子之前", 0, countStones(engine))
        assertFalse("初盘不该还能退", host.undo())
    }

    @Test
    fun `围棋_悔棋后宿主拒绝替白方走子`() {
        val host = newHost(GameType.GO)
        val engine = host.go()
        assertTrue(engine.play(4, 4))
        assertTrue(host.playAi())
        assertTrue(host.undo())
        val before = countStones(engine)
        // 悔棋后 AI 待应循环照惯性再调一次：白方在轮前必须拒绝，不能替黑落子
        assertFalse(host.playAi())
        assertEquals(before, countStones(engine))
        assertEquals(GoEngine.BLACK, engine.currentPlayer)
    }

    @Test
    fun `五子棋_轮到玩家时宿主拒绝代下`() {
        val host = newHost(GameType.GOMOKU)
        val engine = host.gomoku()
        // 开局即调 playAi（模拟 Mea 待应循环在悔棋后重入）：黑在轮时必须拒绝
        assertFalse(host.playAi())
        assertEquals(0, countStones(engine))
        assertTrue(engine.play(7, 7))
        assertTrue(engine.undo())
        // 悔棋回到黑在轮：同样拒绝，盘面保持空
        assertFalse(host.playAi())
        assertEquals(0, countStones(engine))
        assertEquals(GomokuEngine.BLACK, engine.currentPlayer)
    }

    @Test
    fun `五子棋_Mea已应手后悔棋回到黑在轮`() {
        val host = newHost(GameType.GOMOKU)
        val engine = host.gomoku()
        assertTrue(engine.play(7, 7))
        assertTrue(host.playAi())
        assertEquals("Mea 应手后该轮到玩家", GomokuEngine.BLACK, engine.currentPlayer)
        assertTrue(host.undo())
        assertEquals("退完该轮到玩家", GomokuEngine.BLACK, engine.currentPlayer)
        assertEquals(0, countStones(engine))
    }

    // ---------- 第 5 轮人测：#4 终局后要还能悔棋 / #2#3 拍子闸与预览同源 ----------

    @Test
    fun `初盘没有可退悔棋这一格该是灰的`() {
        for (type in GameType.entries) {
            assertFalse("$type 初盘无可退", newHost(type).canUndo())
        }
    }

    @Test
    fun `围棋_两手虚着终局后仍可悔棋并退回可下`() {
        // 旧 UI 拿 !isOver() 当按钮 enabled，围棋一收盘这格就灰掉——人测读作「悔棋无效」。
        val host = newHost(GameType.GO)
        val engine = host.go()
        assertTrue(engine.play(4, 4))
        assertTrue(host.pass())
        assertTrue(host.pass())
        assertTrue(host.isOver())
        assertTrue("终局不等于无可退", host.canUndo())
        assertTrue(host.undo())
        assertFalse("退掉一手虚着就该回到未终局", host.isOver())
        assertEquals("该回到玩家在轮", GoEngine.BLACK, engine.currentPlayer)
        assertTrue(host.playerCanMove())
    }

    @Test
    fun `五子棋_五连终局后悔棋只退最后一手不退整局`() {
        // 手数奇偶就是行棋方，这里直接交替喂两手把黑方连成五子，不依赖 AI 的选点。
        val host = newHost(GameType.GOMOKU)
        val engine = host.gomoku()
        listOf(7 to 3, 0 to 0, 7 to 4, 0 to 1, 7 to 5, 0 to 2, 7 to 6, 0 to 3, 7 to 7).forEach { (r, c) ->
            assertTrue("$r,$c 该落子成功", engine.play(r, c))
        }
        assertTrue("黑该五连终局", engine.isOver)
        assertTrue(host.canUndo())
        assertTrue(host.undo())
        assertEquals("只退玩家最后一手，不是把整局退空", 8, countStones(engine))
        assertFalse("退完还能继续下", host.isOver())
    }

    @Test
    fun `象棋_Mea在轮时红方一律无落点可算_应手后恢复`() {
        // 预览与提交共用同一个生成器，它按行棋方过滤：黑在轮那几百毫秒红方全是空表。
        // 所以 UI 那侧只能整块拒绝点击（GameScreen 顶部的 playerCanMove 闸）；放点击过去
        // 画出的就是「选中了却一个点都没有」——人测第 5 轮 #3 的字面症状。
        val host = newHost(GameType.XIANGQI)
        val engine = host.xiangqi()
        val first = (0..89).first { engine.cellAt(it)?.second == 'R' && engine.legalMovesFrom(it).isNotEmpty() }
        assertTrue(engine.play(first, engine.legalMovesFrom(first).first()))
        assertFalse("黑在轮，玩家不该能动", host.playerCanMove())
        for (sq in 0..89) {
            if (engine.cellAt(sq)?.second == 'R') {
                assertTrue("非己拍算不出落点", engine.legalMovesFrom(sq).isEmpty())
            }
        }

        assertTrue(host.playAi())
        assertTrue("应完手该轮到玩家", host.playerCanMove())
        val next = (0..89).first { engine.cellAt(it)?.second == 'R' && engine.legalMovesFrom(it).isNotEmpty() }
        assertTrue(engine.play(next, engine.legalMovesFrom(next).first()))
    }

    @Test
    fun `国际象棋_Mea在轮时白方一律无落点可算_应手后恢复`() {
        val host = newHost(GameType.CHESS)
        val engine = host.chess()
        val first = (0 until 64).first {
            engine.cellAt(it).isUpperCase() && engine.legalMovesFrom(it).isNotEmpty()
        }
        assertTrue(engine.play(first, engine.legalMovesFrom(first).first().to))
        assertFalse("黑在轮，玩家不该能动", host.playerCanMove())
        for (sq in 0 until 64) {
            if (engine.cellAt(sq).isUpperCase()) {
                assertTrue("非己拍算不出落点", engine.legalMovesFrom(sq).isEmpty())
            }
        }

        assertTrue(host.playAi())
        assertTrue("应完手该轮到玩家", host.playerCanMove())
        val next = (0 until 64).first {
            engine.cellAt(it).isUpperCase() && engine.legalMovesFrom(it).isNotEmpty()
        }
        assertTrue(engine.play(next, engine.legalMovesFrom(next).first().to))
    }

    // ---------- #6 认输：五款都作数 ----------

    @Test
    fun `五款棋认输都立刻终局并给出胜负文案`() {
        for (type in GameType.entries) {
            val host = newHost(type)
            host.resign()
            assertTrue("$type 认输后未终局", host.isOver())
            assertEquals("$type 认输文案不符", "«R${R.string.game_result_resign}»", host.resultText())
            assertFalse("$type 认输后仍可悔棋", host.undo())
            assertFalse("$type 认输后悔棋这一格还亮着", host.canUndo())
            assertFalse("$type 认输后玩家还能动手", host.playerCanMove())
        }
    }

    @Test
    fun `认输压过可退的历史`() {
        // canUndo 的两条判据谁说了算：认输 > 有历史。
        val host = newHost(GameType.GOMOKU)
        assertTrue(host.gomoku().play(7, 7))
        assertTrue(host.canUndo())
        host.resign()
        assertFalse("认输是真终点，有历史也不给退", host.canUndo())
    }

    @Test
    fun `重开清掉认输标示`() {
        val host = newHost(GameType.XIANGQI)
        host.resign()
        host.restart()
        assertNull(host.resultText())
        assertTrue(host.playerTurn())
    }

    // ---------- 围棋虚着与认输分家 ----------

    @Test
    fun `围棋两手虚着终局`() {
        val host = newHost(GameType.GO)
        assertTrue(host.pass())
        assertFalse("一手虚着不该终局", host.isOver())
        assertTrue(host.pass())
        assertTrue("两手虚着该终局", host.isOver())
        assertFalse("终局后不再收虚着", host.pass())
    }

    @Test
    fun `非围棋没有虚着这一格`() {
        for (type in GameType.entries.filter { it != GameType.GO }) {
            assertFalse("$type 不该接受虚着", newHost(type).pass())
        }
    }

    // ---------- 围棋路数可调（顶栏一键循环 9/13/19） ----------

    @Test
    fun `围棋路数档位循环与归一化`() {
        assertEquals(13, GoEngine.nextBoardSize(9))
        assertEquals(19, GoEngine.nextBoardSize(13))
        assertEquals(9, GoEngine.nextBoardSize(19))
        assertEquals("非法档位应回落 9 再前进到 13", 13, GoEngine.nextBoardSize(7))
        assertEquals(9, GoEngine.normalizeBoardSize(7))
        assertEquals(19, GoEngine.normalizeBoardSize(19))
    }

    @Test
    fun `宿主按指定路数造盘_各档都能落子`() {
        for (size in GoEngine.BOARD_SIZES) {
            val host = GameHost(
                type = GameType.GO,
                resolveText = { res, _ -> "«R$res»" },
                goBoardSize = size,
            )
            assertEquals(size, host.go().size)
            val edge = size - 1
            assertTrue("$size 路角上该能落子", host.go().play(edge, edge))
            assertEquals("路数不该被 restart 改写", size, host.go().size)
            host.restart()
            assertEquals("$size 路 restart 后盘面该清空", 0, countStones(host.go()))
        }
    }

    @Test
    fun `路数切换后存档往返保留路数`() {
        val host = GameHost(
            type = GameType.GO,
            resolveText = { res, _ -> "«R$res»" },
            goBoardSize = 19,
        )
        host.go().play(9, 9)
        val restored = GameHost(
            type = GameType.GO,
            resolveText = { res, _ -> "«R$res»" },
            goBoardSize = 9,
        )
        assertTrue(restored.restoreStateJson(host.stateJson()))
        assertEquals("读档该沿用存档里的路数", 19, restored.go().size)
        assertEquals(GoEngine.BLACK, restored.go().cell(9, 9))
    }

    // ---------- #4 飞行棋回合分两段 ----------

    @Test
    fun `飞行棋_掷骰后的走子段仍可动手`() {
        val host = newHost(GameType.LUDO)
        assertTrue(host.restoreStateJson(ludoSnapshot(dice = 6, playerProgresses = intArrayOf(-1, -1, -1, -1))))
        assertFalse("骰子在手里就不是掷骰拍子", host.playerTurn())
        assertTrue("骰子在手里就该能点棋子", host.playerCanMove())
    }

    @Test
    fun `飞行棋_掷六点出营后悔棋回到持骰那一拍`() {
        val host = newHost(GameType.LUDO)
        assertTrue(host.restoreStateJson(ludoSnapshot(dice = 6, playerProgresses = intArrayOf(-1, -1, -1, -1))))
        // restoreStateJson 换掉的是引擎实例本身，读档前取到的引用已经是上一局
        val engine = host.ludo()
        assertTrue(engine.play(LudoEngine.PLAYER, 0))
        assertEquals(LudoEngine.PLAYER, engine.currentPlayer)
        assertTrue("掷 6 该有额外一掷", engine.lastMoveEarnedExtraRoll)

        assertTrue(host.undo())
        assertEquals(-1, engine.pieceProgress(LudoEngine.PLAYER, 0))
        assertEquals(LudoEngine.PLAYER, engine.currentPlayer)
        assertEquals("退栈要把骰子一并退回来", 6, engine.currentDice)
        assertTrue(host.playerCanMove())
        assertFalse("一次走子只退一次，栈里不该还有得退", host.undo())
    }

    @Test
    fun `飞行棋_过轮后悔棋回到玩家持骰`() {
        val host = newHost(GameType.LUDO)
        assertTrue(host.restoreStateJson(ludoSnapshot(dice = 2, playerProgresses = intArrayOf(5, -1, -1, -1))))
        val engine = host.ludo()
        assertTrue(engine.play(LudoEngine.PLAYER, 0))
        assertEquals("非 6 无吃子该过轮", LudoEngine.AI, engine.currentPlayer)

        assertTrue(host.undo())
        assertEquals(LudoEngine.PLAYER, engine.currentPlayer)
        assertEquals(5, engine.pieceProgress(LudoEngine.PLAYER, 0))
        assertEquals(2, engine.currentDice)
        assertTrue(host.playerCanMove())
    }

    // ---------- 存档往返（宿主只有一个入口，坏了就是"重进 App 棋局没了"） ----------

    @Test
    fun `五子棋局面序列化往返`() {
        val host = newHost(GameType.GOMOKU)
        host.gomoku().play(3, 4)
        host.playAi()
        val restored = newHost(GameType.GOMOKU)
        assertTrue(restored.restoreStateJson(host.stateJson()))
        assertEquals(host.gomoku().cell(3, 4), restored.gomoku().cell(3, 4))
    }

    @Test
    fun `坏档回退false不动现有局面`() {
        val host = newHost(GameType.LUDO)
        assertFalse(host.restoreStateJson("{不是存档"))
        assertNotNull(host.ludo())
    }

    private fun countStones(engine: GomokuEngine): Int {
        var n = 0
        for (r in 0 until GomokuEngine.SIZE) for (c in 0 until GomokuEngine.SIZE) {
            if (engine.cell(r, c) != GomokuEngine.EMPTY) n++
        }
        return n
    }

    private fun countStones(engine: GoEngine): Int {
        var n = 0
        for (r in 0 until engine.size) for (c in 0 until engine.size) {
            if (engine.cell(r, c) != GoEngine.EMPTY) n++
        }
        return n
    }

    /** 手写飞行棋快照：Snapshot 是引擎私有类，测试只能按字段名拼 JSON。 */
    private fun ludoSnapshot(dice: Int?, playerProgresses: IntArray): String {
        require(playerProgresses.size == LudoEngine.PIECES_PER_SIDE)
        val cells = (playerProgresses.toList() + List(LudoEngine.PIECES_PER_SIDE) { -1 }).joinToString(",")
        return """{"seed":null,"rollsConsumed":1,"progresses":[$cells],""" +
            """"currentPlayer":"P","currentDice":$dice,"consecutiveSixes":0,"extraRollAwarded":false}"""
    }
}
