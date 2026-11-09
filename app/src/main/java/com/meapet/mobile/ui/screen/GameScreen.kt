package com.meapet.mobile.ui.screen

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*

import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.meapet.mobile.game.GameHost
import com.meapet.mobile.game.GameType
import com.meapet.mobile.game.GomokuEngine
import com.meapet.mobile.game.GoEngine
import com.meapet.mobile.game.LudoEngine
import com.meapet.mobile.game.XiangqiEngine
import kotlin.math.roundToInt

/**
 * 全屏对局页：头部状态行 + 棋盘/棋面 + 动作钮（悔棋/认输或虚着/再来一局）。
 *
 * 引擎在 [GameHost] 里可变，本页靠上层传入的 tick 定向重组——
 * 不把棋盘复制进 StateFlow（那会造出第二个真值，第二个真值的口径教训已看过）。
 * 玩家落子先动引擎再 [onPlayerMoved]，上层 AI 应手后再涨 tick；
 * 本地 RState uiTick 让玩家自己的动作即时可见（不等 AI 迟到）。
 */
@Composable
fun GameScreen(
    host: GameHost,
    tick: Int,
    onClose: () -> Unit,
    onPlayerMoved: () -> Unit,
    onUndo: () -> Unit,
    onResign: () -> Unit,
    onNewGame: () -> Unit,
) {
    BackHandler { onClose() }
    Surface(
        modifier = Modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.surface,
    ) {
        Column(Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(host.type.label, style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.weight(1f))
                Text(
                    text = when {
                        host.resultText() != null -> host.resultText()!!
                        host.playerTurn() -> if (host.type == GameType.LUDO) "轮到你——打骰" else "轮到你"
                        else -> "Mea 思考中…"
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (host.resultText() != null) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.width(12.dp))
                TextButton(onClick = onClose) { Text("退出") }
            }
            Spacer(Modifier.height(8.dp))
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                when (host.type) {
                    GameType.GOMOKU -> GomokuBoard(host, tick, onPlayerMoved)
                    GameType.GO -> GoBoard(host, tick, onPlayerMoved)
                    GameType.LUDO -> LudoBoard(host, tick, onPlayerMoved)
                    GameType.XIANGQI -> XiangqiBoard(host, tick, onPlayerMoved)
                    GameType.CHESS -> ChessBoard(host, tick, onPlayerMoved)
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.Center,
            ) {
                TextButton(onClick = onUndo, enabled = !host.isOver()) { Text("悔棋") }
                Spacer(Modifier.width(8.dp))
                TextButton(
                    onClick = onResign, enabled = !host.isOver(),
                ) { Text(if (host.type == GameType.GO) "虚着" else "认输") }
                Spacer(Modifier.width(8.dp))
                TextButton(onClick = onNewGame) { Text("再来一局") }
            }
        }
    }
}

/**
 * 玩家自己的动作造成的本地刷新 tick（AI 应手涨外层 tick 前，先即时可见自己的落子）。
 * 外层 tick 涨则本地清零，让 gesture key 重新稳定跟随“最新的一手”。
 */
@Composable
private fun rememberGameTick(tick: Int): MutableState<Int> {
    val uiTick = remember { mutableStateOf(0) }
    LaunchedEffect(tick) { uiTick.value = 0 }
    return uiTick
}

/**
 * 画布型棋盘（五子/围棋）在 draw 阶段读 [MutableState]（如 uiTick）才保证随落子重绘；
 * 手势 pointerInput 恒用 Unit key，闭包读最新状态即可，重启手势反而吞点击。
 */

