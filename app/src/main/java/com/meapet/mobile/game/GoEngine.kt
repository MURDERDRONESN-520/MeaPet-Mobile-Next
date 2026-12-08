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

/**
 * 9 路围棋引擎：玩家执黑先行，AI（[aiMove]）执白。
 *
 * 已实现的规则：
 * - 交替落子，占点非法；
 * - 提子照标准顺序：落子后先摘除气尽的**敌方**块，再判定己方是否自杀（自杀非法）；
 * - 简单劫：禁止复刻「恰好早两手」的局面——为此只保留最近两个盘面哈希 `[H(n-1), H(n)]`，
 *   落子结果与 `H(n-1)` 同形即禁（一手转换的循环一律禁止，不只提一子那种劫）；
 * - 虚着由调用方主动走（[pass]，不自动触发），连续两手虚着终局。
 *
 * **死子局限（DEAD STONE LIMITATION）**：本引擎没有「终局死子移除 / 双活判定」阶段，
 * 数子时把盘上所有子都当活子。被围死但未提净的敌子会占住本该归己方的空点，
 * 终局数子因此可能偏离真实结果。按项目裁决，9 路休闲对局接受这一近似。
 *
 * 全程同步（无协程、无阻塞 IO）：[aiMove] 单次调用在 JVM 上远小于 50ms。
 *
 * @param size 边长，默认 9；非正方形/超界棋盘不由本引擎提供。
 */
class GoEngine(val size: Int = 9, var style: GomokuStyle = GomokuStyle.DEFENSIVE) {

    companion object {
        const val EMPTY = 0
        const val BLACK = 1
        const val WHITE = 2

        /** 贴目：白方终局得分里已含此值（[score] 的第二项）。 */
        const val KOMI = 5.5f

        private const val SIZE_DEFAULT = 9

        /** UI 顶栏一键循环用的路数档位（标准围棋规格）。引擎本身仍支持 2..19。 */
        val BOARD_SIZES = intArrayOf(9, 13, 19)

        /** 把任意值收敛到支持的档位；非法值回落到 [SIZE_DEFAULT]。 */
        fun normalizeBoardSize(size: Int): Int = if (size in BOARD_SIZES) size else SIZE_DEFAULT

        /** 顶栏点击：从 [current] 切到下一档，末档回卷到首档。 */
        fun nextBoardSize(current: Int): Int {
            val index = BOARD_SIZES.indexOf(normalizeBoardSize(current))
            return BOARD_SIZES[(index + 1) % BOARD_SIZES.size]
        }

        private val jsonFormat = Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
        }

