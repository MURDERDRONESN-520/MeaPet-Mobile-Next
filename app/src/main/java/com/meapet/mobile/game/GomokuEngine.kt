package com.meapet.mobile.game

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * 五子棋（15×15，无禁手娱乐规则）：玩家黑先行，AI 白。
 *
 * AI 是纯函数式打分（每点算双方棋型分取最大），同步跑在调用方协程里；
 * 15×15 全盘候选只在已有子邻域 2 格内展开，一手 <50ms。
 */
class GomokuEngine {

    companion object {
        const val SIZE = 15
        const val EMPTY = 0
        const val BLACK = 1
        const val WHITE = 2

        private val json = Json { ignoreUnknownKeys = true }

        fun fromStateJson(text: String): GomokuEngine {
            val s = json.decodeFromString<Snapshot>(text)
            val e = GomokuEngine()
            e.cells = s.cells.copyOf()
            e.turn = s.turn
            e.winnerValue = s.winner
            e.moves.addAll(s.moves.map { it[0] to it[1] })
            return e
        }
    }

    @Serializable
    private data class Snapshot(
        val cells: IntArray,
        val turn: Int,
        val winner: Int,
        val moves: List<List<Int>>,
    )

    private var cells = IntArray(SIZE * SIZE)
    private var turn = BLACK
    private var winnerValue = EMPTY
    private val moves = ArrayList<Pair<Int, Int>>()

    val currentPlayer: Int get() = turn
    val winner: Int get() = winnerValue
    val isOver: Boolean get() = winnerValue != EMPTY

    fun cell(row: Int, col: Int): Int = cells[row * SIZE + col]

    fun play(row: Int, col: Int): Boolean {
        if (isOver || row !in 0 until SIZE || col !in 0 until SIZE) return false
        if (cells[row * SIZE + col] != EMPTY) return false
        cells[row * SIZE + col] = turn
        moves.add(row to col)
        if (checkWin(row, col, turn)) winnerValue = turn
        turn = if (turn == BLACK) WHITE else BLACK
        return true
    }

    /**
     * 退一整轮：消掉玩家最后一手与 Mea 的应手；Mea 未应手时只消玩家那一手。
     *
     * 判据是手数奇偶：本引擎的 [play] 不看是谁的拍子（AI 由宿主代走），
     * 拍子只用「剩余手数为偶=轮黑」隐含。至少弹一手，弹到剩余为偶即整轮消完。
     */
    val canUndo: Boolean get() = moves.isNotEmpty()

    fun undo(): Boolean {
        if (moves.isEmpty()) return false
        do {
            val (r, c) = moves.removeAt(moves.lastIndex)
            cells[r * SIZE + c] = EMPTY
        } while (moves.size % 2 == 1)
        winnerValue = EMPTY
        turn = BLACK
        return true
    }

    fun resign() {
        if (isOver) return
        winnerValue = WHITE
    }

    fun stateJson(): String =
        json.encodeToString(Snapshot(cells.copyOf(), turn, winnerValue, moves.map { listOf(it.first, it.second) }))

    private fun checkWin(row: Int, col: Int, who: Int): Boolean {
        for ((dr, dc) in listOf(0 to 1, 1 to 0, 1 to 1, 1 to -1)) {
            var n = 1
            var r = row + dr; var c = col + dc
            while (r in 0 until SIZE && c in 0 until SIZE && cells[r * SIZE + c] == who) { n++; r += dr; c += dc }
            r = row - dr; c = col - dc
            while (r in 0 until SIZE && c in 0 until SIZE && cells[r * SIZE + c] == who) { n++; r -= dr; c -= dc }
            if (n >= 5) return true
        }
        return false
    }

    /** 在 [row,col] 落 [who] 后过不过五（供测试与打分内部用）。 */
    fun wouldWin(row: Int, col: Int, who: Int): Boolean {
        if (cells[row * SIZE + col] != EMPTY) return false
        cells[row * SIZE + col] = who
        val w = checkWin(row, col, who)
        cells[row * SIZE + col] = EMPTY
        return w
    }

    fun aiMove(): Boolean {
        if (isOver) return false
        var best = -1
        var bestScore = Long.MIN_VALUE
        for ((r, c) in candidates()) {
            // 先赢后堵：自己能成五直接落；否则「自己发展分 + 对手落这点的发展分（威胁权重略低）」
            val mine = shapeScore(r, c, WHITE)
            val theirs = shapeScore(r, c, BLACK)
            val score = if (wouldWin(r, c, WHITE)) Long.MAX_VALUE / 2
            else if (wouldWin(r, c, BLACK)) Long.MAX_VALUE / 3
            else mine * 2L + theirs
            if (score > bestScore) { bestScore = score; best = r * SIZE + c }
        }
        if (best < 0) return false
        return play(best / SIZE, best % SIZE)
    }

    private fun candidates(): List<Pair<Int, Int>> {
        if (moves.isEmpty()) return listOf(SIZE / 2 to SIZE / 2)
        val set = LinkedHashSet<Pair<Int, Int>>()
        for ((r, c) in moves) {
            for (dr in -2..2) for (dc in -2..2) {
                val nr = r + dr; val nc = c + dc
                if (nr in 0 until SIZE && nc in 0 until SIZE && cells[nr * SIZE + nc] == EMPTY) set.add(nr to nc)
            }
        }
        return set.toList()
    }

    /**
     * 棋型打分：落子后四个方向数连子与开口，凑出五/活四/冲四/活三/眠三/活的分级分。
     * 双方共用一份口径，AI 的「进攻+防守」全在 aiMove 的合成式里。
     */
    private fun shapeScore(row: Int, col: Int, who: Int): Long {
        var total = 0L
        for ((dr, dc) in listOf(0 to 1, 1 to 0, 1 to 1, 1 to -1)) {
            var count = 1
            var openEnds = 0
            var r = row + dr; var c = col + dc
            while (r in 0 until SIZE && c in 0 until SIZE && cells[r * SIZE + c] == who) { count++; r += dr; c += dc }
            if (r in 0 until SIZE && c in 0 until SIZE && cells[r * SIZE + c] == EMPTY) openEnds++
            r = row - dr; c = col - dc
            while (r in 0 until SIZE && c in 0 until SIZE && cells[r * SIZE + c] == who) { count++; r -= dr; c -= dc }
            if (r in 0 until SIZE && c in 0 until SIZE && cells[r * SIZE + c] == EMPTY) openEnds++
            total += when {
                count >= 5 -> 10_000_000L
                count == 4 && openEnds == 2 -> 1_000_000L
                count == 4 && openEnds == 1 -> 50_000L
                count == 3 && openEnds == 2 -> 20_000L
                count == 3 && openEnds == 1 -> 1_000L
                count == 2 && openEnds == 2 -> 500L
                count == 2 && openEnds == 1 -> 50L
                else -> 10L
            }
        }
        return total
    }
}
