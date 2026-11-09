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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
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

/** 15×15 五子棋：Canvas 画线与子，点按吸附最近交叉点；非玩家轮/终局不吃点击。 */
@Composable
private fun GomokuBoard(host: GameHost, tick: Int, onPlayerMoved: () -> Unit) {
    val engine = host.gomoku()
    val uiTick = rememberGameTick(tick)
    val gestureTick = tick + uiTick.value
    val line = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
    val boardBg = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f)
    Box(
        modifier = Modifier
            .aspectRatio(1f)
            .fillMaxWidth()
            .background(boardBg, RoundedCornerShape(12.dp))
            .pointerInput(gestureTick) {
                detectTapGestures { pos ->
                    if (!host.playerTurn()) return@detectTapGestures
                    val n = GomokuEngine.SIZE
                    val margin = size.width / (n + 1)
                    val cell = (size.width - 2 * margin) / (n - 1)
                    val col = ((pos.x - margin / 2f) / cell).toInt().coerceIn(0, n - 1)
                    val row = ((pos.y - margin / 2f) / cell).toInt().coerceIn(0, n - 1)
                    if (engine.play(row, col)) {
                        uiTick.value++
                        onPlayerMoved()
                    }
                }
            },
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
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
    val gestureTick = tick + uiTick.value
    val n = engine.size
    val line = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f)
    val boardBg = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f)

    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            modifier = Modifier
                .aspectRatio(1f)
                .fillMaxWidth()
                .background(boardBg, RoundedCornerShape(12.dp))
                .pointerInput(gestureTick) {
                    detectTapGestures { pos ->
                        if (!host.playerTurn()) return@detectTapGestures
                        val margin = size.width / (n + 1)
                        val cell = (size.width - 2 * margin) / (n - 1)
                        val col = ((pos.x - margin) / cell).toInt().coerceIn(0, n - 1)
                        val row = ((pos.y - margin) / cell).toInt().coerceIn(0, n - 1)
                        if (engine.play(row, col)) {
                            uiTick.value++
                            onPlayerMoved()
                        }
                    }
                },
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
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

/** 飞行棋：无盘面，数据行呈现——掷骰钮 + 可动棋子行点选走子。 */
@Composable
private fun LudoBoard(host: GameHost, tick: Int, onPlayerMoved: () -> Unit) {
    val engine = host.ludo()
    val uiTick = rememberGameTick(tick)
    val gestureTick = tick + uiTick.value

    Column(Modifier.fillMaxWidth()) {
        Text(
            text = if (engine.isOver) "对局结束"
            else when {
                engine.currentPlayer == LudoEngine.PLAYER && engine.currentDice == null -> "打骰子（下方按钮）"
                engine.currentPlayer == LudoEngine.PLAYER -> "骰了 ${engine.currentDice}——点一枚可动的棋子"
                else -> "Mea 打骰走子…"
            },
            style = MaterialTheme.typography.bodyMedium,
        )
        Spacer(Modifier.height(8.dp))
        val movable = remember(gestureTick) { engine.movablePieces(LudoEngine.PLAYER).toSet() }
        for (id in 0 until LudoEngine.PIECES_PER_SIDE) {
            val progress = engine.pieceProgress(LudoEngine.PLAYER, id)
            val shown = when {
                progress == LudoEngine.FINISHED -> "已到终点"
                progress in 0..LudoEngine.HOME_GOAL ->
                    when {
                        progress >= 51 -> "行道 ${progress - 50} 格"
                        else -> engine.absoluteCell(LudoEngine.PLAYER, id)?.let { "环格 $it" } ?: "环格 ?"
                    }
                else -> "营地"
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 2.dp)
                    .then(
                        if (id in movable) {
                            Modifier
                                .background(
                                    MaterialTheme.colorScheme.primary.copy(alpha = 0.12f),
                                    RoundedCornerShape(8.dp),
                                )
                                .pointerInput(gestureTick, id) {
                                    detectTapGestures {
                                        if (!host.playerTurn()) return@detectTapGestures
                                        if (engine.play(LudoEngine.PLAYER, id)) {
                                            uiTick.value++
                                            if (!engine.lastMoveEarnedExtraRoll) onPlayerMoved()
                                        }
                                    }
                                }
                        } else Modifier
                    )
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "你的棋子 ${id + 1}：$shown",
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.bodySmall,
                )
                if (id in movable) Text("走这枚 ▶", style = MaterialTheme.typography.bodySmall)
            }
        }

        Spacer(Modifier.height(16.dp))
        Text("Mea 的棋子", style = MaterialTheme.typography.bodySmall)
        Spacer(Modifier.height(4.dp))
        for (id in 0 until LudoEngine.PIECES_PER_SIDE) {
            val progress = engine.pieceProgress(LudoEngine.AI, id)
            val shown = when {
                progress == LudoEngine.FINISHED -> "已到终点"
                progress in 0..LudoEngine.HOME_GOAL ->
                    when {
                        progress >= 51 -> "行道 ${progress - 50} 格"
                        else -> engine.absoluteCell(LudoEngine.AI, id)?.let { "环格 $it" } ?: "环格 ?"
                    }
                else -> "营地"
            }
            Text(
                text = "棋子 ${id + 1}：$shown",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(vertical = 1.dp),
            )
        }

        Spacer(Modifier.height(8.dp))
        if (host.playerTurn()) {
            TextButton(onClick = {
                engine.roll()
                uiTick.value++
                if (engine.currentPlayer != LudoEngine.PLAYER) onPlayerMoved()
            }) { Text("掷骰子 🎲") }
        }
    }
}

