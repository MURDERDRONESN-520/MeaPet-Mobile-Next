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
import java.util.Random

/**
 * 飞行棋（经典双人对竞）：玩家蓝（'P'）先行，AI 黄（'A'），各 4 子。
 *
 * 棋盘模型：
 * - 共享外环 52 格（绝对格号 0..51）；各方起点绝对格 = 玩家序号×26（蓝 0、黄 26）。
 * - 每颗棋子以“进度值”表示：-1 = 营地；0..50 = 外环（相对自己起点已走的格数）；
 *   51..56 = 私有 home 列 H1..H6；57 = 抵达终点。绝对环格 = (起点 + 进度) % 52，
 *   仅对进度 0..50 有意义。
 *
 * 规格歧义定案：
 * - 安全格（星星格）取标准集 {0, 13, 26, 39}，对所有玩家一致；其上永不发生吃子。
 *   两个起点 0/26 恰在集合内，出营落点天然安全，无需“仅主人安全”的分支。
 * - H6（进度 56）是瞬时落点：精确走到即完成，棋子状态直接落到 57 并离开棋盘；
 *   静止棋子最多停在 H5（55）。“越界”即 进度+步数 > 56，对该内容棋子非法。
 * - 连续第三个 6 直接剥夺整个回合并移交对方：第三次 6 的掷值仍由 [roll] 返回，
 *   但不缓存骰子、不允许移动。
 * - [random] 只用于掷骰（nextInt(6)+1，1..6 均匀）；AI 启发式的同级决胜是
 *   确定性的（进度降序、再比棋子 id），不消耗 RNG。
 * - 快照存 seed + rollsConsumed 以便重建后骰子流严格续接；但 java.util.Random
 *   不暴露种子，故仅当构造时通过 [snapshotSeed] 显式提供种子，快照才携带 seed，
 *   否则重建引擎的后续骰子只能另起炉灶（进度/轮次/当前骰子仍然一致）。
 */