/** 15×15 五子棋：Canvas 画线与子，点按吸附最近交叉点；非玩家轮/终局不吃点击。 */
@Composable
private fun GomokuBoard(host: GameHost, tick: Int, onPlayerMoved: () -> Unit) {
    val engine = host.gomoku()
    val uiTick = rememberGameTick(tick)
    val line = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
    val boardBg = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f)
    Box(
        modifier = Modifier
            .aspectRatio(1f)
            .fillMaxWidth()
            .background(boardBg, RoundedCornerShape(12.dp))
            .pointerInput(Unit) {
                detectTapGestures { pos ->
                    if (!host.playerTurn()) return@detectTapGestures
                    val n = GomokuEngine.SIZE
                    val margin = size.width / (n + 1)
                    val cell = (size.width - 2 * margin) / (n - 1)
                    val col = ((pos.x - margin) / cell + 0.5f).roundToInt().coerceIn(0, n - 1)
                    val row = ((pos.y - margin) / cell + 0.5f).roundToInt().coerceIn(0, n - 1)
                    if (engine.play(row, col)) {
                        uiTick.value++
                        onPlayerMoved()
                    }
                }
            },
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val revision = uiTick.value
            val n = GomokuEngine.SIZE
            val margin = size.width / (n + 1)
            val cell = (size.width - 2 * margin) / (n - 1)
            for (i in 0 until n) {
                val p = margin + i * cell
                drawLine(line, Offset(margin, p), Offset(size.width - margin, p), strokeWidth = 1.dp.toPx())
                drawLine(line, Offset(p, margin), Offset(p, size.height - margin), strokeWidth = 1.dp.toPx())
            }
            val stone = cell * 0.44f
            for (r in 0 until n) for (c in 0 until n) {
                when (engine.cell(r, c)) {
                    GomokuEngine.BLACK -> drawCircle(
                        Color(0xDD000000), stone, Offset(margin + c * cell, margin + r * cell)
                    )
                    GomokuEngine.WHITE -> {
                        drawCircle(Color(0xFAFFFFFF), stone, Offset(margin + c * cell, margin + r * cell))
                        drawCircle(
                            line, stone, Offset(margin + c * cell, margin + r * cell),
                            style = Stroke(1.dp.toPx())
                        )
                    }
                }
            }
        }
    }
}