/** 9×10 中国象棋：点选红子高亮落点，再点目标格走子；rank 0 为黑方底线（布局在屏幕上方）。 */
@Composable
private fun XiangqiBoard(host: GameHost, tick: Int, onPlayerMoved: () -> Unit) {
    val engine = host.xiangqi()
    val uiTick = rememberGameTick(tick)
    val gestureTick = tick + uiTick.value
    var selected by rememberSaveable { mutableStateOf<Int?>(null) }

    val red = Color(0xFFB3261E)
    val black = MaterialTheme.colorScheme.onSurface
    val boardBg = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f)
    val line = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f)
    val highlight = MaterialTheme.colorScheme.primary.copy(alpha = 0.30f)

    Box(
        modifier = Modifier
            .aspectRatio(9f / 10f)
            .fillMaxWidth()
            .background(boardBg, RoundedCornerShape(12.dp))
            .pointerInput(gestureTick) {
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
            }
        }
        Column(Modifier.fillMaxSize()) {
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
    }
}

/** 8×8 国际象棋：点选白子高亮合法落点后走子；升变默认后。 */
@Composable
private fun ChessBoard(host: GameHost, tick: Int, onPlayerMoved: () -> Unit) {
    val engine = host.chess()
    val uiTick = rememberGameTick(tick)
    val gestureTick = tick + uiTick.value
    var selected by rememberSaveable { mutableStateOf<Int?>(null) }

    val lightCell = Color(0xFFF0D9B5)
    val darkCell = Color(0xFFB58863)
    val highlight = MaterialTheme.colorScheme.primary.copy(alpha = 0.4f)
    val selectBox = MaterialTheme.colorScheme.primary.copy(alpha = 0.55f)

    Box(
        modifier = Modifier
            .aspectRatio(1f)
            .fillMaxWidth()
            .pointerInput(gestureTick) {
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
        // 合法落点：小圆点
        Canvas(modifier = Modifier.fillMaxSize()) {
            val cell = size.width / 8f
            val from = selected ?: return@Canvas
            for (m in engine.legalMovesFrom(from)) {
                val sq = m.to
                drawCircle(
                    color = highlight,
                    radius = cell * 0.14f,
                    center = Offset(sq % 8 * cell + cell / 2, sq / 8 * cell + cell / 2),
                )
            }
        }
    }
}

private fun chessGlyph(p: Char): String = when (p) {
    'K' -> "♔"; 'Q' -> "♕"; 'R' -> "♖"; 'B' -> "♗"; 'N' -> "♘"; 'P' -> "♙"
    'k' -> "♚"; 'q' -> "♛"; 'r' -> "♜"; 'b' -> "♝"; 'n' -> "♞"; 'p' -> "♟"
    else -> p.toString()
}