class LudoEngine(
    random: Random = Random(),
    private val snapshotSeed: Long? = null,
    /** 棋风（#7）：激进型同级决胜偏推进幅度，稳健型偏离终点最近。 */
    var style: GomokuStyle = GomokuStyle.DEFENSIVE,
) {

    companion object {
        const val RING_SIZE = 52
        const val HALF_RING = 26
        const val PIECES_PER_SIDE = 4
        const val BASE = -1
        const val RING_LAST = 50
        const val HOME_GOAL = 56
        const val FINISHED = 57

        const val PLAYER = 'P'
        const val AI = 'A'

        /** 星星安全格：任何棋子落在其上都不吃子、也不被吃。 */
        val SAFE_CELLS: Set<Int> = setOf(0, 13, 26, 39)

        private const val DICE_SIDES = 6
        private const val SIX = 6
        private const val MAX_CONSECUTIVE_SIXES = 3

        private val json = Json { ignoreUnknownKeys = true }

        /**
         * 从 [stateJson] 重建引擎。seed 非空时重建的随机源按 rollsConsumed 快进，
         * 后续骰子与原引擎逐次一致；seed 为空时仅恢复局面，续局骰子另起新序列。
         */
        fun fromStateJson(text: String): LudoEngine {
            val s = json.decodeFromString<Snapshot>(text)
            require(s.progresses.size == PIECES_PER_SIDE * 2) { "快照棋子数不符" }
            val player = s.currentPlayer.singleOrNull()
            require(player == PLAYER || player == AI) { "快照轮次非法" }
            val rng = s.seed?.let { Random(it) } ?: Random()
            val e = LudoEngine(random = rng, snapshotSeed = s.seed)
            e.rollsConsumed = s.rollsConsumed
            if (s.seed != null) {
                repeat(s.rollsConsumed) { rng.nextInt(DICE_SIDES) }
            }
            for (i in 0..1) {
                for (j in 0 until PIECES_PER_SIDE) {
                    e.progresses[i][j] = s.progresses[i * PIECES_PER_SIDE + j]
                }
            }
            e.turn = player
            e.dice = s.currentDice
            e.consecutiveSixes = s.consecutiveSixes
            e.extraRollAwarded = s.extraRollAwarded
            e.winnerPlayer = when {
                (0 until PIECES_PER_SIDE).all { s.progresses[it] == FINISHED } -> PLAYER
                (0 until PIECES_PER_SIDE).all {
                    s.progresses[PIECES_PER_SIDE + it] == FINISHED
                } -> AI
                else -> null
            }
            return e
        }
    }

    @Serializable
    private data class Snapshot(
        val seed: Long?,
        val rollsConsumed: Int,
        val progresses: List<Int>,
        val currentPlayer: String,
        val currentDice: Int?,
        val consecutiveSixes: Int,
        val extraRollAwarded: Boolean,
    )

    private class UndoState(
        val progresses: Array<IntArray>,
        val turn: Char,
        val dice: Int?,
        val consecutiveSixes: Int,
        val extraRollAwarded: Boolean,
        val winnerPlayer: Char?,
    )

    private val rng = random
    private val progresses = Array(2) { IntArray(PIECES_PER_SIDE) { BASE } }
    private var turn = PLAYER
    private var dice: Int? = null
    private var rollsConsumed = 0
    private var consecutiveSixes = 0
    private var extraRollAwarded = false
    private var winnerPlayer: Char? = null
    private val undoStack = ArrayDeque<UndoState>()

    val currentPlayer: Char get() = turn
    val currentDice: Int? get() = dice
    val winner: Char? get() = winnerPlayer
    val isOver: Boolean get() = winnerPlayer != null

    /** 上一次 [play] 是否因 6/吃子/完成而赢得额外一掷（纯 UI 提示位）。 */
    val lastMoveEarnedExtraRoll: Boolean get() = extraRollAwarded

    /**
     * 回合开始掷骰。骰值未打出时返回缓存值（不消耗 RNG）；掷完若当前玩家无任何
     * 合法移动则自动过轮；连续第三个 6 直接移交回合。调用方在返回后应重查
     * [currentPlayer]，因为可能已被自动移交。
     */
    /** 掷骰次数（飞行棋的回合计数，统计用 #4）。 */
    val moveCount: Int get() = rollsConsumed

    fun roll(): Int {
        check(!isOver) { "对局已结束" }
        dice?.let { return it }
        val value = drawDice()
        if (value == SIX) {
            consecutiveSixes++
            if (consecutiveSixes >= MAX_CONSECUTIVE_SIXES) {
                switchTurn()
                return value
            }
        } else {
            consecutiveSixes = 0
        }
        dice = value
        if (movablePieces(turn).isEmpty()) {
            dice = null
            switchTurn()
        }
        return value
    }

    /** 当前玩家在 [currentDice] 下可动的棋子 id；非当前玩家、无骰或终局时为空。 */
    fun movablePieces(player: Char): List<Int> {
        val d = dice ?: return emptyList()
        val idx = index(player)
        if (isOver || player != turn || idx < 0) return emptyList()
        return (0 until PIECES_PER_SIDE).filter { canMove(progresses[idx][it], d) }
    }

    /** 打出一枚可动棋子；返回是否合法执行。吃子/完成/掷 6 都换来额外一掷，否则过轮。 */
    fun play(player: Char, pieceId: Int): Boolean {
        val d = dice ?: return false
        val idx = index(player)
        if (isOver || player != turn || idx < 0 || pieceId !in 0 until PIECES_PER_SIDE) return false
        val from = progresses[idx][pieceId]
        if (!canMove(from, d)) return false

        pushUndo()
        val target = if (from < 0) 0 else from + d
        val landed = if (target == HOME_GOAL) FINISHED else target
        progresses[idx][pieceId] = landed
        val captured = landed in 0..RING_LAST && captureAt(idx, landed)

        if ((0 until PIECES_PER_SIDE).all { progresses[idx][it] == FINISHED }) {
            winnerPlayer = player
            dice = null
            extraRollAwarded = false
            return true
        }
        val extra = d == SIX || captured || landed == FINISHED
        extraRollAwarded = extra
        dice = null
        if (!extra) switchTurn()
        return true
    }

    /** 棋子所在绝对环格；营地、home 列、已完成的棋子返回 null。 */
    fun absoluteCell(player: Char, id: Int): Int? {
        val idx = index(player)
        require(idx >= 0 && id in 0 until PIECES_PER_SIDE) { "非法玩家或棋子编号" }
        return absoluteCellOf(idx, progresses[idx][id])
    }

    fun pieceProgress(player: Char, id: Int): Int {
        val idx = index(player)
        require(idx >= 0 && id in 0 until PIECES_PER_SIDE) { "非法玩家或棋子编号" }
        return progresses[idx][id]
    }

    val canUndo: Boolean get() = undoStack.isNotEmpty()

    /** 回退最近一次成功的 [play]（含吃子复原与轮次/骰子还原）。 */
    fun undo(): Boolean {
        val s = undoStack.removeLastOrNull() ?: return false
        for (i in 0..1) s.progresses[i].copyInto(progresses[i])
        turn = s.turn
        dice = s.dice
        consecutiveSixes = s.consecutiveSixes
        extraRollAwarded = s.extraRollAwarded
        winnerPlayer = s.winnerPlayer
        return true
    }

    /**
     * AI 代打一手：需要时自行掷骰；若掷骰后回合已被自动移交则返回 false。
     * 选子优先级：吃子 > 完成 > 出营 > 推进最远；同级按进度降序、再取最小 id，
     * 全程不引入额外随机，因此同 seed 同局面必同决策。
     */
    fun aiMove(): Boolean {
        if (isOver || currentPlayer != AI) return false
        if (dice == null) {
            roll()
            if (currentPlayer != AI || dice == null) return false
        }
        val d = dice ?: return false
        val options = movablePieces(AI)
        if (options.isEmpty()) return false
        var best: Int? = null
        var bestRank = Int.MAX_VALUE
        var bestKey = Int.MAX_VALUE // -p（进度降序）
        for (id in options) {
            val p = progresses[1][id]
            val rank = when {
                wouldCaptureForAi(p, d) -> 0
                p in 0 until HOME_GOAL && p + d == HOME_GOAL -> 1
                p < 0 -> 2
                else -> 3
            }
            // #7 棋风：稳健型同级选"离终点最近"（p大），激进型选"推进幅度大/出营积极"
            val key = if (style == GomokuStyle.AGGRESSIVE) -p / 2 else -p
            if (rank < bestRank || (rank == bestRank && key < bestKey)) {
                bestRank = rank
                bestKey = key
                best = id
            }
        }
        best ?: return false
        return play(AI, best)
    }

    fun stateJson(): String = json.encodeToString(
        Snapshot(
            seed = snapshotSeed,
            rollsConsumed = rollsConsumed,
            progresses = progresses.flatMap { it.toList() },
            currentPlayer = turn.toString(),
            currentDice = dice,
            consecutiveSixes = consecutiveSixes,
            extraRollAwarded = extraRollAwarded,
        )
    )

    private fun drawDice(): Int {
        rollsConsumed++
        return rng.nextInt(DICE_SIDES) + 1
    }

    private fun index(player: Char): Int = when (player) {
        PLAYER -> 0
        AI -> 1
        else -> -1
    }

    private fun canMove(p: Int, d: Int): Boolean = when {
        p == FINISHED -> false
        p < 0 -> d == SIX
        else -> p + d <= HOME_GOAL
    }

    private fun absoluteCellOf(playerIdx: Int, progress: Int): Int? =
        if (progress in 0..RING_LAST) (playerIdx * HALF_RING + progress) % RING_SIZE else null

    private fun switchTurn() {
        turn = if (turn == PLAYER) AI else PLAYER
        consecutiveSixes = 0
    }

    /** 移动方落在 [landedProgress]（外环）后吃掉同格非安全区的全部对方棋子。 */
    private fun captureAt(moverIdx: Int, landedProgress: Int): Boolean {
        val cell = absoluteCellOf(moverIdx, landedProgress) ?: return false
        if (cell in SAFE_CELLS) return false
        val opp = 1 - moverIdx
        var hit = false
        for (j in 0 until PIECES_PER_SIDE) {
            val p = progresses[opp][j]
            if (p in 0..RING_LAST && absoluteCellOf(opp, p) == cell) {
                progresses[opp][j] = BASE
                hit = true
            }
        }
        return hit
    }

    private fun wouldCaptureForAi(from: Int, d: Int): Boolean {
        if (from < 0 || from + d > RING_LAST) return false
        val cell = absoluteCellOf(1, from + d) ?: return false
        if (cell in SAFE_CELLS) return false
        return (0 until PIECES_PER_SIDE).any {
            val p = progresses[0][it]
            p in 0..RING_LAST && absoluteCellOf(0, p) == cell
        }
    }

    private fun pushUndo() {
        undoStack.addLast(
            UndoState(
                progresses.map { it.copyOf() }.toTypedArray(),
                turn,
                dice,
                consecutiveSixes,
                extraRollAwarded,
                winnerPlayer,
            )
        )
    }
}
