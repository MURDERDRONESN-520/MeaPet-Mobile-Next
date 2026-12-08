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
import kotlin.math.abs

/**
 * 国际象棋引擎（玩家执白先行，AI 执黑）。
 *
 * ## 坐标约定
 * `square = rank * 8 + file`，**rank 0 = 棋盘第 8 排**、rank 7 = 第 1 排；file 0 = a 列。
 * 索引从 a8 逐行扫到 h1：0 = a8、7 = h8、8 = a7、36 = e4、52 = e2、56 = a1、60 = e1（白王初始位）、63 = h1。
 * 棋子用大小写字母表示：大写 = 白（`P N B R Q K`），小写 = 黑，`'.'` = 空格。
 *
 * ## 与规则书之间的几处取舍（都是有意为之，改前先读）
 * - **升变**：着法生成只产出 `promo = 'Q'`（自动升后），所以一格只有一条升变着法，UI 不必再选。
 *   要低升就显式 `play(Move(from, to, 'N'))`——合法性按 `(from, to)` 判定，`promo` 只决定落成的子。
 * - **吃过路兵**：双步推进即登记 ep 目标格并写进 FEN（传统 FEN 写法，不做"必须真有兵能吃"的严格校验）。
 *   换来的是 FEN 往返自洽：导出再导入不会丢 ep 字段。
 * - **50 回合**：半着钟（无吃子、无兵动）累计 100 层直接判和，等价 50 回合，不需一方"主张"。
 * - **子力不足**：只覆盖规则要求的 K vs K 与「单马/单象 + 单王 vs 单王」。
 *   双马、同色象对这类"理论上无法将杀"的局面不判和——判它要做将杀可达性分析，超出小游戏需要。
 * - **AI**：2 层 negamax + alpha-beta + MVV-LVA 排序，无静态延伸，因此"吃子刚落下的悬子局面"会略高估；
 *   换过来的是每步远低于 500ms。
 *
 * ## 状态、回退与存档
 * [play] 前压入整份状态快照，[undo] 弹栈复原，着法历史与重复局面计数同步回退；
 * [stateJson] 存起始 FEN + 坐标着法序列，读档靠回放重建派生状态，所以存档恢复后判和与回退能力都在。
 */
