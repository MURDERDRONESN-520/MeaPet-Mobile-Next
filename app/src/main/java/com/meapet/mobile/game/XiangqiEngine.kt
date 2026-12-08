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

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** 棋子种类：将(帅)/士(仕)/象(相)/马/车/炮/兵(卒)。 */
enum class XiangqiKind { GENERAL, ADVISOR, ELEPHANT, HORSE, CHARIOT, CANNON, PAWN }

/** 阵营。 */
enum class XiangqiSide { RED, BLACK }

/** 一枚棋子。 */
data class XiangqiPiece(val kind: XiangqiKind, val side: XiangqiSide)

/**
 * 中国象棋引擎：玩家执红先行，AI 执黑。
 *
 * 约定：
 * - 格号 `sq = rank*9 + file`，0..89。rank 0 为黑方底线（最上一行），rank 9 为红方底线；
 *   河界在 rank 4/5 之间，黑宫 rank 0..2、红宫 rank 7..9（file 均 3..5）。
 * - [play] 走当前行棋方的子（文档化的宽松语义：便于测试与人机两用）；
 *   正常流程是红方 [play] 后调 [aiMove] 让黑方应手。
 * - 困毙判负按象棋现行规则：行棋方无合法着法且未被将军时，行棋方负（与国际象棋和棋不同）。
 * - 白脸将按「将可沿无遮挡同列直吃对面将」计入受攻，因此走出/保持对脸均为非法。
 * - 不含重复局面（长将作负等）与 60 回合自然限着判定；终局仅由绝杀/困毙产生。
 *
 * 实现：90 格数组 + 每方 ≤16 的格子索引表（make/unmake 增量维护）；合法着法生成
 * 用 make/unmake + 针对己方将的快速受攻扫描。AI 为 alpha-beta 极小极大（默认 2 plies），
 * 吃子优先排序（MVV），评估 = 子力（车9 马4 炮4.5 兵2 过河+1 仕2 相2 帅0）+ 小量位置分。
 * 典型局面单次 [aiMove] 在桌面 JVM 远低于 500ms。
 */