        /**
         * 还原 [stateJson] 产生的快照。
         *
         * `lastTwoHashes` 缺省或长度不为 2 时，用盘面重算（此时劫的历史从零开始）；
         * 长度够则采用 `[H(n-1), H(n)]` 的第一项，**第二项一律用盘面重算值替换**——
         * 手写的「局面 + 哈希」对不上时，若照抄外部哈希就会凭空造出一个假劫材，
         * 让本可落的提子被拒。劫的历史只由真实落子/虚着推进。
         */
        fun fromStateJson(text: String): GoEngine {
            val snapshot = jsonFormat.decodeFromString(GoState.serializer(), text)
            val engine = GoEngine(snapshot.size)
            engine.loadFrom(snapshot)
            return engine
        }
    }

    init {
        require(size in 2..19) { "棋盘边长须在 2..19，收到 $size" }
    }

    private val total: Int get() = size * size

    private val adjacency: Array<IntArray> = Array(total) { i ->
        val r = i / size
        val c = i % size
        val list = ArrayList<Int>(4)
        if (r > 0) list.add(i - size)
        if (r < size - 1) list.add(i + size)
        if (c > 0) list.add(i - 1)
        if (c < size - 1) list.add(i + 1)
        list.toIntArray()
    }

    /** 切比雪夫距离 ≤2 的邻域，AI 第 3 档（贴近最近敌子）用。 */
    private val vicinity: Array<IntArray> = Array(total) { i ->
        val r = i / size
        val c = i % size
        val list = ArrayList<Int>(24)
        for (dr in -2..2) {
            val nr = r + dr
            if (nr < 0 || nr >= size) continue
            for (dc in -2..2) {
                if (dr == 0 && dc == 0) continue
                val nc = c + dc
                if (nc < 0 || nc >= size) continue
                list.add(nr * size + nc)
            }
        }
        list.toIntArray()
    }

    private var current: GoPlyState = run {
        val empty = IntArray(size * size)
        val h = hashOf(empty)
        GoPlyState(size, empty.toList(), BLACK, listOf(h, h), 0, 0, -1, -1)
    }

    /** 每手（含虚着）都压一份**着手前**的完整状态，所以 [undo] 直接弹栈还原；9×9 一手 81 格，代价可忽略。 */
    private val history = ArrayList<GoPlyState>()

    /** 轮到谁落子：[BLACK] / [WHITE]。 */
    val currentPlayer: Int get() = current.turn

    /** 连续两手虚着即终局；本引擎不会自动判定「无处可下」而收盘。 */
    val isOver: Boolean get() = current.passes >= 2

    /** 终局胜者 `B` / `W`；未终局为 null。贴目 5.5 使平局不可能出现。 */
    val winner: Char?
        get() {
            if (!isOver) return null
            val (black, white) = score()
            return when {
                black > white -> 'B'
                white > black -> 'W'
                else -> null
            }
        }

    /** 越界返回 [EMPTY]，便于 UI 直接取色而不必先判界。 */
    fun cell(row: Int, col: Int): Int =
        if (row !in 0 until size || col !in 0 until size) EMPTY else current.cells[row * size + col]

    /**
     * 玩家（黑）或 AI（白）在 `[row, col]` 落子。
     *
     * @return 落子成功为 true；终局后、越界、占点、自杀、同形（劫）均返回 false 且不改动态势。
     */
    fun play(row: Int, col: Int): Boolean {
        if (isOver || row !in 0 until size || col !in 0 until size) return false
        val idx = row * size + col
        val evaluated = evaluateMove(cellsArray(), idx, current.turn) ?: return false
        val nextHash = hashOf(evaluated.cells)
        if (nextHash == twoPliesAgoHash()) return false
        pushHistory()
        current = current.copy(
            cells = evaluated.cells.toList(),
            turn = 3 - current.turn,
            lastTwoHashes = listOf(current.lastTwoHashes[1], nextHash),
            passes = 0,
            moveCount = current.moveCount + 1,
            lastMoveRow = row,
            lastMoveCol = col,
        )
        return true
    }

    /**
     * 虚着：手数照增、盘面不变，故连续两手的劫材值会相同（这正是终局后不能再提劫的原因）。
     * 「只剩单点真眼」不会自动触发虚着——是否认输/收盘由调用方决定（见类 KDoc 的死子局限）。
     */
    fun pass() {
        if (isOver) return
        pushHistory()
        current = current.copy(
            turn = 3 - current.turn,
            lastTwoHashes = listOf(current.lastTwoHashes[1], current.lastTwoHashes[1]),
            passes = current.passes + 1,
            moveCount = current.moveCount + 1,
            lastMoveRow = -1,
            lastMoveCol = -1,
        )
    }

    /**
     * 数子（Chinese/area）：盘上己方子数 + 只与己方块相邻的空交叉点。
     * 同时被双方子相邻的空域是公共气/双活，归为中性、两边都不算；无任何子相邻的空域同理。
     *
     * @return `black to white`，白方那项含 [KOMI]。终局与中盘形势判断同口径。
     */
    fun score(): Pair<Float, Float> {
        val board = cellsArray()
        var black = 0
        var white = 0
        for (v in board) {
            if (v == BLACK) black++ else if (v == WHITE) white++
        }
        var blackTerritory = 0
        var whiteTerritory = 0
        val seen = BooleanArray(total)
        for (i in 0 until total) {
            if (board[i] != EMPTY || seen[i]) continue
            val region = ArrayList<Int>()
            var colors = 0
            var front = 0
            seen[i] = true
            while (front < region.size + 1 && front <= region.size) {
                // 队列即 region 本身：front 之前是已展开的下标，新邻居追加在尾部
                break
            }
            val queue = ArrayList<Int>()
            queue.add(i)
            while (queue.isNotEmpty()) {
                val idx = queue.removeAt(0)
                region.add(idx)
                for (nb in adjacency[idx]) {
                    when (board[nb]) {
                        EMPTY -> if (!seen[nb]) {
                            seen[nb] = true
                            queue.add(nb)
                        }
                        BLACK -> colors = colors or BLACK
                        else -> colors = colors or WHITE
                    }
                }
            }
            when (colors) {
                BLACK -> blackTerritory += region.size
                WHITE -> whiteTerritory += region.size
            }
        }
        return Pair(
            (black + blackTerritory).toFloat(),
            (white + whiteTerritory).toFloat() + KOMI,
        )
    }

    val canUndo: Boolean get() = history.isNotEmpty()

    /** 已落子数（统计用，#4）。 */
    val moveCount: Int get() = current.moveCount

    /** 回退一手（含虚着），提掉的子一并回来；初盘无可退返回 false。 */
    fun undo(): Boolean {
        if (history.isEmpty()) return false
        current = history.removeAt(history.size - 1)
        return true
    }

    /**
     * AI 执白应一手。
     *
     * @return true = 已落子；false = 没有可落的子而虚着，或此刻并非白方行棋（调用方误序，不代黑方落子），或已终局。
     */
    fun aiMove(): Boolean {
        if (isOver || current.turn != WHITE) return false
        val idx = chooseAiMove()
        if (idx < 0) {
            pass()
            return false
        }
        return play(idx / size, idx % size)
    }

    /** 序列化完整对局状态（含劫的历史与悔棋栈），[fromStateJson] 可逐字段还原。 */
    fun stateJson(): String = jsonFormat.encodeToString(
        GoState.serializer(),
        GoState(
            size = current.size,
            cells = current.cells,
            turn = current.turn,
            lastTwoHashes = current.lastTwoHashes,
            passes = current.passes,
            moveCount = current.moveCount,
            lastMoveRow = current.lastMoveRow,
            lastMoveCol = current.lastMoveCol,
            history = history.toList(),
        ),
    )

    // ── 内部：状态搬运 ──

    @Serializable
    private data class GoPlyState(
        val size: Int,
        val cells: List<Int>,
        val turn: Int,
        val lastTwoHashes: List<Long>,
        val passes: Int,
        val moveCount: Int,
        val lastMoveRow: Int,
        val lastMoveCol: Int,
    )

    @Serializable
    private data class GoState(
        val size: Int,
        val cells: List<Int>,
        val turn: Int,
        val lastTwoHashes: List<Long>,
        val passes: Int,
        val moveCount: Int,
        val lastMoveRow: Int,
        val lastMoveCol: Int,
        val history: List<GoPlyState>,
    )

    private fun cellsArray(): IntArray = IntArray(total) { current.cells[it] }

    private fun pushHistory() {
        history.add(current)
    }

    private fun twoPliesAgoHash(): Long = current.lastTwoHashes[0]

    private fun loadFrom(snapshot: GoState) {
        require(snapshot.size == size) { "快照棋盘边长 ${snapshot.size} 与引擎 $size 不符" }
        require(snapshot.cells.size == total) { "快照格数 ${snapshot.cells.size} 与 ${total} 不符" }
        require(snapshot.turn == BLACK || snapshot.turn == WHITE) { "快照行棋方非法：${snapshot.turn}" }
        val board = IntArray(total) { idx ->
            when (val v = snapshot.cells[idx]) {
                EMPTY, BLACK, WHITE -> v
                else -> throw IllegalArgumentException("快照格值非法：$v")
            }
        }
        val currentHash = hashOf(board)
        val twoAgo = if (snapshot.lastTwoHashes.size == 2) snapshot.lastTwoHashes[0] else currentHash
        history.clear()
        history.addAll(snapshot.history)
        current = GoPlyState(
            size = size,
            cells = board.toList(),
            turn = snapshot.turn,
            lastTwoHashes = listOf(twoAgo, currentHash),
            passes = snapshot.passes,
            moveCount = snapshot.moveCount,
            lastMoveRow = snapshot.lastMoveRow,
            lastMoveCol = snapshot.lastMoveCol,
        )
    }

    // ── 内部：规则计算 ──

    private class Evaluated(
        val cells: IntArray,
        val captured: Int,
        val ownLibertyCount: Int,
        val maxEnemyGroup: Int,
    )

    private class StoneGroup(
        val stones: MutableList<Int> = ArrayList(),
        val liberties: MutableSet<Int> = HashSet(),
    ) {
        fun addStone(idx: Int) {
            stones.add(idx)
        }

        fun addLiberty(idx: Int) {
            liberties.add(idx)
        }

        fun removeLiberty(idx: Int) {
            liberties.remove(idx)
        }
    }

    /**
     * 盘面哈希：FNV-1a 风格的定长混合，只依赖格值序列，故跨进程/跨版本稳定。
     * 劫的判定只需要「两手前」那一个值，所以历史里留两个就够。
     */
    private fun hashOf(board: IntArray): Long {
        var h: ULong = 14695981039346656037uL
        h = (h xor size.toULong()) * 1099511628211uL
        for (v in board) {
            h = (h xor v.toULong()) * 1099511628211uL
        }
        return h.toLong()
    }

    private fun findGroup(board: IntArray, start: Int, seen: BooleanArray): StoneGroup {
        val color = board[start]
        val group = StoneGroup()
        val stack = ArrayDeque<Int>()
        stack.addLast(start)
        seen[start] = true
        while (stack.isNotEmpty()) {
            val idx = stack.removeLast()
            group.addStone(idx)
            for (nb in adjacency[idx]) {
                when (board[nb]) {
                    EMPTY -> group.addLiberty(nb)
                    color -> if (!seen[nb]) {
                        seen[nb] = true
                        stack.addLast(nb)
                    }
                }
            }
        }
        return group
    }

    private fun groupsOf(board: IntArray, color: Int): List<StoneGroup> {
        val seen = BooleanArray(total)
        val out = ArrayList<StoneGroup>()
        for (i in 0 until total) {
            if (board[i] == color && !seen[i]) out.add(findGroup(board, i, seen))
        }
        return out
    }

    /**
     * 试下：返回落子并提子后的盘面；占点或自杀返回 null（劫要额外比哈希，故不在这里判）。
     */
    private fun evaluateMove(board: IntArray, idx: Int, color: Int): Evaluated? {
        if (board[idx] != EMPTY) return null
        val next = board.copyOf()
        next[idx] = color
        val opp = 3 - color
        val seen = BooleanArray(total)
        var captured = 0
        var maxEnemyGroup = 0
        for (nb in adjacency[idx]) {
            if (next[nb] == opp && !seen[nb]) {
                val group = findGroup(next, nb, seen)
                maxEnemyGroup = maxOf(maxEnemyGroup, group.stones.size)
                if (group.liberties.isEmpty()) {
                    for (s in group.stones) {
                        next[s] = EMPTY
                        captured++
                    }
                }
            }
        }
        val ownSeen = BooleanArray(total)
        val own = findGroup(next, idx, ownSeen)
        if (own.liberties.isEmpty()) return null
        return Evaluated(next, captured, own.liberties.size, maxEnemyGroup)
    }

    /**
     * 己方刚落下的这颗子，其块气尽且这一手没提掉任何子，也没把任何敌块打成气尽——
     * 即填进自己围住的空点（单点真眼）。[next] 必须已含这手新子。
     *
     * 判定用「原盘面」的相邻敌块：原盘面上它们若有气，那口气只可能是正在填的这个空点，
     * 落子后它们才气尽；若原盘面上就没气，那局面本不合法，提子会先把它们摘掉（captured > 0）。
     */
    private fun fillsOwnEye(board: IntArray, idx: Int, color: Int, captured: Int, ownLibertyCount: Int): Boolean {
        if (captured != 0 || ownLibertyCount != 0) return false
        val opp = 3 - color
        val seen = BooleanArray(total)
        for (nb in adjacency[idx]) {
            if (board[nb] == opp) {
                if (findGroup(board, nb, seen).liberties.isEmpty()) return false
            }
        }
        return true
    }

    /**
     * 空点是否被己方子围成的单点眼（越界视作无缺陷，角上两个邻子皆己方即成眼）。
     * 只用于 AI 兜底档的「别把自家眼填上」。
     */
    private fun fillsSinglePointEye(board: IntArray, idx: Int, color: Int): Boolean {
        val nbs = adjacency[idx]
        for (nb in nbs) {
            if (board[nb] != color) return false
        }
        return true
    }

    // ── 内部：AI ──

    /**
     * 五档优先级，同级按行主序取第一个：
     * 1. 提掉最大的敌块；2. 救己方气尽块（连/长）；3. 贴最近敌子（气多优先、不走自杀）；
     * 4. 行主序第一个合法且不填自家单点眼的着点；5. 全无 → 返回 -1 表示该虚着。
     */
    private fun chooseAiMove(): Int {
        val board = cellsArray()
        val candidates = ArrayList<Pair<Int, Evaluated>>()
        for (i in 0 until total) {
            if (board[i] != EMPTY) continue
            val ev = evaluateMove(board, i, WHITE) ?: continue
            if (hashOf(ev.cells) == twoPliesAgoHash()) continue
            candidates.add(i to ev)
        }
        return chooseCandidate(board, candidates)
    }

    private fun chooseCandidate(board: IntArray, candidates: List<Pair<Int, Evaluated>>): Int {
        if (candidates.isEmpty()) return -1

        var best = -1
        var bestCaptured = 0
        for ((idx, ev) in candidates) {
            if (ev.captured > bestCaptured) {
                bestCaptured = ev.captured
                best = idx
            }
        }
        if (best >= 0) return best

        // #7 棋风：激进型跳过"救援保己"档，直接贴敌扩张；稳健型保留（贴合 Mea 冷静性格）
        if (style == GomokuStyle.AGGRESSIVE) {
            if (current.lastMoveRow in 0 until size && current.lastMoveCol in 0 until size) {
                val enemyIdx = current.lastMoveRow * size + current.lastMoveCol
                var ap = -1
                var al = 1
                for (idx in vicinity[enemyIdx]) {
                    val pair = candidates.firstOrNull { it.first == idx } ?: continue
                    if (pair.second.ownLibertyCount > al) { al = pair.second.ownLibertyCount; ap = idx }
                }
                if (ap >= 0) return ap
            }
        }

        val rescueLiberties = HashMap<Int, Int>()
        for (group in groupsOf(board, WHITE)) {
            if (group.liberties.size != 1) continue
            val liberty = group.liberties.first()
            val ev = candidates.firstOrNull { it.first == liberty }?.second ?: continue
            val capturesEnemyGroup = group.stones.any { stone ->
                adjacency[stone].any { nb -> board[nb] == BLACK } &&
                    groupsOf(board, BLACK).any { it.liberties.size == 1 && it.liberties.contains(liberty) }
            }
            if (ev.captured > 0 || ev.ownLibertyCount >= 2 || capturesEnemyGroup) {
                rescueLiberties[liberty] = maxOf(rescueLiberties[liberty] ?: 0, ev.ownLibertyCount)
            }
        }
        best = -1
        var bestLiberties = 1
        for ((idx, ev) in candidates) {
            val target = rescueLiberties[idx] ?: continue
            val effective = if (ev.maxEnemyGroup > 0) ev.ownLibertyCount + ev.maxEnemyGroup else ev.ownLibertyCount
            if (effective > bestLiberties) {
                bestLiberties = effective
                best = idx
            }
        }
        if (best >= 0) return best

        if (current.lastMoveRow in 0 until size && current.lastMoveCol in 0 until size) {
            val enemyIdx = current.lastMoveRow * size + current.lastMoveCol
            best = -1
            bestLiberties = 1
            for (idx in vicinity[enemyIdx]) {
                val pair = candidates.firstOrNull { it.first == idx } ?: continue
                if (pair.second.ownLibertyCount > bestLiberties) {
                    bestLiberties = pair.second.ownLibertyCount
                    best = idx
                }
            }
            if (best >= 0) return best
        }

        for ((idx, ev) in candidates) {
            if (!fillsOwnEye(board, idx, WHITE, ev.captured, ev.ownLibertyCount) &&
                !fillsSinglePointEye(board, idx, WHITE)
            ) {
                return idx
            }
        }
        return -1
    }

    /** 候选列表按行主序给出，所以同分先落靠前的那个点——AI 因此完全确定。 */
}