class ChessEngine private constructor(
    /** 棋风（#7）：激进重位置分、稳健重子力分。 */
    var style: GomokuStyle = GomokuStyle.DEFENSIVE
) {

    /** 一步着法。`promo` 仅在 `to` 落在对方底线时生效，默认升后。 */
    data class Move(
        val from: Int,
        val to: Int,
        val promo: Char = 'Q',
    )

    /** 行棋方，`'W'` / `'B'`。 */
    var turn: Char = WHITE
        private set

    private val board = CharArray(64) { EMPTY }

    /** 易位权四位：0=白短(K) 1=白长(Q) 2=黑短(k) 3=黑长(q) */
    private val rights = BooleanArray(4)
    private var epTarget = NO_SQUARE
    private var halfmoveClock = 0
    private var fullmoveNumber = 1

    /** 本局起点 FEN：存档只存它加着法序列，回放即可重建当前局面 */
    private var startFen = START_FEN

    private val positionKeys = ArrayList<String>()
    private val history = ArrayList<String>()
    private val snapshots = ArrayList<Snapshot>()

    init {
        loadFen(START_FEN)
    }

    // ── 局面查询 ──────────────────────────────────────────────

    /** 当前行棋方是否被将。 */
    val inCheck: Boolean get() = isInCheckOf(turn)

    /** 胜方 `'W'`/`'B'`；未分胜负（含和棋与未完局）为 `null`。 */
    val winner: Char?
        get() = if (legalMoves().isEmpty() && isInCheckOf(turn)) opposite(turn) else null

    /**
     * 和棋：逼和、50 回合、三次重复、子力不足。
     * 将杀优先——同一局面两者都成立时由 [winner] 说话，这里让路。
     */
    val isDraw: Boolean
        get() {
            if (winner != null) return false
            if (legalMoves().isEmpty()) return true
            if (halfmoveClock >= HALFMOVE_DRAW_PLY) return true
            if (hasThreefoldRepetition()) return true
            return hasInsufficientMaterial()
        }

    val isOver: Boolean get() = winner != null || isDraw

    /** 某格棋子（`'.'` = 空），越界按空格处理，供 UI 直接取格。 */
    fun cellAt(sq: Int): Char = if (sq in 0 until 64) board[sq] else EMPTY

    /** `36 -> "e4"`。 */
    fun squareName(sq: Int): String = if (sq in 0 until 64) "${'a' + sq % 8}${8 - sq / 8}" else "?"

    /** `"e4" -> 36`，非法输入返回 -1。 */
    fun squareOf(name: String): Int {
        if (name.length < 2) return NO_SQUARE
        val f = name[0].lowercaseChar() - 'a'
        val rank = name[1].digitToInt()
        if (f !in 0..7 || rank !in 1..8) return NO_SQUARE
        return (8 - rank) * 8 + f
    }

    /**
     * 棋盘文本：8 行、每行 8 字符，第 0 行是第 8 排（a8..h8），空位 `'.'`，大写 = 白。
     * 行 i 列 j 对应 `square = i * 8 + j`，与 [cellAt] 同一套坐标。
     */
    fun rowsForUi(): List<String> = (0 until 8).map { r -> (0 until 8).map { board[r * 8 + it] }.joinToString("") }

    // ── 着法 ──────────────────────────────────────────────────

    /** 当前行棋方的全部合法着法。 */
    fun legalMoves(): List<Move> = filterLegal(turn, generatePseudoMoves(turn))

    /** 指定格的合法着法；空格、非行棋方的子都返回空表。 */
    fun legalMovesFrom(sq: Int): List<Move> {
        if (sq !in 0 until 64 || !isColorOf(board[sq], turn)) return emptyList()
        val pseudo = ArrayList<Move>(16)
        genFrom(sq, board[sq], turn, pseudo)
        return filterLegal(turn, pseudo)
    }

    /** 坐标入口：`play(52, 36)` = e2e4；`promo = null` 按升后处理。 */
    fun play(from: Int, to: Int, promo: Char? = QUEEN): Boolean = play(Move(from, to, promo ?: QUEEN))

    /**
     * 走一步。只有合法着法才落子并记账，其余一律拒绝且状态不变。
     * 合法性由 [legalMoves] 生成器裁定（含"送将不合法"），这里只负责匹配与升变字符替换。
     */
    fun play(m: Move): Boolean {
        if (m.from !in 0 until 64 || m.to !in 0 until 64 || isOver) return false
        if (!isColorOf(board[m.from], turn)) return false
        val match = legalMoves().firstOrNull { it.from == m.from && it.to == m.to } ?: return false
        val isPromotion = upper(board[m.from]) == 'P' && isPromotionRank(m.to, turn)
        val finalMove = if (isPromotion) {
            val piece = promoToPiece(m.promo ?: QUEEN, turn) ?: return false
            Move(m.from, m.to, piece.uppercaseChar())
        } else match
        snapshots.add(captureSnapshot())
        make(finalMove)
        history.add(toCoordString(finalMove))
        positionKeys.add(positionKey())
        return true
    }

    val canUndo: Boolean get() = snapshots.isNotEmpty()

    /** 已走步数（统计用，#4）。 */
    val moveCount: Int get() = history.size

    /** 回退一步（撤销玩家或 AI 的任一落子）；无历史时 false。 */
    fun undo(): Boolean {
        if (snapshots.isEmpty()) return false
        val s = snapshots.removeAt(snapshots.size - 1)
        s.board.copyInto(board)
        turn = s.turn
        s.rights.copyInto(rights)
        epTarget = s.ep
        halfmoveClock = s.halfmove
        fullmoveNumber = s.fullmove
        if (positionKeys.size > 1) positionKeys.removeAt(positionKeys.size - 1)
        if (history.isNotEmpty()) history.removeAt(history.size - 1)
        return true
    }

    /** AI（黑方）落子。轮到白方或已终局时 false。 */
    fun aiMove(): Boolean {
        if (turn != BLACK || isOver) return false
        val moves = ArrayList(legalMoves())
        if (moves.isEmpty()) return false
        orderMoves(moves)
        var best = moves[0]
        var bestScore = -INF
        var alpha = -INF
        for (m in moves) {
            val rec = make(m)
            // 根节点用全窗口开 beta，只收紧 alpha：避免兄弟着法被根局部的截断误剪
            val score = -search(depth = AI_DEPTH - 1, alpha = -INF, beta = -alpha)
            unmake(rec)
            if (score > bestScore) {
                bestScore = score
                best = m
            }
            if (score > alpha) alpha = score
        }
        return play(best)
    }

    // ── 搜索 ──────────────────────────────────────────────────

    /**
     * negamax + alpha-beta，2 层。无吃子延伸，叶子做静态分。
     * 杀棋按层号衰减，让搜索优先挑短杀、慢杀判负时留够体面。
     */
    private fun search(depth: Int, alpha: Int, beta: Int): Int {
        if (depth <= 0) return sideScore()
        val moves = ArrayList(filterLegal(turn, generatePseudoMoves(turn)))
        if (moves.isEmpty()) return if (isInCheckOf(turn)) -(MATE - (AI_DEPTH - depth)) else 0
        orderMoves(moves)
        var best = -INF
        var a = alpha
        for (m in moves) {
            val rec = make(m)
            val score = -search(depth - 1, -beta, -a)
            unmake(rec)
            if (score > best) best = score
            if (best > a) a = best
            if (a >= beta) break
        }
        return best
    }

    /** 行棋方视角的静态分，negamax 用。 */
    private fun sideScore(): Int = if (turn == WHITE) evaluate() else -evaluate()

    /** 静态分 = 子力（兵1 马3 象3.2 车5 后9，单位厘兵）+ 兵/马中心化位置分，正数 = 白优。 */
    private fun evaluate(): Int {
        var score = 0
        for (sq in 0 until 64) {
            val p = board[sq]
            if (p == EMPTY) continue
            val white = p.isUpperCase()
            val idx = if (white) sq else sq xor 56
            val pst = if (p == 'P' || p == 'p') PAWN_PST[idx] else if (p == 'N' || p == 'n') KNIGHT_PST[idx] else 0
            var v = when (style) {
                GomokuStyle.AGGRESSIVE -> pieceValue(p) * 7 / 10 + pst * 3 / 2
                GomokuStyle.DEFENSIVE -> pieceValue(p) * 13 / 10 + pst * 3 / 5
                GomokuStyle.BALANCED -> pieceValue(p) + pst
            }
            score += if (white) v else -v
        }
        return score
    }

    /** MVV-LVA：吃大子、用小子靠前；升变最前，使浅层先看到强子路。 */
    private fun orderMoves(moves: MutableList<Move>) {
        moves.sortByDescending { moveScore(it) }
    }

    private fun moveScore(m: Move): Int {
        val victim = board[m.to]
        var score = if (victim == EMPTY) 0 else pieceValue(victim) * 100
        val mover = board[m.from]
        score -= pieceValue(mover)
        if (upper(mover) == 'P' && isPromotionRank(m.to, colorOf(mover))) score += 10_000
        return score
    }

    private fun pieceValue(p: Char): Int = when (upper(p)) {
        'P' -> 100
        'N' -> 300
        'B' -> 320
        'R' -> 500
        'Q' -> 900
        else -> 0
    }

    // ── 着法生成 ──────────────────────────────────────────────

    /** 伪合法着法：不含"走完己方王不被将"过滤；易位自带穿越格检查。 */
    private fun generatePseudoMoves(color: Char): ArrayList<Move> {
        val out = ArrayList<Move>(48)
        for (sq in 0 until 64) {
            val p = board[sq]
            if (p != EMPTY && isColorOf(p, color)) genFrom(sq, p, color, out)
        }
        return out
    }

    /** 过滤掉送将着法。逐着 make/unmake，棋盘状态在返回前完整复原。 */
    private fun filterLegal(color: Char, pseudo: List<Move>): List<Move> {
        val out = ArrayList<Move>(pseudo.size)
        for (m in pseudo) {
            val rec = make(m)
            if (!isInCheckOf(color)) out.add(m)
            unmake(rec)
        }
        return out
    }

    private fun genFrom(sq: Int, p: Char, color: Char, out: ArrayList<Move>) {
        when (upper(p)) {
            'P' -> genPawn(sq, color, out)
            'N' -> jumpOnto(sq, KNIGHT_DR, KNIGHT_DF, color, p, out)
            'B' -> slideOnto(sq, DIAG_DR, DIAG_DF, color, p, out)
            'R' -> slideOnto(sq, ORTH_DR, ORTH_DF, color, p, out)
            'Q' -> {
                slideOnto(sq, ORTH_DR, ORTH_DF, color, p, out)
                slideOnto(sq, DIAG_DR, DIAG_DF, color, p, out)
            }
            'K' -> {
                jumpOnto(sq, DIAG_DR + intArrayOf(0), DIAG_DF + intArrayOf(0), color, p, out)
                jumpOnto(sq, ORTH_DR, ORTH_DF, color, p, out)
                genCastling(color, out)
            }
        }
    }

    private fun jumpOnto(sq: Int, dr: IntArray, df: IntArray, color: Char, piece: Char, out: ArrayList<Move>) {
        for (t in targetsOf(sq, dr, df)) if (t != NO_SQUARE && !isColorOf(board[t], color)) out.add(Move(sq, t))
    }

    private fun slideOnto(sq: Int, dr: IntArray, df: IntArray, color: Char, piece: Char, out: ArrayList<Move>) {
        for (d in dr.indices) {
            var r = sq / 8 + dr[d]
            var f = sq % 8 + df[d]
            while (r in 0..7 && f in 0..7) {
                val t = r * 8 + f
                if (isColorOf(board[t], color)) break
                out.add(Move(sq, t))
                if (board[t] != EMPTY) break
                r += dr[d]
                f += df[d]
            }
        }
    }

    private fun targetsOf(sq: Int, dr: IntArray, df: IntArray): IntArray {
        val r0 = sq / 8
        val f0 = sq % 8
        val out = IntArray(dr.size) { NO_SQUARE }
        for (d in dr.indices) {
            val r = r0 + dr[d]
            val f = f0 + df[d]
            if (r in 0..7 && f in 0..7) out[d] = r * 8 + f
        }
        return out
    }

    private fun genPawn(sq: Int, color: Char, out: ArrayList<Move>) {
        val white = color == WHITE
        val r = sq / 8
        val f = sq % 8
        // 底线不该残留未升变的兵（残缺 FEN 会），前进前先挡住越界
        if (if (white) r == 0 else r == 7) return
        val step = if (white) -8 else 8
        val one = sq + step
        if (board[one] == EMPTY) {
            out.add(Move(sq, one))
            val startRank = if (white) PAWN_START_RANK_W else PAWN_START_RANK_B
            if (r == startRank && board[sq + step * 2] == EMPTY) out.add(Move(sq, sq + step * 2))
        }
        for (df in intArrayOf(-1, 1)) {
            val nf = f + df
            if (nf !in 0..7) continue
            val t = one + df
            val victim = board[t]
            if (victim != EMPTY) {
                if (!isColorOf(victim, color)) out.add(Move(sq, t))
            } else if (t == epTarget) {
                out.add(Move(sq, t)) // 吃过路兵不可能同时升变
            }
        }
    }

    private fun genCastling(color: Char, out: ArrayList<Move>) {
        val white = color == WHITE
        val kingSq = if (white) E1 else E8
        if (board[kingSq] != if (white) 'K' else 'k') return
        val by = opposite(color)
        if (rights[if (white) R_W_K else R_B_K] &&
            board[if (white) F1 else F8] == EMPTY && board[if (white) G1 else G8] == EMPTY &&
            board[if (white) H1 else H8] == (if (white) 'R' else 'r') &&
            !isAttacked(kingSq, by) && !isAttacked(kingSq + 1, by) && !isAttacked(kingSq + 2, by)
        ) {
            out.add(Move(kingSq, kingSq + 2))
        }
        if (rights[if (white) R_W_Q else R_B_Q] &&
            board[if (white) D1 else D8] == EMPTY && board[if (white) C1 else C8] == EMPTY &&
            board[if (white) B1 else B8] == EMPTY &&
            board[if (white) A1 else A8] == (if (white) 'R' else 'r') &&
            !isAttacked(kingSq, by) && !isAttacked(kingSq - 1, by) && !isAttacked(kingSq - 2, by)
        ) {
            out.add(Move(kingSq, kingSq - 2))
        }
    }

    // ── 攻击判定 ──────────────────────────────────────────────

    /** `sq` 是否被 `by` 方攻击。纯几何扫描，不改动棋盘。 */
    private fun isAttacked(sq: Int, by: Char): Boolean {
        if (sq < 0) return false
        val r = sq / 8
        val f = sq % 8
        val pawn = if (by == WHITE) 'P' else 'p'
        val pr = if (by == WHITE) r + 1 else r - 1
        if (pr in 0..7) {
            for (df in intArrayOf(-1, 1)) {
                val nf = f + df
                if (nf in 0..7 && board[pr * 8 + nf] == pawn) return true
            }
        }
        val knight = if (by == WHITE) 'N' else 'n'
        for (t in targetsOf(sq, KNIGHT_DR, KNIGHT_DF)) if (t != NO_SQUARE && board[t] == knight) return true
        val king = if (by == WHITE) 'K' else 'k'
        for (t in targetsOf(sq, KING_DR, KING_DF)) if (t != NO_SQUARE && board[t] == king) return true
        if (rayHits(sq, ORTH_DR, ORTH_DF, if (by == WHITE) "RQ" else "rq")) return true
        return rayHits(sq, DIAG_DR, DIAG_DF, if (by == WHITE) "BQ" else "bq")
    }

    private fun rayHits(sq: Int, dr: IntArray, df: IntArray, attackers: String): Boolean {
        for (d in dr.indices) {
            var r = sq / 8 + dr[d]
            var f = sq % 8 + df[d]
            while (r in 0..7 && f in 0..7) {
                val p = board[r * 8 + f]
                if (p != EMPTY) {
                    if (p in attackers) return true
                    break
                }
                r += dr[d]
                f += df[d]
            }
        }
        return false
    }

    private fun kingSquare(color: Char): Int {
        val k = if (color == WHITE) 'K' else 'k'
        for (sq in 0 until 64) if (board[sq] == k) return sq
        // 残缺 FEN 可能没有王；无王即无从被将，按"不被将"处理以免卡死着法生成
        return NO_SQUARE
    }

    private fun isInCheckOf(color: Char): Boolean = isAttacked(kingSquare(color), opposite(color))

    // ── 状态变更（make / unmake）──────────────────────────────

    /**
     * 落子并返回回退记录。搜索节点靠它做无损往返，
     * 因此除棋盘外的一切（易位权、ep、两个计数器、行棋方）都必须成对还原。
     */
    private fun make(m: Move): UndoRec {
        val piece = board[m.from]
        val moverColor = turn
        val white = moverColor == WHITE
        val captured = board[m.to]
        val isPawn = upper(piece) == 'P'
        val epCapture = isPawn && m.to == epTarget && captured == EMPTY
        val rec = UndoRec(
            move = m, piece = piece, captured = captured, moverColor = moverColor,
            epBefore = epTarget, rightsBefore = rights.copyOf(),
            halfmoveBefore = halfmoveClock, fullmoveBefore = fullmoveNumber,
            rookSq = if (isKingHop(piece, m.from, m.to)) rookSourceOf(m.to) else NO_SQUARE,
            epPawnSq = if (epCapture) if (white) m.to + 8 else m.to - 8 else NO_SQUARE,
        )

        updateCastlingRights(m.from, m.to, piece, captured)
        epTarget = if (isPawn && abs(m.to - m.from) == 16) (m.from + m.to) / 2 else NO_SQUARE

        board[m.from] = EMPTY
        board[m.to] = if (isPawn && isPromotionRank(m.to, moverColor)) promoToPiece(m.promo, moverColor) ?: piece else piece
        if (epCapture) board[rec.epPawnSq] = EMPTY
        if (rec.rookSq != NO_SQUARE) {
            board[rookTargetOf(m.to)] = board[rec.rookSq]
            board[rec.rookSq] = EMPTY
        }

        halfmoveClock = if (isPawn || captured != EMPTY) 0 else halfmoveClock + 1
        if (turn == BLACK) fullmoveNumber++
        turn = opposite(turn)
        return rec
    }

    private fun unmake(rec: UndoRec) {
        val m = rec.move
        turn = rec.moverColor
        board[m.from] = rec.piece
        board[m.to] = rec.captured
        if (rec.epPawnSq != NO_SQUARE) board[rec.epPawnSq] = if (rec.moverColor == WHITE) 'p' else 'P'
        if (rec.rookSq != NO_SQUARE) {
            board[rec.rookSq] = board[rookTargetOf(m.to)]
            board[rookTargetOf(m.to)] = EMPTY
        }
        rec.rightsBefore.copyInto(rights)
        epTarget = rec.epBefore
        halfmoveClock = rec.halfmoveBefore
        fullmoveNumber = rec.fullmoveBefore
    }

    /** 王横移两格即视为易位；纵向合法性已在着法生成与 [play] 里把过关。 */
    private fun isKingHop(piece: Char, from: Int, to: Int): Boolean =
        upper(piece) == 'K' && abs(to - from) == 2

    private fun rookSourceOf(kingTo: Int): Int = when (kingTo) {
        G1 -> H1
        C1 -> A1
        G8 -> H8
        C8 -> A8
        else -> NO_SQUARE
    }

    private fun rookTargetOf(kingTo: Int): Int = when (kingTo) {
        G1 -> F1
        C1 -> D1
        G8 -> F8
        C8 -> D8
        else -> NO_SQUARE
    }

    private fun updateCastlingRights(from: Int, to: Int, piece: Char, captured: Char) {
        when {
            piece == 'K' -> {
                rights[R_W_K] = false
                rights[R_W_Q] = false
            }
            piece == 'k' -> {
                rights[R_B_K] = false
                rights[R_B_Q] = false
            }
            from == H1 && piece == 'R' -> rights[R_W_K] = false
            from == A1 && piece == 'R' -> rights[R_W_Q] = false
            from == H8 && piece == 'r' -> rights[R_B_K] = false
            from == A8 && piece == 'r' -> rights[R_B_Q] = false
        }
        // 车在开局格被吃，守方那侧易位权当场作废
        when (to) {
            H1 -> if (captured == 'R') rights[R_W_K] = false
            A1 -> if (captured == 'R') rights[R_W_Q] = false
            H8 -> if (captured == 'r') rights[R_B_K] = false
            A8 -> if (captured == 'r') rights[R_B_Q] = false
        }
    }

    private fun captureSnapshot(): Snapshot =
        Snapshot(board.copyOf(), turn, rights.copyOf(), epTarget, halfmoveClock, fullmoveNumber)

    /** 局面色 = 棋盘 + 行棋方 + 易位权 + ep 目标格，三次重复按它比对。 */
    private fun positionKey(): String =
        board.concatToString() + '|' + turn + '|' + castleFen() + '|' + epTarget

    private fun hasThreefoldRepetition(): Boolean {
        if (positionKeys.isEmpty()) return false
        val key = positionKeys[positionKeys.size - 1]
        var count = 0
        for (k in positionKeys) {
            if (k == key) {
                count++
                if (count >= 3) return true
            }
        }
        return false
    }

    /** 双方除王之外的子力总数 ≤ 1，即 K vs K 或 K+单轻子 vs K。 */
    private fun hasInsufficientMaterial(): Boolean {
        var minors = 0
        for (sq in 0 until 64) {
            val p = board[sq]
            if (p == EMPTY || upper(p) == 'K') continue
            if (upper(p) == 'N' || upper(p) == 'B') {
                minors++
                if (minors > 1) return false
            } else return false // 兵/车/后一律算足料
        }
        return true
    }

    // ── FEN ───────────────────────────────────────────────────

    /** 导出六段 FEN：board / turn / castling / ep / halfmove / fullmove。 */
    fun fen(): String = buildString {
        for (r in 0 until 8) {
            var empty = 0
            for (f in 0 until 8) {
                val p = board[r * 8 + f]
                if (p == EMPTY) {
                    empty++
                } else {
                    if (empty > 0) append(empty)
                    empty = 0
                    append(p)
                }
            }
            if (empty > 0) append(empty)
            if (r < 7) append('/')
        }
        append(' ').append(if (turn == WHITE) 'w' else 'b')
        append(' ').append(castleFen())
        append(' ').append(if (epTarget == NO_SQUARE) "-" else squareName(epTarget))
        append(' ').append(halfmoveClock)
        append(' ').append(fullmoveNumber)
    }

    private fun castleFen(): String = buildString {
        if (rights[R_W_K]) append('K')
        if (rights[R_W_Q]) append('Q')
        if (rights[R_B_K]) append('k')
        if (rights[R_B_Q]) append('q')
        if (isEmpty()) append('-')
    }

    /**
     * 载入 FEN 并清空历史（起一局新棋）。少于六段的残缺 FEN 按默认值补齐、越界字符忽略——
     * 桌宠场景里宁可对残缺存档容错，也不让 UI 因为一条字符串崩掉。
     */
    private fun loadFen(fen: String) {
        val parts = fen.trim().split(WHITESPACE)
        board.fill(EMPTY)
        val rows = parts[0].split('/')
        for ((r, row) in rows.withIndex()) {
            if (r > 7) break
            var f = 0
            for (ch in row) {
                if (ch.isDigit()) {
                    f += ch - '0'
                } else if (ch in PIECE_LETTERS) {
                    if (f in 0..7) board[r * 8 + f] = ch
                    f++
                }
                if (f > 7) break
            }
        }
        turn = if (parts.size > 1 && parts[1].startsWith('b')) BLACK else WHITE
        rights.fill(false)
        val castle = if (parts.size > 2) parts[2] else "KQkq"
        rights[R_W_K] = 'K' in castle
        rights[R_W_Q] = 'Q' in castle
        rights[R_B_K] = 'k' in castle
        rights[R_B_Q] = 'q' in castle
        epTarget = if (parts.size > 3 && parts[3] != "-") squareOf(parts[3]) else NO_SQUARE
        halfmoveClock = parts.getOrNull(4)?.toIntOrNull()?.coerceAtLeast(0) ?: 0
        fullmoveNumber = parts.getOrNull(5)?.toIntOrNull()?.coerceAtLeast(1) ?: 1
        snapshots.clear()
        history.clear()
        positionKeys.clear()
        positionKeys.add(positionKey())
        startFen = fen.trim()
    }

    // ── 存档 ──────────────────────────────────────────────────

    /**
     * 存档 JSON：起始 FEN + 当前 FEN + 坐标着法序列 + 终局标记。
     * 王车权与 ep 由 FEN 自带；重复局面计数与回退栈不在 JSON 里，读档回放着法重建。
     */
    fun stateJson(): String = JSON.encodeToString(
        PersistedState.serializer(),
        PersistedState(startFen, fen(), history.toList(), winner, isDraw, isOver),
    )

    /**
     * 读档：按起始 FEN 摆好再回放着法。某一步对不上就停在已复现的局面——
     * 存档被半路改坏时给出最接近的可玩局面，而不是抛异常。
     */
    private fun loadStateJson(json: String) {
        val state = runCatching { JSON.decodeFromString(PersistedState.serializer(), json) }.getOrNull() ?: return
        loadFen(state.startFen)
        for (coord in state.moves) {
            val m = parseCoord(coord) ?: break
            if (!play(m)) break
        }
    }

    private fun parseCoord(s: String): Move? {
        if (s.length < 4) return null
        val from = squareOf(s.substring(0, 2))
        val to = squareOf(s.substring(2, 4))
        if (from == NO_SQUARE || to == NO_SQUARE) return null
        val promo = if (s.length > 4) s[4].uppercaseChar() else QUEEN
        return Move(from, to, if (promo in "QRBN") promo else QUEEN)
    }

    private fun toCoordString(m: Move): String = squareName(m.from) + squareName(m.to) + m.promo.lowercaseChar()

    // ── 小工具 ────────────────────────────────────────────────

    private fun isPromotionRank(to: Int, color: Char): Boolean =
        if (color == WHITE) to / 8 == 0 else to / 8 == 7

    /** 升变字符 → 棋子；非法字符返回 null，由调用方拒绝这步棋。 */
    private fun promoToPiece(promo: Char?, color: Char): Char? {
        val mapped = when (promo ?: QUEEN) {
            'Q' -> 'Q'
            'R' -> 'R'
            'B' -> 'B'
            'N' -> 'N'
            else -> return null
        }
        return if (color == WHITE) mapped else mapped.lowercaseChar()
    }

    private fun colorOf(p: Char): Char = if (p == EMPTY) NO_COLOR else if (p.isUpperCase()) WHITE else BLACK

    private fun isColorOf(p: Char, color: Char): Boolean = p != EMPTY && colorOf(p) == color

    private fun upper(p: Char): Char = p.uppercaseChar()

    private fun opposite(color: Char): Char = if (color == WHITE) BLACK else WHITE

    /** 落子前的完整状态，[undo] 弹回这一格。 */
    private class Snapshot(
        val board: CharArray,
        val turn: Char,
        val rights: BooleanArray,
        val ep: Int,
        val halfmove: Int,
        val fullmove: Int,
    )

    /** make/unmake 的配对记录，搜索内部用，不含快照。 */
    private class UndoRec(
        val move: Move,
        val piece: Char,
        val captured: Char,
        val moverColor: Char,
        val epBefore: Int,
        val rightsBefore: BooleanArray,
        val halfmoveBefore: Int,
        val fullmoveBefore: Int,
        val rookSq: Int,
        val epPawnSq: Int,
    )

    /** 存档载荷。`winner` 只是给人看的标记，恢复后仍由引擎现算为准。 */
    @Serializable
    internal data class PersistedState(
        val startFen: String,
        val fen: String,
        val moves: List<String>,
        val winner: Char?,
        val draw: Boolean,
        val over: Boolean,
    )

    companion object {

        const val WHITE = 'W'
        const val BLACK = 'B'

        private const val EMPTY = '.'
        private const val NO_SQUARE = -1
        private const val NO_COLOR = ' '
        private const val QUEEN = 'Q'
        private const val START_FEN = "rnbqkbnr/pppppppp/8/8/8/8/PPPPPPPP/RNBQKBNR w KQkq - 0 1"

        // 第 8 排在左、第 1 排在右；同一行内 a→h
        private const val A8 = 0
        private const val B8 = 1
        private const val C8 = 2
        private const val D8 = 3
        private const val E8 = 4
        private const val F8 = 5
        private const val G8 = 6
        private const val H8 = 7
        private const val A1 = 56
        private const val B1 = 57
        private const val C1 = 58
        private const val D1 = 59
        private const val E1 = 60
        private const val F1 = 61
        private const val G1 = 62
        private const val H1 = 63

        private const val PAWN_START_RANK_W = 6
        private const val PAWN_START_RANK_B = 1

        private const val R_W_K = 0
        private const val R_W_Q = 1
        private const val R_B_K = 2
        private const val R_B_Q = 3

        /** 半着钟 100 层 = 50 回合无吃子无兵动 */
        private const val HALFMOVE_DRAW_PLY = 100

        /** 桌宠小游戏的棋力天花板：2 层足够走出不白送的棋，且每步远小于 500ms */
        private const val AI_DEPTH = 2

        private const val INF = 1_000_000
        private const val MATE = 100_000

        private val WHITESPACE = Regex("\\s+")
        private const val PIECE_LETTERS = "pnbrqkPNBRQK"

        // 位置表按索引语义写死：下标 0 = a8、63 = h1；黑方取 sq xor 56（上下翻转 rank）复用同一张表
        private val PAWN_PST = intArrayOf(
            0, 0, 0, 0, 0, 0, 0, 0,
            50, 50, 50, 50, 50, 50, 50, 50,
            10, 10, 20, 30, 30, 20, 10, 10,
            5, 5, 10, 25, 25, 10, 5, 5,
            0, 0, 0, 20, 20, 0, 0, 0,
            5, -5, -10, 0, 0, -10, -5, 5,
            5, 10, 10, -20, -20, 10, 10, 5,
            0, 0, 0, 0, 0, 0, 0, 0,
        )

        private val KNIGHT_PST = intArrayOf(
            -50, -40, -30, -30, -30, -30, -40, -50,
            -40, -20, 0, 0, 0, 0, -20, -40,
            -30, 0, 10, 15, 15, 10, 0, -30,
            -30, 5, 10, 20, 20, 10, 5, -30,
            -30, 0, 10, 15, 15, 10, 0, -30,
            -30, 5, 10, 15, 15, 10, 5, -30,
            -40, -20, 0, 10, 10, 0, -20, -40,
            -50, -40, -30, -30, -30, -30, -40, -50,
        )

        private val ORTH_DR = intArrayOf(-1, 1, 0, 0)
        private val ORTH_DF = intArrayOf(0, 0, -1, 1)
        private val DIAG_DR = intArrayOf(-1, -1, 1, 1)
        private val DIAG_DF = intArrayOf(-1, 1, -1, 1)
        private val KING_DR = intArrayOf(-1, -1, -1, 0, 0, 1, 1, 1)
        private val KING_DF = intArrayOf(-1, 0, 1, -1, 1, -1, 0, 1)
        private val KNIGHT_DR = intArrayOf(-2, -2, -1, -1, 1, 1, 2, 2)
        private val KNIGHT_DF = intArrayOf(-1, 1, -2, 2, -2, 2, -1, 1)

        private val JSON = Json { encodeDefaults = true }

        /** 标准开局；每次取用都是全新实例，互不共享状态。 */
        val STARTING: ChessEngine get() = fromFen(START_FEN)

        fun starting(style: GomokuStyle): ChessEngine = fromFen(START_FEN, style)

        /** 从 FEN 建局。 */
        fun fromFen(fen: String, style: GomokuStyle = GomokuStyle.DEFENSIVE): ChessEngine = ChessEngine(style).apply { loadFen(fen) }

        /** 从 [stateJson] 建的存档建局；解析失败留在标准开局，不抛异常。 */
        fun fromStateJson(json: String): ChessEngine = ChessEngine().apply { loadStateJson(json) }
    }
}