class XiangqiEngine private constructor(
    initial: Array<XiangqiPiece?>,
    /** 棋风（#7）：激进重位置分、稳健重子力分，不改着法生成。 */
    var style: GomokuStyle = GomokuStyle.DEFENSIVE,
) {

    private var board = initial
    private var turnSide = XiangqiSide.RED
    private val squaresOf = Array(2) { IntArray(16) }
    private val counts = IntArray(2)
    private val kingSq = IntArray(2) { -1 }
    private val history = ArrayList<PlyRecord>()
    private var legalCache: List<Move>? = null
    private var over: Char? = null

    /** 搜索深度（plies），仅测试可降。 */
    internal var searchDepth = 2

    // ================= 公开 API =================

    /** 当前行棋方：'R' 红 / 'B' 黑。 */
    val turn: Char get() = if (turnSide == XiangqiSide.RED) 'R' else 'B'

    /** 是否终局（绝杀或困毙）。 */
    val isOver: Boolean get() = over != null

    /** 胜者：'R'/'B'；未结束为 null。 */
    val winner: Char? get() = over

    /** 当前行棋方是否被将军。 */
    val inCheck: Boolean
        get() {
            val k = kingSq[idx(turnSide)]
            return k >= 0 && isAttacked(k, turnSide)
        }

    /** 某格本方子的全部合法落点（升序）；空/越界/非行棋方/终局返回空。 */
    fun legalMovesFrom(sq: Int): List<Int> {
        if (isOver || sq !in 0..89) return emptyList()
        val p = board[sq] ?: return emptyList()
        if (p.side != turnSide) return emptyList()
        return legalMoves().filter { it.from == sq }.map { it.to }.distinct().sorted()
    }

    /** from→to 的合法落点集合（0 或 1 个元素，供 UI 高亮）。 */
    fun legalMoves(from: Int, to: Int): List<Int> =
        if (from in 0..89 && to in 0..89 && legalMovesFrom(from).contains(to)) listOf(to) else emptyList()

    /** 走当前行棋方 from→to；非法则 false 且状态不变。 */
    fun play(from: Int, to: Int): Boolean {
        if (isOver || from !in 0..89 || to !in 0..89) return false
        val p = board[from] ?: return false
        if (p.side != turnSide) return false
        if (!legalMovesFrom(from).contains(to)) return false
        commitMove(Move(from, to))
        return true
    }

    val canUndo: Boolean get() = history.isNotEmpty()

    /** 已走步数（统计用，#4）。 */
    val moveCount: Int get() = history.size

    /** 回退最近一个半回合；无历史时 false。 */
    fun undo(): Boolean {
        val rec = history.removeLastOrNull() ?: return false
        board = rec.board.copyOf()
        turnSide = side(rec.turn)
        rebuildAux()
        legalCache = null
        refreshOver()
        return true
    }

    /** 提示文案（#2）：当前行棋方（玩家红方回合时）的最佳着法，不落子。 */
    fun hintText(): String? {
        if (isOver) return null
        val m = bestMove() ?: return null
        return "第 ${m.from % 9 + 1} 列第 ${m.from / 9 + 1} 行 → 第 ${m.to % 9 + 1} 列第 ${m.to / 9 + 1} 行"
    }

    /** AI（黑方）思考并落子；非黑方轮走或已终局返回 false。 */
    fun aiMove(): Boolean {
        if (isOver || turnSide != XiangqiSide.BLACK) return false
        val m = bestMove() ?: return false
        commitMove(m)
        return true
    }

    /** 非空格的 (格号, 中文子名, 阵营'R'/'B')，按格号升序，供 UI。 */
    fun boardSnapshot(): List<Pair<Int, Pair<String, Char>>> {
        val out = ArrayList<Pair<Int, Pair<String, Char>>>(32)
        for (sq in 0..89) {
            val p = board[sq] ?: continue
            out.add(sq to (label(p) to if (p.side == XiangqiSide.RED) 'R' else 'B'))
        }
        return out
    }

    /** 单元格访问器：非空格返回 (中文子名, 'R'/'B')；空或越界 null。 */
    fun cellAt(sq: Int): Pair<String, Char>? {
        if (sq !in 0..89) return null
        val p = board[sq] ?: return null
        return label(p) to if (p.side == XiangqiSide.RED) 'R' else 'B'
    }

    /** UI 文本棋盘：10 行、每行 9 个单元格；空格 `.`，棋子「中文子名+R/B」两字符。 */
    fun rowsForUi(): List<String> =
        (0..89 step 9).map { start -> (start until start + 9).joinToString(" ") { uiCell(it) } }

    /** 序列化当前局面 + 行棋方 + 全部 undo 快照（90 格码串，大写红/小写黑）。 */
    fun stateJson(): String =
        json.encodeToString(
            XiangqiState(
                board = encodeBoard(board),
                turn = turn,
                history = history.map { PlyState(encodeBoard(it.board), it.turn) },
            )
        )

    // ================= 内部状态 =================

    private data class Move(val from: Int, val to: Int)

    /** 一步半回合执行前的完整局面快照。 */
    private class PlyRecord(val board: Array<XiangqiPiece?>, val turn: Char)

    private fun commitMove(m: Move) {
        history.add(PlyRecord(board.copyOf(), turn))
        val captured = board[m.to]
        val mover = board[m.from]!!
        board[m.from] = null
        board[m.to] = mover
        updateAuxMove(m.from, m.to, mover, captured)
        turnSide = foe(turnSide)
        legalCache = null
        refreshOver()
    }

    private fun updateAuxMove(from: Int, to: Int, mover: XiangqiPiece, captured: XiangqiPiece?) {
        if (captured != null) removeSquareAt(idx(captured.side), to)
        replaceSquare(idx(mover.side), from, to)
        if (mover.kind == XiangqiKind.GENERAL) kingSq[idx(mover.side)] = to
    }

    private fun rebuildAux() {
        counts.fill(0)
        kingSq[0] = -1
        kingSq[1] = -1
        for (sq in 0..89) {
            val p = board[sq] ?: continue
            val i = idx(p.side)
            squaresOf[i][counts[i]++] = sq
            if (p.kind == XiangqiKind.GENERAL) kingSq[i] = sq
        }
    }

    /** 搜索用假走子（不动 history）。 */
    private fun make(from: Int, to: Int): XiangqiPiece? {
        val mover = board[from]!!
        val captured = board[to]
        board[from] = null
        board[to] = mover
        updateAuxMove(from, to, mover, captured)
        turnSide = foe(turnSide)
        legalCache = null
        return captured
    }

    private fun unmake(from: Int, to: Int, captured: XiangqiPiece?) {
        val mover = board[to]!!
        board[to] = captured
        board[from] = mover
        replaceSquare(idx(mover.side), to, from)
        if (captured != null) addSquare(idx(captured.side), to)
        if (mover.kind == XiangqiKind.GENERAL) kingSq[idx(mover.side)] = from
        turnSide = foe(turnSide)
        legalCache = null
    }

    private fun refreshOver() {
        over = if (legalMoves().isEmpty()) {
            if (turnSide == XiangqiSide.RED) 'B' else 'R'
        } else {
            null
        }
    }

    // ---- 棋子索引表维护 ----

    private fun removeSquareAt(i: Int, sq: Int) {
        var j = 0
        while (j < counts[i]) {
            if (squaresOf[i][j] == sq) {
                squaresOf[i][j] = squaresOf[i][counts[i] - 1]
                counts[i]--
                return
            }
            j++
        }
    }

    private fun addSquare(i: Int, sq: Int) {
        squaresOf[i][counts[i]++] = sq
    }

    private fun replaceSquare(i: Int, old: Int, new: Int) {
        var j = 0
        while (j < counts[i]) {
            if (squaresOf[i][j] == old) {
                squaresOf[i][j] = new
                return
            }
            j++
        }
    }

    // ================= 着法生成 =================

    /** 当前行棋方全部合法着法（缓存至下次局面变更）。 */
    private fun legalMoves(): List<Move> {
        legalCache?.let { return it }
        val me = turnSide
        val out = ArrayList<Move>()
        val i = idx(me)
        for (k in 0 until counts[i]) {
            val from = squaresOf[i][k]
            for (to in pseudoMoves(from)) {
                val target = board[to]
                if (target != null && target.side == me) continue
                val captured = make(from, to)
                val ks = kingSq[i]
                if (ks >= 0 && !isAttacked(ks, me)) out.add(Move(from, to))
                unmake(from, to, captured)
            }
        }
        legalCache = out
        return out
    }

    /** 伪合法着法：仅子力走法 + 蹩腿/象眼限制，不吃本方子。 */
    private fun pseudoMoves(from: Int): List<Int> {
        val p = board[from] ?: return emptyList()
        val rank = from / 9
        val file = from % 9
        val red = p.side == XiangqiSide.RED
        val out = ArrayList<Int>(16)
        when (p.kind) {
            XiangqiKind.GENERAL, XiangqiKind.ADVISOR -> {
                val deltas = if (p.kind == XiangqiKind.GENERAL) ORTHO else DIAG
                for (d in deltas) {
                    val r = rank + d[0]
                    val f = file + d[1]
                    // 九宫：将/士均不得离开本方宫（file 3..5，红 rank 7..9 / 黑 0..2）
                    if (f < 3 || f > 5) continue
                    if (red) { if (r < 7 || r > 9) continue } else { if (r < 0 || r > 2) continue }
                    out.add(r * 9 + f)
                }
            }

            XiangqiKind.ELEPHANT -> {
                for (d in DIAG) {
                    val r = rank + d[0] * 2
                    val f = file + d[1] * 2
                    if (r < 0 || r > 9 || f < 0 || f > 8) continue
                    // 象不过河
                    if (red) { if (r < 5) continue } else { if (r > 4) continue }
                    if (board[(rank + d[0]) * 9 + (file + d[1])] != null) continue // 象眼
                    out.add(r * 9 + f)
                }
            }

            XiangqiKind.HORSE -> {
                for (k in HORSE_TO.indices) {
                    val r = rank + HORSE_TO[k][0]
                    val f = file + HORSE_TO[k][1]
                    if (r < 0 || r > 9 || f < 0 || f > 8) continue
                    // 蹩马腿：腿在「长边」正交一格
                    if (board[(rank + HORSE_LEG[k][0]) * 9 + (file + HORSE_LEG[k][1])] != null) continue
                    out.add(r * 9 + f)
                }
            }

            XiangqiKind.CHARIOT -> {
                var sq = from
                while (sq - 9 >= 0) { sq -= 9; if (!step(out, sq, red)) break }
                sq = from
                while (sq + 9 <= 89) { sq += 9; if (!step(out, sq, red)) break }
                sq = from
                while (sq % 9 > 0) { sq--; if (!step(out, sq, red)) break }
                sq = from
                while (sq % 9 < 8) { sq++; if (!step(out, sq, red)) break }
            }

            XiangqiKind.CANNON -> {
                // 走法（空格滑动）+ 吃子（恰好隔一子）
                var sq = from
                while (sq - 9 >= 0) { sq -= 9; if (board[sq] != null) break; out.add(sq) }
                sq = from
                while (sq + 9 <= 89) { sq += 9; if (board[sq] != null) break; out.add(sq) }
                sq = from
                while (sq % 9 > 0) { sq--; if (board[sq] != null) break; out.add(sq) }
                sq = from
                while (sq % 9 < 8) { sq++; if (board[sq] != null) break; out.add(sq) }
                for (d in STEPS) {
                    sq = from
                    var screens = 0
                    while (true) {
                        val nr = sq / 9 + d[0]
                        val nf = sq % 9 + d[1]
                        if (nr < 0 || nr > 9 || nf < 0 || nf > 8) break
                        sq = nr * 9 + nf
                        val occ = board[sq]
                        if (occ == null) continue
                        screens++
                        if (screens == 2) {
                            if (occ.side != p.side) out.add(sq)
                            break
                        }
                    }
                }
            }

            XiangqiKind.PAWN -> {
                // 永不后退；无升变。过河后可平移。
                val fr = if (red) rank - 1 else rank + 1
                if (fr in 0..9) out.add(fr * 9 + file)
                val crossed = if (red) rank <= 4 else rank >= 5
                if (crossed) {
                    if (file > 0) out.add(rank * 9 + file - 1)
                    if (file < 8) out.add(rank * 9 + file + 1)
                }
            }
        }
        return out
    }

    /** 车路一步：空格加入并继续；敌子加入并停；本方子停。返回是否继续。 */
    private fun step(out: MutableList<Int>, sq: Int, red: Boolean): Boolean {
        val occ = board[sq]
        return when {
            occ == null -> { out.add(sq); true }
            occ.side == XiangqiSide.RED != red -> { out.add(sq); false }
            else -> false
        }
    }

    // ================= 受攻判定（含白脸将） =================

    /** `sq` 是否被 `foe(side)` 直接攻击；将帅对脸算作车式攻击（白脸将）。 */
    private fun isAttacked(sq: Int, side: XiangqiSide): Boolean {
        val foeSide = foe(side)
        val rank = sq / 9
        val file = sq % 9
        // 同列：第一个子若是敌将/敌车→攻；第二个子若是敌炮→攻
        var r = rank - 1
        var firstSeen = false
        while (r >= 0) {
            val p = board[r * 9 + file]
            if (p != null) {
                if (!firstSeen) {
                    if (p.side == foeSide && (p.kind == XiangqiKind.CHARIOT || p.kind == XiangqiKind.GENERAL)) return true
                    firstSeen = true
                } else {
                    if (p.side == foeSide && p.kind == XiangqiKind.CANNON) return true
                    break
                }
            }
            r--
        }
        r = rank + 1
        firstSeen = false
        while (r <= 9) {
            val p = board[r * 9 + file]
            if (p != null) {
                if (!firstSeen) {
                    if (p.side == foeSide && (p.kind == XiangqiKind.CHARIOT || p.kind == XiangqiKind.GENERAL)) return true
                    firstSeen = true
                } else {
                    if (p.side == foeSide && p.kind == XiangqiKind.CANNON) return true
                    break
                }
            }
            r++
        }
        // 同行：敌车/敌炮
        var f = file - 1
        firstSeen = false
        while (f >= 0) {
            val p = board[rank * 9 + f]
            if (p != null) {
                if (!firstSeen) {
                    if (p.side == foeSide && p.kind == XiangqiKind.CHARIOT) return true
                    firstSeen = true
                } else {
                    if (p.side == foeSide && p.kind == XiangqiKind.CANNON) return true
                    break
                }
            }
            f--
        }
        f = file + 1
        firstSeen = false
        while (f <= 8) {
            val p = board[rank * 9 + f]
            if (p != null) {
                if (!firstSeen) {
                    if (p.side == foeSide && p.kind == XiangqiKind.CHARIOT) return true
                    firstSeen = true
                } else {
                    if (p.side == foeSide && p.kind == XiangqiKind.CANNON) return true
                    break
                }
            }
            f++
        }
        // 敌马：反向 L + 蹩腿（腿靠近攻击马一侧）
        for (k in HORSE_TO.indices) {
            val hr = rank + HORSE_TO[k][0]
            val hf = file + HORSE_TO[k][1]
            if (hr < 0 || hr > 9 || hf < 0 || hf > 8) continue
            val hp = board[hr * 9 + hf] ?: continue
            if (hp.side == foeSide && hp.kind == XiangqiKind.HORSE) {
                if (board[(rank + HORSE_LEG[k][0]) * 9 + (file + HORSE_LEG[k][1])] == null) return true
            }
        }
        // 敌兵/卒：正向一格（沿进攻方向后方一格），侧向仅当敌兵已过河
        val pawnRank = if (foeSide == XiangqiSide.RED) rank + 1 else rank - 1
        if (pawnRank in 0..9 && isPawnAttacker(pawnRank * 9 + file, foeSide)) return true
        if (foeSide == XiangqiSide.RED) {
            if (rank <= 4) { // 红兵已过河才能横吃
                if (file > 0 && isPawnAttacker(rank * 9 + file - 1, foeSide)) return true
                if (file < 8 && isPawnAttacker(rank * 9 + file + 1, foeSide)) return true
            }
        } else {
            if (rank >= 5) {
                if (file > 0 && isPawnAttacker(rank * 9 + file - 1, foeSide)) return true
                if (file < 8 && isPawnAttacker(rank * 9 + file + 1, foeSide)) return true
            }
        }
        return false
    }

    private fun isPawnAttacker(sq: Int, enemy: XiangqiSide): Boolean {
        val p = board[sq] ?: return false
        return p.side == enemy && p.kind == XiangqiKind.PAWN
    }

    // ================= AI =================

    private fun bestMove(): Move? {
        val moves = ordered(legalMoves())
        if (moves.isEmpty()) return null
        var best = moves[0]
        var bestScore = -Float.MAX_VALUE
        var alpha = -Float.MAX_VALUE
        for (m in moves) {
            val captured = make(m.from, m.to)
            val sc = -negamax(searchDepth - 1, -Float.MAX_VALUE, -alpha)
            unmake(m.from, m.to, captured)
            if (sc > bestScore) {
                bestScore = sc
                best = m
            }
            if (sc > alpha) alpha = sc
        }
        return best
    }

    /** 负极大 alpha-beta；depth = 剩余 plies。终局 = 行棋方负（绝杀与困毙同分）。 */
    private fun negamax(depth: Int, alphaIn: Float, beta: Float): Float {
        var alpha = alphaIn
        val moves = ordered(legalMoves())
        if (moves.isEmpty()) return if (isOver) -MATE - depth else -MATE - depth
        if (depth == 0) return scoreFor(turnSide)
        for (m in moves) {
            val captured = make(m.from, m.to)
            val sc = -negamax(depth - 1, -beta, -alpha)
            unmake(m.from, m.to, captured)
            if (sc > alpha) {
                alpha = sc
                if (alpha >= beta) break
            }
        }
        return alpha
    }

    private fun ordered(moves: List<Move>): List<Move> =
        if (moves.size < 2) moves else moves.sortedByDescending { valueOf(board[it.to]) }

    private fun scoreFor(side: XiangqiSide): Float =
        if (side == XiangqiSide.RED) evaluation() else -evaluation()

    /** 红方视角静态分：子力 + 位置 + 先手微优。仅供评估与测试。 */
    internal fun evaluation(): Float {
        var score = FIRST_MOVE_BONUS
        for (sq in 0..89) {
            val p = board[sq] ?: continue
            val v = when (style) {
                GomokuStyle.AGGRESSIVE -> material(p.kind) * 0.7f + positional(p, sq) * 1.5f
                GomokuStyle.DEFENSIVE -> material(p.kind) * 1.3f + positional(p, sq) * 0.6f
                GomokuStyle.BALANCED -> material(p.kind) + positional(p, sq)
            }
            score += if (p.side == XiangqiSide.RED) v else -v
        }
        return score
    }

    // ================= 小工具 =================

    private fun idx(side: XiangqiSide) = if (side == XiangqiSide.RED) 0 else 1
    private fun foe(side: XiangqiSide) = if (side == XiangqiSide.RED) XiangqiSide.BLACK else XiangqiSide.RED
    private fun side(c: Char) = if (c == 'R') XiangqiSide.RED else XiangqiSide.BLACK

    private fun label(p: XiangqiPiece): String = RED_LABELS[p.kind.ordinal].let {
        if (p.side == XiangqiSide.RED) it else BLACK_LABELS[p.kind.ordinal]
    }

    /** 吃子排序用的子力分（MVV，与 [material] 同口径）。 */
    private fun valueOf(p: XiangqiPiece?): Float = p?.let { material(it.kind) } ?: 0f

    /** 子力分：车9 马4 炮4.5 兵2 仕2 相2 帅0（单位任意，评估与排序共用）。 */
    private fun material(kind: XiangqiKind): Float = when (kind) {
        XiangqiKind.CHARIOT -> 9f
        XiangqiKind.HORSE -> 4f
        XiangqiKind.CANNON -> 4.5f
        XiangqiKind.PAWN -> 2f
        XiangqiKind.ADVISOR -> 2f
        XiangqiKind.ELEPHANT -> 2f
        XiangqiKind.GENERAL -> 0f
    }

    /** 位置微调分：兵过河 +1（河界在 rank 4/5 之间，红兵 rank≤4、黑卒 rank≥5 视为过河）。 */
    private fun positional(p: XiangqiPiece, sq: Int): Float {
        if (p.kind != XiangqiKind.PAWN) return 0f
        val rank = sq / 9
        return if (p.side == XiangqiSide.RED) {
            if (rank <= 4) 1f else 0f
        } else {
            if (rank >= 5) 1f else 0f
        }
    }

    private fun uiCell(sq: Int): String {
        val p = board[sq] ?: return "."
        return label(p) + (if (p.side == XiangqiSide.RED) "R" else "B")
    }

    init {
        rebuildAux()
        refreshOver()
    }

    companion object {
        private const val MATE = 1000f
        private const val FIRST_MOVE_BONUS = 0.1f

        private val ORTHO = arrayOf(intArrayOf(-1, 0), intArrayOf(1, 0), intArrayOf(0, -1), intArrayOf(0, 1))
        private val DIAG = arrayOf(intArrayOf(-1, -1), intArrayOf(-1, 1), intArrayOf(1, -1), intArrayOf(1, 1))
        private val STEPS = ORTHO

        /** 马步与对应马腿（腿在长边一格）。 */
        private val HORSE_TO = arrayOf(
            intArrayOf(-2, -1), intArrayOf(-2, 1), intArrayOf(2, -1), intArrayOf(2, 1),
            intArrayOf(-1, -2), intArrayOf(1, -2), intArrayOf(-1, 2), intArrayOf(1, 2),
        )
        private val HORSE_LEG = arrayOf(
            intArrayOf(-1, 0), intArrayOf(-1, 0), intArrayOf(1, 0), intArrayOf(1, 0),
            intArrayOf(0, -1), intArrayOf(0, -1), intArrayOf(0, 1), intArrayOf(0, 1),
        )

        private val RED_LABELS = arrayOf("帅", "仕", "相", "马", "车", "炮", "兵")
        private val BLACK_LABELS = arrayOf("将", "士", "象", "馬", "車", "砲", "卒")

        /** 码表：大写红 K/A/E/H/R/C/P，小写黑对应，'.' 空；按 rank*9+file 展平 90 格。 */
        private fun codeOf(p: XiangqiPiece?): Char = when {
            p == null -> '.'
            else -> {
                val base = when (p.kind) {
                    XiangqiKind.GENERAL -> 'K'
                    XiangqiKind.ADVISOR -> 'A'
                    XiangqiKind.ELEPHANT -> 'E'
                    XiangqiKind.HORSE -> 'H'
                    XiangqiKind.CHARIOT -> 'R'
                    XiangqiKind.CANNON -> 'C'
                    XiangqiKind.PAWN -> 'P'
                }
                if (p.side == XiangqiSide.RED) base else base.lowercaseChar()
            }
        }

        private fun pieceFromCode(c: Char): XiangqiPiece? {
            if (c == '.') return null
            val kind = when (c.uppercaseChar()) {
                'K' -> XiangqiKind.GENERAL
                'A' -> XiangqiKind.ADVISOR
                'E' -> XiangqiKind.ELEPHANT
                'H' -> XiangqiKind.HORSE
                'R' -> XiangqiKind.CHARIOT
                'C' -> XiangqiKind.CANNON
                'P' -> XiangqiKind.PAWN
                else -> return null
            }
            return XiangqiPiece(kind, if (c.isUpperCase()) XiangqiSide.RED else XiangqiSide.BLACK)
        }

        private fun encodeBoard(cells: Array<XiangqiPiece?>): String {
            val sb = StringBuilder(90)
            for (i in 0..89) sb.append(codeOf(cells[i]))
            return sb.toString()
        }

        private fun decodeBoard(text: String): Array<XiangqiPiece?> {
            require(text.length == 90) { "棋盘码长度必须 90，实际 ${text.length}" }
            val cells = arrayOfNulls<XiangqiPiece?>(90)
            var redGeneral = 0
            var blackGeneral = 0
            for (sq in 0..89) {
                val c = text[sq]
                if (c == '.') continue
                val p = pieceFromCode(c)
                    ?: throw IllegalArgumentException("第 $sq 格棋子码非法：'$c'")
                if (p.kind == XiangqiKind.GENERAL) {
                    if (p.side == XiangqiSide.RED) redGeneral++ else blackGeneral++
                }
                cells[sq] = p
            }
            require(redGeneral == 1 && blackGeneral == 1) { "双方必须各有且仅有一个将/帅" }
            return cells
        }

        private val json = Json { ignoreUnknownKeys = true }

        /** 标准开局（红先）。每次访问返回全新实例。 */
        val STARTING: XiangqiEngine
            get() = XiangqiEngine(decodeBoard(START_FEN))

        fun starting(style: GomokuStyle): XiangqiEngine =
            XiangqiEngine(decodeBoard(START_FEN), style)

        /** 标准初始局面码表：黑 rank0 底线→rank3 卒，红 rank9 底线→rank6 兵。 */
        private const val START_FEN =
            "rheakaehr" +
                "........." +
                ".c.....c." +
                "p.p.p.p.p" +
                "........." +
                "........." +
                "P.P.P.P.P" +
                ".C.....C." +
                "........." +
                "RHEAKAEHR"

        /** 从 [stateJson] 还原，undo 历史完整；非法输入抛 [IllegalArgumentException]。 */
        fun fromStateJson(json: String): XiangqiEngine {
            val st = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }
                .decodeFromString<XiangqiState>(json)
            val engine = XiangqiEngine(decodeBoard(st.board))
            engine.turnSide = if (st.turn == 'R') XiangqiSide.RED else XiangqiSide.BLACK
            engine.history.clear()
            for (ply in st.history) engine.history.add(PlyRecord(decodeBoard(ply.board), ply.turn))
            engine.rebuildAux()
            engine.legalCache = null
            engine.refreshOver()
            return engine
        }
    }
}

/** 持久化整状态：当前局面码表 + 行棋方 + 各半回合前快照。 */
@Serializable
internal data class XiangqiState(
    val version: Int = 1,
    val board: String,
    val turn: Char,
    val history: List<PlyState> = emptyList(),
)

/** 持久化的单个快照（该快照局面下的行棋方为 turn）。 */
@Serializable
internal data class PlyState(
    val board: String,
    val turn: Char,
)