/** 9×9 围棋：交叉点落子；虚着=动作区按钮（认输位换成虚着）；双虚着终局显示数子分。 */
@Composable
private fun GoBoard(host: GameHost, tick: Int, onPlayerMoved: () -> Unit) {
    val engine = host.go()
    val uiTick = rememberGameTick(tick)
    val n = engine.size
    val line = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f)
    val boardBg = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f)

    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            modifier = Modifier
                .aspectRatio(1f)
                .fillMaxWidth()
                .background(boardBg, RoundedCornerShape(12.dp))
                .pointerInput(Unit) {
                    detectTapGestures { pos ->
                        if (!host.playerTurn()) return@detectTapGestures
                        val margin = size.width / (n + 1)
                        val cell = (size.width - 2 * margin) / (n - 1)
                        val col = ((pos.x - margin) / cell + 0.5f).roundToInt().coerceIn(0, n - 1)
                        val row = ((pos.y - margin) / cell + 0.5f).roundToInt().coerceIn(0, n - 1)
                        if (engine.play(row, col)) {
                            uiTick.value++
                            onPlayerMoved()
                        }
                    }
                },
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val revision = uiTick.value
                val margin = size.width / (n + 1)
                val cell = (size.width - 2 * margin) / (n - 1)
                for (i in 0 until n) {
                    val p = margin + i * cell
                    drawLine(line, Offset(margin, p), Offset(size.width - margin, p), strokeWidth = 1.dp.toPx())
                    drawLine(line, Offset(p, margin), Offset(p, size.height - margin), strokeWidth = 1.dp.toPx())
                }
                val stone = cell * 0.46f
                for (r in 0 until n) for (c in 0 until n) {
                    when (engine.cell(r, c)) {
                        GoEngine.BLACK -> drawCircle(
                            Color(0xDD000000), stone, Offset(margin + c * cell, margin + r * cell)
                        )
                        GoEngine.WHITE -> {
                            drawCircle(Color(0xFAFFFFFF), stone, Offset(margin + c * cell, margin + r * cell))
                            drawCircle(
                                line, stone, Offset(margin + c * cell, margin + r * cell),
                                style = Stroke(1.dp.toPx())
                            )
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        Text(
            text = if (engine.isOver) {
                val (b, w) = engine.score()
                "终局。数子：黑 %.1f — 白 %.1f（含贴目 5.5）".format(b, w)
            } else {
                "你执黑先行。点击交叉点落子；Mea 执白。"
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/**
 * 飞行棋：14×14 方格环（成熟布局）——外圈整圈正好 52 格（四角共享、不再圆点相叠），
 * 环内四角 2×2 营地，中列 5 段行道直通中心终点巢；点可动棋子走子，下方掷骰钮。
 *
 * 几何 ↔ 引擎的唯一换算在此：abs = (起点Idx*26 + progress) % 52；
 * 蓝起点 abs0=(0,7)、黄起点 abs26=(13,6)（点对称）；绘制与 tap 命中共用 pieceCenter。
 */
@Composable
private fun LudoBoard(host: GameHost, tick: Int, onPlayerMoved: () -> Unit) {
    val engine = host.ludo()
    val uiTick = rememberGameTick(tick)
    val gestureTick = tick + uiTick.value
    val playerColor = Color(0xFF2196F3)
    val aiColor = Color(0xFFFBC02D)
    val trackFill = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f)
    val trackLine = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
    val targetFill = MaterialTheme.colorScheme.primary.copy(alpha = 0.25f)
    // 最近一次掷骰的显式回执：roll 无可动时引擎静默过轮，不说就「像没反应」。
    var rollNote by remember { mutableStateOf("") }

    /** 环格 abs → 格中心。14×14 外圈整圈 = 52 格，顺时针：顶 7 + 右 13 + 底 13 + 左 12 + 顶 7。 */
    fun ringCenter(abs: Int, boardPx: Float): Offset {
        val cell = boardPx / 14f
        val a = ((abs % LudoEngine.RING_SIZE) + LudoEngine.RING_SIZE) % LudoEngine.RING_SIZE
        val col: Int
        val row: Int
        when {
            a <= 6 -> { row = 0; col = 7 + a }
            a <= 19 -> { col = 13; row = a - 6 }
            a <= 32 -> { row = 13; col = 32 - a }
            a <= 44 -> { col = 0; row = 45 - a }
            else -> { row = 0; col = a - 45 }
        }
        return Offset((col + 0.5f) * cell, (row + 0.5f) * cell)
    }

    /** 棋子逻辑中心（营地/环/行道/终点全含）；draw 与 tap 命中共用此式，不再各算一套。 */
    fun pieceCenter(playerIdx: Int, id: Int, boardPx: Float): Offset? {
        val cell = boardPx / 14f
        fun gc(col: Int, row: Int) = Offset((col + 0.5f) * cell, (row + 0.5f) * cell)
        val progress = engine.pieceProgress(if (playerIdx == 0) LudoEngine.PLAYER else LudoEngine.AI, id)
        return when {
            progress == LudoEngine.FINISHED -> {
                // 终点巢：蓝左半 col6、黄右半 col7，每格并排两枚缩小画
                val c = gc(if (playerIdx == 0) 6 else 7, 6 + id / 2)
                Offset(c.x + (if (id % 2 == 0) -0.18f else 0.18f) * cell, c.y)
            }
            progress < 0 -> {
                // 营地 2×2：蓝 (1..2,1..2)、黄 (11..12,11..12)，都在环内四角
                val base = if (playerIdx == 0) 1 else 11
                gc(base + id % 2, base + id / 2)
            }
            progress > LudoEngine.RING_LAST -> {
                // 行道 H1..H5：蓝 col6 行 1..5 自上而下；黄 col7 行 12..8 自下而上（H6 瞬时完成不画）
                val step = progress - LudoEngine.RING_LAST
                if (playerIdx == 0) gc(6, step) else gc(7, 13 - step)
            }
            else -> ringCenter(playerIdx * LudoEngine.HALF_RING + progress, boardPx)
        }
    }

    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            text = if (engine.isOver) "对局结束"
            else when {
                engine.currentPlayer == LudoEngine.PLAYER && engine.currentDice == null -> "打骰子（下方按钮）"
                engine.currentPlayer == LudoEngine.PLAYER -> "骰了 ${engine.currentDice}——点一枚蓝色的棋子"
                else -> "Mea 打骰走子…"
            },
            style = MaterialTheme.typography.bodyMedium,
        )
        Spacer(Modifier.height(8.dp))
        val movable = remember(gestureTick) { engine.movablePieces(LudoEngine.PLAYER).toSet() }

        Canvas(
            modifier = Modifier
                .aspectRatio(1f)
                .fillMaxWidth()
                .pointerInput(Unit) {
                    detectTapGestures { pos ->
                        if (!host.playerTurn()) return@detectTapGestures
                        if (engine.currentDice == null) return@detectTapGestures
                        val boardPx = size.width.toFloat()
                        val hit = (boardPx / 14f) * 0.5f
                        val movableNow = engine.movablePieces(LudoEngine.PLAYER).toSet()
                        for (id in 0 until LudoEngine.PIECES_PER_SIDE) {
                            if (id !in movableNow) continue
                            val center = pieceCenter(0, id, boardPx) ?: continue
                            val dx = pos.x - center.x
                            val dy = pos.y - center.y
                            if (dx * dx + dy * dy <= hit * hit) {
                                if (engine.play(LudoEngine.PLAYER, id)) {
                                    uiTick.value++
                                    rollNote = ""
                                    if (!engine.lastMoveEarnedExtraRoll) onPlayerMoved()
                                    return@detectTapGestures
                                }
                            }
                        }
                    }
                },
        ) {
            @Suppress("UNUSED_EXPRESSION") uiTick.value
            val cell = size.width / 14f
            val pad = 1.5.dp.toPx()
            val box = Size(cell - pad * 2, cell - pad * 2)
            val corner = CornerRadius(3.dp.toPx())
            fun gTopLeft(col: Int, row: Int) = Offset(col * cell + pad, row * cell + pad)
            fun drawCell(col: Int, row: Int, fill: Color) {
                val tl = gTopLeft(col, row)
                drawRoundRect(fill, tl, box, corner)
                drawRoundRect(trackLine, tl, box, corner, style = Stroke(1.dp.toPx()))
            }

            // 环：外圈 52 方格。旧圆环点半径 0.045w vs 相邻间距 0.048w 必然相叠——方格布局根治。
            for (abs in 0 until LudoEngine.RING_SIZE) {
                val fill = when (abs) {
                    0 -> playerColor.copy(alpha = 0.35f)
                    LudoEngine.HALF_RING -> aiColor.copy(alpha = 0.35f)
                    else -> trackFill
                }
                val c = ringCenter(abs, size.width)
                val tl = Offset(c.x - cell / 2 + pad, c.y - cell / 2 + pad)
                drawRoundRect(fill, tl, box, corner)
                drawRoundRect(trackLine, tl, box, corner, style = Stroke(1.dp.toPx()))
                if (abs in LudoEngine.SAFE_CELLS) {
                    drawRoundRect(
                        trackLine,
                        Offset(c.x - cell * 0.18f, c.y - cell * 0.18f),
                        Size(cell * 0.36f, cell * 0.36f),
                        CornerRadius(2.dp.toPx()),
                        style = Stroke(1.dp.toPx()),
                    )
                }
            }
            // 行道：蓝 col6 行1..5、黄 col7 行12..8（H6 即抵达即完成，不画格）
            for (step in 1..5) {
                drawCell(6, step, playerColor.copy(alpha = 0.35f))
                drawCell(7, 13 - step, aiColor.copy(alpha = 0.35f))
            }
            // 中心终点巢（2×2）
            drawRoundRect(
                targetFill,
                gTopLeft(6, 6),
                Size(2 * cell - pad * 2, 2 * cell - pad * 2),
                CornerRadius(4.dp.toPx()),
            )
            drawRoundRect(
                trackLine,
                gTopLeft(6, 6),
                Size(2 * cell - pad * 2, 2 * cell - pad * 2),
                CornerRadius(4.dp.toPx()),
                style = Stroke(1.dp.toPx()),
            )
            // 营地：环内四角 2×2 底板
            drawRoundRect(
                playerColor.copy(alpha = 0.12f),
                gTopLeft(1, 1),
                Size(2 * cell - pad * 2, 2 * cell - pad * 2),
                CornerRadius(4.dp.toPx()),
            )
            drawRoundRect(
                aiColor.copy(alpha = 0.12f),
                gTopLeft(11, 11),
                Size(2 * cell - pad * 2, 2 * cell - pad * 2),
                CornerRadius(4.dp.toPx()),
            )
            // 棋子（营地/环/行道/终点统一走 pieceCenter），可动的加白描边
            val stroke = Stroke(2.dp.toPx(), cap = androidx.compose.ui.graphics.StrokeCap.Round)
            for (side in 0..1) {
                val playerChar = if (side == 0) LudoEngine.PLAYER else LudoEngine.AI
                val baseColor = if (side == 0) playerColor else aiColor
                for (i in 0 until LudoEngine.PIECES_PER_SIDE) {
                    val progress = engine.pieceProgress(playerChar, i)
                    val pos = pieceCenter(side, i, size.width) ?: continue
                    val r = if (progress == LudoEngine.FINISHED) cell * 0.15f else cell * 0.30f
                    drawCircle(baseColor, r, pos)
                    if (side == 0 && i in movable && engine.currentDice != null) {
                        drawCircle(Color.White, r, pos, style = stroke)
                    }
                }
            }
        }

        Spacer(Modifier.height(4.dp))
        Text(
            text = if (engine.isOver) {
                when (host.resultText()) { null -> "对局结束"; else -> host.resultText()!! }
            } else {
                rollNote.ifEmpty { "点可动的蓝棋走子；掷 6/吃子/到站再来一掷。" }
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )

        Spacer(Modifier.height(8.dp))
        if (host.playerTurn()) {
            GestureHostButton(engine, uiTick, onPlayerMoved) { dice, passed ->
                rollNote = if (passed) {
                    "掷了 $dice——无法走子，自动过轮"
                } else {
                    "掷了 $dice——点一枚蓝棋走子"
                }
            }
        }
    }
}

@Composable
private fun GestureHostButton(
    engine: com.meapet.mobile.game.LudoEngine,
    uiTick: MutableState<Int>,
    onPlayerMoved: () -> Unit,
    onRolled: (Int, Boolean) -> Unit,
) {
    TextButton(onClick = {
        val dice = engine.roll()
        uiTick.value++
        val passed = engine.currentPlayer != LudoEngine.PLAYER
        onRolled(dice, passed)
        if (passed) onPlayerMoved()
    }) { Text("掷骰子 🎲") }
}

/** 9×10 中国象棋：点选红子高亮落点，再点目标格走子；rank 0 为黑方底线（布局在屏幕上方）。 */
@Composable
private fun XiangqiBoard(host: GameHost, tick: Int, onPlayerMoved: () -> Unit) {
    val engine = host.xiangqi()
    val uiTick = rememberGameTick(tick)
    // 选中格不必跨进程存活：saveable 的 Int? 无自动 Saver，直接 remember。
    var selected by remember { mutableStateOf<Int?>(null) }

    val red = Color(0xFFB3261E)
    val black = MaterialTheme.colorScheme.onSurface
    val boardBg = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f)
    val line = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f)
    val highlight = MaterialTheme.colorScheme.primary.copy(alpha = 0.30f)
    val accent = MaterialTheme.colorScheme.primary

    Box(
        modifier = Modifier
            .aspectRatio(9f / 10f)
            .fillMaxWidth()
            .background(boardBg, RoundedCornerShape(12.dp))
            .pointerInput(Unit) {
                detectTapGestures { pos ->
                    if (!host.playerTurn()) return@detectTapGestures
                    val cellW = size.width / 9f
                    val cellH = size.height / 10f
                    val file = (pos.x / cellW).toInt().coerceIn(0, 8)
                    val rank = (pos.y / cellH).toInt().coerceIn(0, 9)
                    val sq = rank * 9 + file
                    val from = selected
                    if (from != null && engine.legalMovesFrom(from).contains(sq)) {
                        selected = null
                        if (engine.play(from, sq)) {
                            uiTick.value++
                            onPlayerMoved()
                        }
                    } else if (engine.cellAt(sq)?.second == 'R') {
                        selected = sq
                    } else {
                        selected = null
                    }
                }
            },
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            // 读一下本地刷新序列，保证引擎变化后棋子层重画
            val revision = uiTick.value
            val cellW = size.width / 9f
            val cellH = size.height / 10f
            for (r in 0..9) {
                drawLine(line, Offset(0f, cellH * r), Offset(size.width, cellH * r), 1.dp.toPx())
            }
            for (c in 0..8) {
                drawLine(line, Offset(cellW * c, 0f), Offset(cellW * c, size.height), 1.dp.toPx())
            }
            // 河界加粗：rank 4/5 分界
            drawLine(
                line, Offset(0f, cellH * 5), Offset(size.width, cellH * 5), 2.dp.toPx()
            )
            if (selected != null) {
                val s = selected!!
                drawRect(
                    color = highlight,
                    topLeft = Offset((s % 9) * cellW, (s / 9) * cellH),
                    size = androidx.compose.ui.geometry.Size(cellW, cellH),
                )
                // 合法落点预览：目标格中心小圆点
                val dot = minOf(cellW, cellH) * 0.18f
                for (to in engine.legalMovesFrom(s)) {
                    drawCircle(
                        accent,
                        dot,
                        Offset((to % 9) * cellW + cellW / 2f, (to / 9) * cellH + cellH / 2f),
                    )
                }
            }
        }
        Column(Modifier.fillMaxSize()) {
            // 组合期读刷新序列与选中格：引擎/选中变化后的重子列表以此触发重组
            @Suppress("UNUSED_EXPRESSION")
            uiTick.value
            @Suppress("UNUSED_EXPRESSION")
            selected
            for (r in 0 until 10) {
                Row(Modifier.weight(1f).fillMaxSize()) {
                    for (c in 0 until 9) {
                        Box(Modifier.weight(1f).fillMaxSize(), contentAlignment = Alignment.Center) {
                            val piece = engine.cellAt(r * 9 + c)
                            if (piece != null) {
                                Box(
                                    Modifier
                                        .size(28.dp)
                                        .background(MaterialTheme.colorScheme.surface, CircleShape)
                                        .border(1.dp, line, CircleShape),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        text = piece.first,
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = if (piece.second == 'R') red else black,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
        // 叠在棋子之上：选中格描边环 + 吃子目标描环（点与其环都在棋子层之上，绝不被盖）
        Canvas(modifier = Modifier.fillMaxSize()) {
            @Suppress("UNUSED_EXPRESSION")
            uiTick.value
            @Suppress("UNUSED_EXPRESSION")
            selected
            val s = selected ?: return@Canvas
            val cellW = size.width / 9f
            val cellH = size.height / 10f
            val ringWidth = 2.dp.toPx()
            val pad = ringWidth / 2f
            val strokeRing = Stroke(ringWidth, cap = androidx.compose.ui.graphics.StrokeCap.Round)
            drawRect(
                accent,
                topLeft = Offset((s % 9) * cellW + pad, (s / 9) * cellH + pad),
                size = androidx.compose.ui.geometry.Size(cellW - pad * 2, cellH - pad * 2),
                style = strokeRing,
            )
            for (to in engine.legalMovesFrom(s)) {
                if (engine.cellAt(to) != null) {
                    drawRect(
                        accent,
                        topLeft = Offset((to % 9) * cellW + pad, (to / 9) * cellH + pad),
                        size = androidx.compose.ui.geometry.Size(cellW - pad * 2, cellH - pad * 2),
                        style = strokeRing,
                    )
                }
            }
        }
    }
}

/** 8×8 国际象棋：点选白子高亮合法落点后走子；升变默认后。 */
@Composable
private fun ChessBoard(host: GameHost, tick: Int, onPlayerMoved: () -> Unit) {
    val engine = host.chess()
    val uiTick = rememberGameTick(tick)
    var selected by remember { mutableStateOf<Int?>(null) }

    val lightCell = Color(0xFFF0D9B5)
    val darkCell = Color(0xFFB58863)
    val highlight = MaterialTheme.colorScheme.primary.copy(alpha = 0.4f)
    val selectBox = MaterialTheme.colorScheme.primary.copy(alpha = 0.55f)
    val accent = MaterialTheme.colorScheme.primary

    Box(
        modifier = Modifier
            .aspectRatio(1f)
            .fillMaxWidth()
            .pointerInput(Unit) {
                detectTapGestures { pos ->
                    if (!host.playerTurn()) return@detectTapGestures
                    val cell = size.width / 8f
                    val file = (pos.x / cell).toInt().coerceIn(0, 7)
                    val row = (pos.y / cell).toInt().coerceIn(0, 7)
                    val sq = row * 8 + file
                    val from = selected
                    if (from != null && engine.legalMovesFrom(from).any { it.to == sq }) {
                        selected = null
                        if (engine.play(from, sq)) {
                            uiTick.value++
                            onPlayerMoved()
                        }
                    } else if (engine.cellAt(sq).isUpperCase()) {
                        selected = sq
                    } else {
                        selected = null
                    }
                }
            },
    ) {
        Column(Modifier.fillMaxSize()) {
            // 组合期读刷新序列与选中格：引擎/选中变化后棋子层以此重组
            @Suppress("UNUSED_EXPRESSION")
            uiTick.value
            @Suppress("UNUSED_EXPRESSION")
            selected
            for (r in 0 until 8) {
                Row(Modifier.weight(1f).fillMaxSize()) {
                    for (c in 0 until 8) {
                        val sq = r * 8 + c
                        Box(
                            Modifier
                                .weight(1f)
                                .fillMaxSize()
                                .background(if (r % 2 == c % 2) lightCell else darkCell)
                                .then(
                                    if (sq == selected) {
                                        Modifier.border(2.dp, selectBox)
                                    } else Modifier
                                ),
                            contentAlignment = Alignment.Center,
                        ) {
                            val pc = engine.cellAt(sq)
                            if (pc != '.') {
                                Text(
                                    text = chessGlyph(pc),
                                    fontSize = 24.sp,
                                )
                            }
                        }
                    }
                }
            }
        }
        // 叠在棋子之上：选中格实色高亮 + 描边环（一眼可辨）+ 合法落点圆点 / 吃子描环
        Canvas(modifier = Modifier.fillMaxSize()) {
            val cell = size.width / 8f
            val ringWidth = 2.dp.toPx()
            val from = selected ?: return@Canvas
            val rect = androidx.compose.ui.geometry.Size(cell, cell)
            val topLeft = Offset(from % 8 * cell, from / 8 * cell)
            drawRect(highlight, topLeft = topLeft, size = rect)
            drawRect(
                accent,
                topLeft = topLeft,
                size = rect,
                style = Stroke(ringWidth),
            )
            for (m in engine.legalMovesFrom(from)) {
                val sq = m.to
                val center = Offset(sq % 8 * cell + cell / 2, sq / 8 * cell + cell / 2)
                if (engine.cellAt(sq) != '.') {
                    // 吃子目标：目标格描边环，避免圆点与棋子纠缠
                    val inset = ringWidth
                    drawRect(
                        accent,
                        topLeft = Offset(sq % 8 * cell + inset, sq / 8 * cell + inset),
                        size = androidx.compose.ui.geometry.Size(cell - inset * 2, cell - inset * 2),
                        style = Stroke(ringWidth),
                    )
                } else {
                    drawCircle(accent, cell * 0.16f, center)
                }
            }
        }
    }
}

private fun chessGlyph(p: Char): String = when (p) {
    'K' -> "♔"; 'Q' -> "♕"; 'R' -> "♖"; 'B' -> "♗"; 'N' -> "♘"; 'P' -> "♙"
    'k' -> "♚"; 'q' -> "♛"; 'r' -> "♜"; 'b' -> "♝"; 'n' -> "♞"; 'p' -> "♟"
    else -> p.toString()
}
