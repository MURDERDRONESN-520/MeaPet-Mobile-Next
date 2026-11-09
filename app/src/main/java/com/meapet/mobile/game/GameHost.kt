package com.meapet.mobile.game

/**
 * 对局宿主：一款在玩的棋的完整生命周期（开局/落子/AI 应着/悔棋/认输/重开/序列化）。
 *
 * 引擎是可变对象、真值只在这里一份；UI 通过 ChatUiState.gameTick 定向重组，
 * 不复制棋盘数据进 StateFlow——那会造成"两个棋盘"。
 */
class GameHost(val type: GameType) {

    private var gomoku: GomokuEngine? = null
    private var go: GoEngine? = null
    private var ludo: LudoEngine? = null
    private var xiangqi: XiangqiEngine? = null
    private var chess: ChessEngine? = null

    init { restart() }

    fun gomoku(): GomokuEngine = gomoku!!
    fun go(): GoEngine = go!!
    fun ludo(): LudoEngine = ludo!!
    fun xiangqi(): XiangqiEngine = xiangqi!!
    fun chess(): ChessEngine = chess!!

    fun playAi(): Boolean = when (type) {
        GameType.GOMOKU -> gomoku!!.aiMove()
        GameType.GO -> go!!.aiMove()
        GameType.LUDO -> ludo!!.aiMove()
        GameType.XIANGQI -> xiangqi!!.aiMove()
        GameType.CHESS -> chess!!.aiMove()
    }

    fun isOver(): Boolean = when (type) {
        GameType.GOMOKU -> gomoku!!.isOver
        GameType.GO -> go!!.isOver
        GameType.LUDO -> ludo!!.isOver
        GameType.XIANGQI -> xiangqi!!.isOver
        GameType.CHESS -> chess!!.isOver
    }

    fun playerTurn(): Boolean = when (type) {
        GameType.GOMOKU -> !gomoku!!.isOver && gomoku!!.currentPlayer == GomokuEngine.BLACK
        GameType.GO -> !go!!.isOver && go!!.currentPlayer == GoEngine.BLACK
        GameType.LUDO -> !ludo!!.isOver && ludo!!.currentPlayer == LudoEngine.PLAYER && ludo!!.currentDice == null
        GameType.XIANGQI -> !xiangqi!!.isOver && xiangqi!!.turn == 'R'
        GameType.CHESS -> !chess!!.isOver && chess!!.turn == ChessEngine.WHITE
    }

    fun resultText(): String? = when (type) {
        GameType.GOMOKU -> when (gomoku!!.winner) {
            GomokuEngine.BLACK -> "五连成——你赢了"
            GomokuEngine.WHITE -> "Mea 五连——你输了"
            else -> null
        }
        GameType.GO -> when (go!!.winner) {
            'B' -> "数子领先——你赢了"
            'W' -> "Mea 数子领先——你输了"
            else -> null
        }
        GameType.LUDO -> when (ludo!!.winner) {
            LudoEngine.PLAYER -> "四子到站——你赢了"
            LudoEngine.AI -> "Mea 四子到站——你输了"
            else -> null
        }
        GameType.XIANGQI -> when (xiangqi!!.winner) {
            'R' -> "绝杀/困毙——你赢了"
            'B' -> "Mea 将死——你输了"
            else -> null
        }
        GameType.CHESS -> when {
            chess!!.winner == ChessEngine.WHITE -> "将死——你赢了"
            chess!!.winner == ChessEngine.BLACK -> "Mea 将死——你输了"
            chess!!.isDraw -> "和棋"
            else -> null
        }
    }

    fun undo(): Boolean = when (type) {
        GameType.GOMOKU -> gomoku!!.undo()
        GameType.GO -> go!!.undo()
        GameType.LUDO -> ludo!!.undo()
        GameType.XIANGQI -> xiangqi!!.undo()
        GameType.CHESS -> chess!!.undo()
    }

    fun resign() {
        when (type) {
            GameType.GOMOKU -> gomoku!!.resign()
            GameType.GO -> go!!.pass()
            GameType.LUDO -> Unit
            GameType.XIANGQI -> Unit
            GameType.CHESS -> Unit
        }
    }

    fun restart() {
        when (type) {
            GameType.GOMOKU -> gomoku = GomokuEngine()
            GameType.GO -> go = GoEngine()
            GameType.LUDO -> ludo = LudoEngine()
            GameType.XIANGQI -> xiangqi = XiangqiEngine.STARTING
            GameType.CHESS -> chess = ChessEngine.STARTING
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
}