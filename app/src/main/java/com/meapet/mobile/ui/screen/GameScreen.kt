package com.meapet.mobile.ui.screen

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.meapet.mobile.game.GameHost
import com.meapet.mobile.game.GameType
import com.meapet.mobile.game.GomokuEngine

/**
 * 全屏对局页：头部状态行 + 棋盘 + 动作钮（悔棋/认输/再来一局）。
 *
 * 引擎在 [GameHost] 里可变，本页靠上层传入的 tick 定向重组——
 * 不把棋盘复制进 StateFlow（那会造出第二个真值，同组件摆位的口径教训）。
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
                        host.playerTurn() -> "轮到你"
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
                    else -> Text(
                        text = "${host.type.label}：引擎集成中，敬请期待",
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                    )
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.Center,
            ) {
                TextButton(onClick = onUndo, enabled = !host.isOver()) { Text("悔棋") }
                Spacer(Modifier.width(8.dp))
                TextButton(onClick = onResign, enabled = !host.isOver()) { Text("认输") }
                Spacer(Modifier.width(8.dp))
                TextButton(onClick = onNewGame) { Text("再来一局") }
            }
        }
    }
}

/** 15×15 棋盘：Canvas 画线与子，点按吸附最近交叉点；非玩家轮/终局不吃点击。 */
@Composable
private fun GomokuBoard(host: GameHost, tick: Int, onPlayerMoved: () -> Unit) {
    val engine = host.gomoku()
    val line = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
    val boardBg = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f)
    Box(
        modifier = Modifier
            .aspectRatio(1f)
            .background(boardBg, RoundedCornerShape(12.dp))
            .pointerInput(tick) {
                detectTapGestures { pos ->
                    if (!host.playerTurn()) return@detectTapGestures
                    val n = GomokuEngine.SIZE
                    val margin = size.width / (n + 1)
                    val cell = (size.width - 2 * margin) / (n - 1)
                    val col = ((pos.x - margin / 2f) / cell).toInt().coerceIn(0, n - 1)
                    val row = ((pos.y - margin / 2f) / cell).toInt().coerceIn(0, n - 1)
                    if (engine.play(row, col)) onPlayerMoved()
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
                        drawCircle(line, stone, Offset(margin + c * cell, margin + r * cell), style = androidx.compose.ui.graphics.drawscope.Stroke(1.dp.toPx()))
                    }
                }
            }
        }
    }
}
