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

import androidx.annotation.StringRes
import com.meapet.mobile.R

/**
 * 对局宿主：一款在玩的棋的完整生命周期（开局/落子/AI 应着/悔棋/认输/重开/序列化）。
 *
 * 引擎是可变对象、真值只在这里一份；UI 通过 ChatUiState.gameTick 定向重组，
 * 不复制棋盘数据进 StateFlow——那会造成"两个棋盘"。
 *
 * 胜负文案走注入的 [resolveText]（i18n L3 批 B3b 同款管道）：宿主在 ViewModel 层构造，
 * 拿不到 Compose，让调用方把 Context.getString 塞进来。
 */
class GameHost(
    val type: GameType,
    private val resolveText: (res: Int, args: Array<out Any?>) -> String,
    /** 五子棋棋风（与提示词同页可改）。 */
    private val gomokuStyle: GomokuStyle = GomokuStyle.DEFENSIVE,
    /** 围棋路数档位（9/13/19），对局页顶栏可切换。 */
    private val goBoardSize: Int = 9,
) {

    private var gomoku: GomokuEngine? = null
    private var go: GoEngine? = null
    private var ludo: LudoEngine? = null
    private var xiangqi: XiangqiEngine? = null
    private var chess: ChessEngine? = null

    /** 认输后由本人标示；引擎自身不记录「谁认输」，胜负文案由宿主补。 */
    private var resigned: Char? = null

    init { restart() }

    /** 当前棋风（5 款棋统一风格，供 UI 显示）。 */
    fun gomokuStyle(): GomokuStyle = gomokuStyle

    fun gomoku(): GomokuEngine = gomoku!!
    fun go(): GoEngine = go!!
    fun ludo(): LudoEngine = ludo!!
    fun xiangqi(): XiangqiEngine = xiangqi!!
    fun chess(): ChessEngine = chess!!

    /**
     * 让 AI 走一手，**只在轮到 AI 时**生效（否则 false，局面不动）。
     *
     * 五子棋与围棋的行棋方由盘面自己记，引擎的 `aiMove()` 不检查是谁的拍子；
     * 悔棋之后若照着「玩家落子→Mea 应手」的惯性再调一次，就会替玩家落子 / 替黑方下白子。
     */
    fun playAi(): Boolean = when (type) {
        GameType.GOMOKU ->
            if (gomoku!!.isOver || gomoku!!.currentPlayer != GomokuEngine.WHITE) false else gomoku!!.aiMove()
        GameType.GO ->
            if (go!!.isOver || go!!.currentPlayer != GoEngine.WHITE) false else go!!.aiMove()
        GameType.LUDO -> ludo!!.aiMove()
        GameType.XIANGQI -> xiangqi!!.aiMove()
        GameType.CHESS -> chess!!.aiMove()
    }

    /**
     * 提示（#2）：仅五子棋/象棋已实现（其余 null）。提示次数由调用方记账。
     * 走"当前行棋方"视角——玩家回合时给出的是玩家的建议着法。
     */
    fun hintText(): String? = when (type) {
        GameType.GOMOKU -> gomoku!!.hintText()
        GameType.XIANGQI -> xiangqi!!.hintText()
        else -> null
    }

    /** 本局已走步数（统一口径，统计用 #4）。 */
    fun moveCount(): Int = when (type) {
        GameType.GOMOKU -> gomoku!!.moveCount
        GameType.GO -> go!!.moveCount
        GameType.LUDO -> ludo!!.moveCount
        GameType.XIANGQI -> xiangqi!!.moveCount
        GameType.CHESS -> chess!!.moveCount
    }

    fun isOver(): Boolean = when (type) {
        GameType.GOMOKU -> gomoku!!.isOver || resigned != null
        GameType.GO -> go!!.isOver || resigned != null
        GameType.LUDO -> ludo!!.isOver || resigned != null
        GameType.XIANGQI -> xiangqi!!.isOver || resigned != null
        GameType.CHESS -> chess!!.isOver || resigned != null
    }

    /**
     * 轮到玩家**掷骰/开局**；飞行棋掷出骰子后这一位即转 false，见 [playerCanMove]。
     *
     * 终局判据用 [isOver] 而非引擎自己的 `isOver`：认输只记在宿主身上，
     * 这里若只看引擎，认输之后棋盘还会继续吃点击并触发 Mea 应手。
     */
    fun playerTurn(): Boolean = when (type) {
        GameType.GOMOKU -> !isOver() && gomoku!!.currentPlayer == GomokuEngine.BLACK
        GameType.GO -> !isOver() && go!!.currentPlayer == GoEngine.BLACK
        GameType.LUDO -> !isOver() && ludo!!.currentPlayer == LudoEngine.PLAYER && ludo!!.currentDice == null
        GameType.XIANGQI -> !isOver() && xiangqi!!.turn == 'R'
        GameType.CHESS -> !isOver() && chess!!.turn == ChessEngine.WHITE
    }

    /**
     * 玩家此刻能不能动手（落子/走子/点棋子）。
     *
     * 飞行棋的回合分两段：先掷骰（[playerTurn]），掷完骰子仍在自己回合内走子——
     * 这一段 [playerTurn] 为 false，棋盘若拿它当守卫就永远点不到棋子（装机实证）。
     */
    fun playerCanMove(): Boolean = when (type) {
        GameType.LUDO -> !isOver() && ludo!!.currentPlayer == LudoEngine.PLAYER && ludo!!.currentDice != null
        else -> playerTurn()
    }

    fun resultText(): String? {
        if (resigned != null) return resolveText(R.string.game_result_resign, emptyArray())
        return when (type) {
                GameType.GOMOKU -> when (gomoku!!.winner) {
                GomokuEngine.BLACK -> resolveText(R.string.game_result_gomoku_win, emptyArray())
                GomokuEngine.WHITE -> resolveText(R.string.game_result_gomoku_lose, emptyArray())
                else -> null
            }
            GameType.GO -> when (go!!.winner) {
                'B' -> resolveText(R.string.game_result_go_win, emptyArray())
                'W' -> resolveText(R.string.game_result_go_lose, emptyArray())
                else -> null
            }
            GameType.LUDO -> when (ludo!!.winner) {
                LudoEngine.PLAYER -> resolveText(R.string.game_result_ludo_win, emptyArray())
                LudoEngine.AI -> resolveText(R.string.game_result_ludo_lose, emptyArray())
                else -> null
            }
            GameType.XIANGQI -> when (xiangqi!!.winner) {
                'R' -> resolveText(R.string.game_result_xiangqi_win, emptyArray())
                'B' -> resolveText(R.string.game_result_xiangqi_lose, emptyArray())
                else -> null
            }
            GameType.CHESS -> when {
                chess!!.winner == ChessEngine.WHITE -> resolveText(R.string.game_result_chess_win, emptyArray())
                chess!!.winner == ChessEngine.BLACK -> resolveText(R.string.game_result_chess_lose, emptyArray())
                chess!!.isDraw -> resolveText(R.string.game_result_draw, emptyArray())
                else -> null
            }
        }
    }

    /**
     * 「悔棋」这一格此刻按下去会不会有事——按钮的 enabled 用它，**不要**用 `!isOver()`。
     *
     * 终局不等于历史清空：围棋两手虚着收盘、棋被将死之后，[undo] 照样退得回去，
     * 拿 isOver 灰掉按钮就成了装机实证第 5 轮的「悔棋无效」。只有认输真的不可退
     * （见 [undo] 首行）。
     */
    fun canUndo(): Boolean = resigned == null && when (type) {
        GameType.GOMOKU -> gomoku!!.canUndo
        GameType.GO -> go!!.canUndo
        GameType.LUDO -> ludo!!.canUndo
        GameType.XIANGQI -> xiangqi!!.canUndo
        GameType.CHESS -> chess!!.canUndo
    }

    /**
     * 悔棋：按轮次线性回退——先消掉最后一手，再一路消到「轮到玩家行棋」为止。
     *
     * 定一手/两手的写法在 Mea 应手的那几百毫秒里会算错（消完玩家的手又去消更早的 Mea 手，
     * 局面来回折腾），装机实证。按轮次退与「点在哪一拍」无关：Mea 未应手就只消自己那手，
     * 已应手就连消两手，两种情况都恰好回到玩家上一手落子之前。
     */
    fun undo(): Boolean {
        if (resigned != null) return false
        if (!popOne()) return false
        var guard = 0
        while (!playerToAct() && guard++ < UNDO_CHAIN) {
            if (!popOne()) break
        }
        return true
    }

    /**
     * 「这一手该谁走」——悔棋连消的停止条件，**只看行棋方，不带 [playerTurn] 的 isOver 判据**。
     *
     * 退栈时局面正在往回走，终局标志不一定跟着翻假（围棋两手虚着退掉一手还剩一手虚着），
     * 那时照 [playerTurn] 的口径这一位永远为 false，连消就把整局一路退空。
     *
     * 飞行棋也不能用 [playerTurn]：掷完骰子的走子段 dice 非空，那一段会被判成
     * 「还不是玩家的拍子」，同样退光（引擎快照里 turn 与 dice 成对还原）。
     */
    private fun playerToAct(): Boolean = when (type) {
        GameType.GOMOKU -> gomoku!!.currentPlayer == GomokuEngine.BLACK
        GameType.GO -> go!!.currentPlayer == GoEngine.BLACK
        GameType.LUDO -> ludo!!.currentPlayer == LudoEngine.PLAYER
        GameType.XIANGQI -> xiangqi!!.turn == 'R'
        GameType.CHESS -> chess!!.turn == ChessEngine.WHITE
    }

    private fun popOne(): Boolean = when (type) {
        GameType.GOMOKU -> gomoku!!.undo()
        GameType.GO -> go!!.undo()
        GameType.LUDO -> ludo!!.undo()
        GameType.XIANGQI -> xiangqi!!.undo()
        GameType.CHESS -> chess!!.undo()
    }

    /**
     * 认输：任何拍子按下去都作数（装机实证 #6——旧实现在象棋/国象/飞行棋分支是空语句）。
     *
     * 引擎自身不记「谁认输」，故胜负由本宿主的 [resigned] 标示；围棋不走这里，
     * 那一格的按钮是「虚着」，见 [pass]。
     */
    fun resign() {
        if (isOver()) return
        resigned = 'B'
    }

    /**
     * 围棋虚着：不占盘面、手数照增，两手连虚终局。
     *
     * @return 只有围棋且未终局才为 true；其余棋种这一格是「认输」，不该调这里。
     */
    fun pass(): Boolean {
        if (type != GameType.GO || isOver()) return false
        go!!.pass()
        return true
    }

    fun restart() {
        resigned = null
        when (type) {
            GameType.GOMOKU -> gomoku = GomokuEngine(gomokuStyle)
            GameType.GO -> go = GoEngine(
                size = GoEngine.normalizeBoardSize(goBoardSize),
                style = gomokuStyle,
            )
            GameType.LUDO -> ludo = LudoEngine(style = gomokuStyle)
            GameType.XIANGQI -> xiangqi = XiangqiEngine.starting(gomokuStyle)
            GameType.CHESS -> chess = ChessEngine.starting(gomokuStyle)
        }
    }

    fun stateJson(): String = when (type) {
        GameType.GOMOKU -> gomoku!!.stateJson()
        GameType.GO -> go!!.stateJson()
        GameType.LUDO -> ludo!!.stateJson()
        GameType.XIANGQI -> xiangqi!!.stateJson()
        GameType.CHESS -> chess!!.stateJson()
    }

    fun restoreStateJson(json: String): Boolean = try {
        when (type) {
            GameType.GOMOKU -> gomoku = GomokuEngine.fromStateJson(json)
            GameType.GO -> go = GoEngine.fromStateJson(json)
            GameType.LUDO -> ludo = LudoEngine.fromStateJson(json)
            GameType.XIANGQI -> xiangqi = XiangqiEngine.fromStateJson(json)
            GameType.CHESS -> chess = ChessEngine.fromStateJson(json)
        }
        true
    } catch (e: Exception) {
        false
    }

    private companion object {
        /** 悔棋连消的手数上限：防御病态局面（如飞行棋连掷 6）退不出循环。 */
        const val UNDO_CHAIN = 24
    }
}
