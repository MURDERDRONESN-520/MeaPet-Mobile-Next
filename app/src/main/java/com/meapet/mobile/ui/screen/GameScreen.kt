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

package com.meapet.mobile.ui.screen

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.material3.AlertDialog

import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.meapet.mobile.R
import com.meapet.mobile.game.GameHost
import com.meapet.mobile.game.GameType
import com.meapet.mobile.game.GomokuEngine
import com.meapet.mobile.game.GoEngine
import com.meapet.mobile.game.LudoEngine
import com.meapet.mobile.live2d.Live2dDelegate

/**
 * 全屏对局页：头部状态行 + 棋盘/棋面 + 动作钮（悔棋/认输或虚着/再来一局）。
 *
 * 引擎在 [GameHost] 里可变，本页靠上层传入的 tick 定向重组——
 * 不把棋盘复制进 StateFlow（那会造出第二个真值，第二个真值的口径教训已看过）。
 * 玩家落子先动引擎再 [onPlayerMoved]，上层 AI 应手后再涨 tick；
 * 本地 RState uiTick 让玩家自己的动作即时可见（不等 AI 迟到）。
 *
 * 五个棋盘统一成熟实现的骨架：一个方形 Box + Canvas fillMaxSize + 手势挂同一 Box，
 * 命中与绘制共用 [BoardGeometry] 的换算（像素↔棋位只此一处，可单测）。
 * 独立组合层画棋子的写法在国象上出了「格子归格子、命中归格线」的两套坐标，
 * 且外层 tick 涨时旧选中格不清，残留一颗「点了没反应」的棋子——一并去根。
 */
@Composable
fun GameScreen(
    host: GameHost,
    tick: Int,
    onClose: () -> Unit,
    onPlayerMoved: () -> Unit,
    onUndo: () -> Unit,
    onResign: () -> Unit,
    onPass: () -> Unit,
    onNewGame: () -> Unit,
    /** #5 难度档位（0快/1中/2慢）与切换回调。 */
    aiPace: Int = 1,
    onPaceChange: (Int) -> Unit = {},
    /** 围棋路数切换回调：入参为下一档（9/13/19），切换即重开本局。 */
    onGoBoardSizeChange: (Int) -> Unit = {},
) {
    BackHandler { onClose() }
    // #6 规则页：每款棋一页规则，说清我方取舍（无禁手/9路/双人等）
    var showRules by remember { mutableStateOf(false) }
    // #2 提示：本局提示次数 + 当前提示文案
    var hintCount by remember { mutableStateOf(0) }
    var hintText by remember { mutableStateOf<String?>(null) }
    // 根布局在子 View 分发之前就把每个事件喂给 Live2D 触摸观察器，Compose 侧怎么吞都拦不住
    // ——本页存在期间直接闸掉那条链路，否则棋盘上每一下落子都同时摸到形象分区（人测第 5 轮 #1）。
    // 挂在组合生命周期而非 VM 状态：组合随 Activity 一起销毁时自动复位，不留挂死的闸。
    DisposableEffect(Unit) {
        Live2dDelegate.getInstance().fullScreenLayerOwnsTouch = true
        onDispose { Live2dDelegate.getInstance().fullScreenLayerOwnsTouch = false }
    }
    Surface(
        modifier = Modifier
            .fillMaxSize()
            // 吞掉棋盘与按钮之外的点按：ComposeView 上没有手势节点接的触摸会穿到底下的
            // Live2D 视图，对局页里点一下背景就变成「摸宠物」——装机实证。
            // 棋盘自己的手势在 Main pass 先到先吃，这里只收剩饭（同 OnboardingTour 遮罩那一招）。
            .pointerInput(Unit) { detectTapGestures { } },
        color = MaterialTheme.colorScheme.surface,
    ) {
        Column(Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(stringResource(host.type.labelRes), style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.width(6.dp))
                Text(
                    stringResource(R.string.game_style_label, styleLabel(host.gomokuStyle())),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.weight(1f))
                val result = host.resultText()
                // 被将军而不提示，人只能靠猜哪手解将（第 7 轮：有的子能走有的不能，
                // 实为解将过滤在工作）。将死时 resultText 已接管，这里只报存活的将。
                // 「是否将军」存成布尔供配色，不再对文案做 contains 嗅探——文案资源化后语言可换。
                val turnIsCheck = result == null && host.playerTurn() && when (host.type) {
                    GameType.CHESS -> host.chess().inCheck
                    GameType.XIANGQI -> host.xiangqi().inCheck
                    else -> false
                }
                val turnLabel = when {
                    result != null -> result
                    host.playerCanMove() && host.type == GameType.LUDO -> stringResource(R.string.game_turn_ludo_move)
                    host.playerTurn() -> stringResource(
                        when {
                            host.type == GameType.LUDO -> R.string.game_turn_ludo_roll
                            turnIsCheck -> R.string.game_turn_check
                            else -> R.string.game_turn_your_move
                        }
                    )
                    else -> stringResource(R.string.game_turn_thinking)
                }
                Text(
                    // 飞行棋回合分两段：掷骰段与掷完后的走子段（见 GameHost.playerCanMove），
                    // 头部若只看 playerTurn，走子段会错报「Mea 思考中…」——装机实证。
                    text = turnLabel,
                    style = MaterialTheme.typography.bodyMedium,
                    // 状态文案单行固定：多行会把顶栏撑高，棋盘（weight 区域）被压缩下移，
                    // 表现成「落子后整个界面往下跳」——落子触发文案从「轮到你」变「Mea 思考中」，
                    // 后者更长一旦换行就撑高这一行。固定单行 + 末尾省略杜绝高度抖动。
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    color = when {
                        result != null -> MaterialTheme.colorScheme.primary
                        turnIsCheck -> MaterialTheme.colorScheme.error
                        else -> MaterialTheme.colorScheme.onSurfaceVariant
                    },
                )
                Spacer(Modifier.width(12.dp))
                TextButton(onClick = onClose) { Text(stringResource(R.string.game_action_exit)) }
            }
            // 控制行独立成行、内容全是定高按钮：不跟状态文案挤在同一 Row。
            // 早先把节奏/路数按钮塞在顶栏那行，状态文案一变长就把整行撑高 → 棋盘下移。
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // #5 难度档位：三档循环切换，只改思考延时
                TextButton(onClick = { onPaceChange((aiPace + 1) % 3) }) {
                    Text(stringResource(R.string.game_pace_label, paceLabel(aiPace)))
                }
                // 围棋路数顶栏一键循环：点击切到下一档（切换即重开本局）。
                // 路数真值取引擎自身 host.go().size（含读档场景），不另存一份 UI 状态。
                if (host.type == GameType.GO) {
                    Spacer(Modifier.width(8.dp))
                    TextButton(onClick = { onGoBoardSizeChange(GoEngine.nextBoardSize(host.go().size)) }) {
                        Text(stringResource(R.string.game_go_size_label, host.go().size))
                    }
                }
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
            // #2 提示文案：显示本局最后一次提示，附次数
            if (hintText != null) {
                Text(
                    text = stringResource(R.string.game_hint_fmt, hintText!!, hintCount),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(vertical = 4.dp),
                )
            }

            // #3 终局摘要：步数 + 难度档位 + 节奏评价（不碰引擎评估）
            if (host.isOver()) {
                Text(
                    text = stringResource(
                        R.string.game_summary_fmt,
                        host.moveCount(),
                        paceLabel(aiPace),
                        rhythmLabel(host.moveCount()),
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 4.dp),
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.Center,
            ) {
                // 悔棋看「有没有历史可退」，不看终局：围棋两手虚着收盘之后历史仍在，
                // 用 !isOver() 灰掉就是人测第 5 轮的「围棋悔棋无效」（GameHost.canUndo）。
                TextButton(onClick = onUndo, enabled = host.canUndo()) { Text(stringResource(R.string.game_action_undo)) }
                Spacer(Modifier.width(8.dp))
                TextButton(
                    // 同一格两种含义：围棋是「虚着」（[onPass]，还要 Mea 应一手），
                    // 其余棋种是「认输」（[onResign]，直接终局）。
                    onClick = if (host.type == GameType.GO) onPass else onResign,
                    enabled = !host.isOver(),
                ) {
                    Text(stringResource(if (host.type == GameType.GO) R.string.game_action_pass else R.string.game_action_resign))
                }
                Spacer(Modifier.width(8.dp))
                TextButton(onClick = onNewGame) { Text(stringResource(R.string.game_action_new_game)) }
                Spacer(Modifier.width(8.dp))
                if (host.type == GameType.GOMOKU || host.type == GameType.XIANGQI) {
                    TextButton(onClick = {
                        hintText = host.hintText()
                        hintCount++
                    }) { Text(stringResource(R.string.game_action_hint)) }
                    Spacer(Modifier.width(8.dp))
                }
                TextButton(onClick = { showRules = true }) { Text(stringResource(R.string.game_action_rules)) }
            }

            if (showRules) {
                AlertDialog(
                    onDismissRequest = { showRules = false },
                    title = { Text(stringResource(R.string.game_rules_title, stringResource(host.type.labelRes))) },
                    text = {
                        Text(stringResource(rulesBodyFor(host.type)))
                    },
                    confirmButton = {
                        TextButton(onClick = { showRules = false }) { Text(stringResource(R.string.game_action_exit)) }
                    },
                )
            }
        }
    }
}

/** 棋风文案（#7）。 */
@Composable
private fun styleLabel(style: com.meapet.mobile.game.GomokuStyle): String = stringResource(when (style) {
    com.meapet.mobile.game.GomokuStyle.AGGRESSIVE -> R.string.game_style_aggressive
    com.meapet.mobile.game.GomokuStyle.DEFENSIVE -> R.string.game_style_defensive
    com.meapet.mobile.game.GomokuStyle.BALANCED -> R.string.game_style_balanced
})

/** 终局节奏评价（#3，仅按步数，不碰引擎评估）。 */
@Composable
private fun rhythmLabel(moves: Int): String = stringResource(when {
    moves <= 16 -> R.string.game_rhythm_fast
    moves <= 60 -> R.string.game_rhythm_normal
    else -> R.string.game_rhythm_long
})

/** 难度档位文案（#5）。 */
@Composable
private fun paceLabel(pace: Int): String = stringResource(when (pace) {
    0 -> R.string.game_pace_fast
    2 -> R.string.game_pace_slow
    else -> R.string.game_pace_normal
})

/** 规则正文按棋种取——说清规则与我方取舍（#6 规则页）。 */
private fun rulesBodyFor(type: GameType): Int = when (type) {
    GameType.GOMOKU -> R.string.game_rules_gomoku
    GameType.XIANGQI -> R.string.game_rules_xiangqi
    GameType.GO -> R.string.game_rules_go
    GameType.CHESS -> R.string.game_rules_chess
    GameType.LUDO -> R.string.game_rules_ludo
}

/**
 * 玩家自己的动作造成的本地刷新 tick（AI 应手涨外层 tick 前，先即时可见自己的落子）。
 *
 * 外层 tick 涨时本地**照旧加一**而非清零：画布在 draw 阶段读这个值，清零若正撞上 0→0
 * 就不算状态写入，重画只能靠重组顺带刷新一遍——「轮到自己就点悔棋」那一拍恰好在这个缝上
 * （人测第 5 轮围棋悔棋）。单调递增把重画变成自己的事，不欠外层一个条件刷新。
 */
@Composable
private fun rememberGameTick(tick: Int): MutableState<Int> {
    val uiTick = remember { mutableStateOf(0) }
    LaunchedEffect(tick) { uiTick.value++ }
    return uiTick
}

/**
 * 画布型棋盘在 draw 阶段读 [MutableState]（如 uiTick）才保证随落子重绘；
 * 手势 pointerInput 恒用 Unit key，闭包读最新状态即可，重启手势反而吞点击。
 *
 * 但「最新状态」不等于「最新实例」：重开与读档换掉的是引擎对象本身，
 * 所以手势闭包里一律现向 host 取引擎（下面各棋盘里的 `live`）。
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
                    if (!host.playerCanMove()) return@detectTapGestures
                    // 手势闭包恒 Unit key，引擎必须每次点击现取：restart()/读档换的是实例，
                    // 闭包攥着旧实例就变成「点了没反应」（装机实证那一类）。
                    val live = host.gomoku()
                    // PointerInputScope.size 是 IntSize，换算式收 Float，这里显式转一次
                    val (margin, cell) = gridMetrics(size.width.toFloat(), GomokuEngine.SIZE)
                    val col = nearestLineIndex(pos.x, margin, cell, GomokuEngine.SIZE)
                    val row = nearestLineIndex(pos.y, margin, cell, GomokuEngine.SIZE)
                    if (live.play(row, col)) {
                        uiTick.value++
                        onPlayerMoved()
                    }
                }
            },
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            @Suppress("UNUSED_EXPRESSION") uiTick.value
            val n = GomokuEngine.SIZE
            val (margin, cell) = gridMetrics(size.width, n)
            for (i in 0 until n) {
                val p = linePos(i, margin, cell)
                drawLine(line, Offset(margin, p), Offset(size.width - margin, p), strokeWidth = 1.dp.toPx())
                drawLine(line, Offset(p, margin), Offset(p, size.height - margin), strokeWidth = 1.dp.toPx())
            }
            val stone = cell * 0.44f
            for (r in 0 until n) for (c in 0 until n) {
                when (engine.cell(r, c)) {
                    GomokuEngine.BLACK -> drawCircle(
                        Color(0xDD000000), stone, Offset(linePos(c, margin, cell), linePos(r, margin, cell))
                    )
                    GomokuEngine.WHITE -> {
                        val o = Offset(linePos(c, margin, cell), linePos(r, margin, cell))
                        drawCircle(Color(0xFAFFFFFF), stone, o)
                        drawCircle(line, stone, o, style = Stroke(1.dp.toPx()))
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
                        if (!host.playerCanMove()) return@detectTapGestures
                        val live = host.go()
                        val (margin, cell) = gridMetrics(size.width.toFloat(), n)
                        val col = nearestLineIndex(pos.x, margin, cell, n)
                        val row = nearestLineIndex(pos.y, margin, cell, n)
                        if (live.play(row, col)) {
                            uiTick.value++
                            onPlayerMoved()
                        }
                    }
                },
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                @Suppress("UNUSED_EXPRESSION") uiTick.value
                val (margin, cell) = gridMetrics(size.width, n)
                for (i in 0 until n) {
                    val p = linePos(i, margin, cell)
                    drawLine(line, Offset(margin, p), Offset(size.width - margin, p), strokeWidth = 1.dp.toPx())
                    drawLine(line, Offset(p, margin), Offset(p, size.height - margin), strokeWidth = 1.dp.toPx())
                }
                val stone = cell * 0.46f
                for (r in 0 until n) for (c in 0 until n) {
                    when (engine.cell(r, c)) {
                        GoEngine.BLACK -> drawCircle(
                            Color(0xDD000000), stone, Offset(linePos(c, margin, cell), linePos(r, margin, cell))
                        )
                        GoEngine.WHITE -> {
                            val o = Offset(linePos(c, margin, cell), linePos(r, margin, cell))
                            drawCircle(Color(0xFAFFFFFF), stone, o)
                            drawCircle(line, stone, o, style = Stroke(1.dp.toPx()))
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        Text(
            text = if (engine.isOver) {
                val (b, w) = engine.score()
                stringResource(R.string.game_go_end_score, b, w)
            } else {
                stringResource(R.string.game_go_intro)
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
 *
 * 走子段的守卫是 [GameHost.playerCanMove] 而非 playerTurn——掷完骰子仍在玩家回合内，
 * 拿掷骰段的守卫去挡走子段的点击，棋子就一颗都点不到（装机实证）。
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
    // 存 (骰点, 是否过轮) 而非拼好的文案：回调在组合外跑取不到 stringResource，
    // 显示点在组合内按状态解析（i18n 批B3c）。
    var rollNote by remember { mutableStateOf<Pair<Int, Boolean>?>(null) }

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
    fun pieceCenter(engine: LudoEngine, playerIdx: Int, id: Int, boardPx: Float): Offset? {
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
        // 骰点收局部 val：stringResource 的 vararg 收非空 Any，custom getter 上的 Int? 智能不成
        val dice = engine.currentDice
        Text(
            text = when {
                engine.isOver -> stringResource(R.string.game_over)
                engine.currentPlayer != LudoEngine.PLAYER -> stringResource(R.string.game_ludo_state_ai)
                dice == null -> stringResource(R.string.game_ludo_state_roll)
                else -> stringResource(R.string.game_ludo_state_move, dice)
            },
            style = MaterialTheme.typography.bodyMedium,
        )
        Spacer(Modifier.height(8.dp))
        val movable = remember(gestureTick) { engine.movablePieces(LudoEngine.PLAYER).toSet() }

        Canvas(
            modifier = Modifier
                .aspectRatio(1f)
                .fillMaxWidth()
                .background(trackFill.copy(alpha = 0.3f), RoundedCornerShape(12.dp))
                .pointerInput(Unit) {
                    detectTapGestures { pos ->
                        if (!host.playerCanMove()) return@detectTapGestures
                        // 引擎每次点击现取：手势 key 恒 Unit，闭包攥着上一局的实例就点不动
                        val live = host.ludo()
                        val boardPx = size.width.toFloat()
                        val cell = boardPx / 14f
                        // 在可动棋子里挑「半径内且最近」的一枚：棋子只有一格大，
                        // 逐枚按格子边界比对会让人指不到，容差放宽到 0.6 格。
                        val movableNow = live.movablePieces(LudoEngine.PLAYER).toSet()
                        val ids = ArrayList<Int>()
                        val centers = ArrayList<Offset>()
                        for (id in 0 until LudoEngine.PIECES_PER_SIDE) {
                            if (id !in movableNow) continue
                            val c = pieceCenter(live, 0, id, boardPx) ?: continue
                            ids.add(id)
                            centers.add(c)
                        }
                        if (ids.isEmpty()) return@detectTapGestures
                        val xs = FloatArray(centers.size) { centers[it].x }
                        val ys = FloatArray(centers.size) { centers[it].y }
                        val best = nearestHitIndex(xs, ys, pos.x, pos.y, cell * 0.6f)
                        if (best < 0) return@detectTapGestures
                        if (live.play(LudoEngine.PLAYER, ids[best])) {
                            uiTick.value++
                            rollNote = null
                            if (!live.lastMoveEarnedExtraRoll) onPlayerMoved()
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
            val stroke = Stroke(2.dp.toPx(), cap = StrokeCap.Round)
            for (side in 0..1) {
                val playerChar = if (side == 0) LudoEngine.PLAYER else LudoEngine.AI
                val baseColor = if (side == 0) playerColor else aiColor
                for (i in 0 until LudoEngine.PIECES_PER_SIDE) {
                    val progress = engine.pieceProgress(playerChar, i)
                    val pos = pieceCenter(engine, side, i, size.width) ?: continue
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
                when (val result = host.resultText()) {
                    null -> stringResource(R.string.game_over)
                    else -> result
                }
            } else {
                when (val roll = rollNote) {
                    null -> stringResource(R.string.game_ludo_hint)
                    else -> stringResource(
                        if (roll.second) R.string.game_ludo_rolled_no_move else R.string.game_ludo_rolled,
                        roll.first,
                    )
                }
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )

        Spacer(Modifier.height(8.dp))
        if (host.playerTurn()) {
            GestureHostButton(host, uiTick, onPlayerMoved) { dice, passed ->
                rollNote = dice to passed
            }
        }
    }
}

/** 掷骰钮：按下时才向宿主取引擎，理由同手势闭包——重开换的是实例。 */
@Composable
private fun GestureHostButton(
    host: GameHost,
    uiTick: MutableState<Int>,
    onPlayerMoved: () -> Unit,
    onRolled: (Int, Boolean) -> Unit,
) {
    TextButton(onClick = {
        val engine = host.ludo()
        val dice = engine.roll()
        uiTick.value++
        val passed = engine.currentPlayer != LudoEngine.PLAYER
        onRolled(dice, passed)
        if (passed) onPlayerMoved()
    }) { Text(stringResource(R.string.game_roll_dice)) }
}

/**
 * 9×10 中国象棋：单 Box 单 Canvas——棋盘、棋子、选中/吃子叠加全部画在同一坐标空间，
 * 手势与绘制同尺寸。rank 0 为黑方底线（布局在屏幕上方）。
 */
@Composable
private fun XiangqiBoard(host: GameHost, tick: Int, onPlayerMoved: () -> Unit) {
    val engine = host.xiangqi()
    val uiTick = rememberGameTick(tick)
    // 独立 remember 的选中格，生死只由「这个选中还成立吗」决定。
    //
    // 一拍 tick 涨就无条件清空是错的：AI 应手循环收尾那一拍常常盘面根本没变，玩家却正是在
    // 那一段（Mea 落子后的收尾延迟）挑下一手——把自己的子挑好了，回头一个空涨把高亮抹掉，
    // 再点落点就什么都不是。这就是人测第 6 轮 #1/#2「选中后无预览且无法落子」的那条时序。
    // 改成校验：还在自己的拍上、子还在这个格、还有落点就留着（圆点每帧按引擎现算，局面真变了
    // 自然跟着变），任一不成立才清——「高亮在却一个落点都没有」从此不会留在屏上。
    var selected by remember { mutableStateOf<Int?>(null) }
    LaunchedEffect(tick) {
        val sq = selected ?: return@LaunchedEffect
        val live = host.xiangqi()
        if (!host.playerCanMove() || live.cellAt(sq)?.second != 'R' || live.legalMovesFrom(sq).isEmpty()) {
            selected = null
        }
    }

    val red = Color(0xFFB3261E)
    val black = Color(0xFF1B1B1B)
    val disc = MaterialTheme.colorScheme.surface
    val boardBg = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f)
    val line = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f)
    val highlight = MaterialTheme.colorScheme.primary.copy(alpha = 0.30f)
    val accent = MaterialTheme.colorScheme.primary
    val textMeasurer = rememberTextMeasurer(cacheSize = 64)

    Box(
        modifier = Modifier
            .aspectRatio(9f / 10f)
            .fillMaxWidth()
            .background(boardBg, RoundedCornerShape(12.dp))
            .pointerInput(Unit) {
                detectTapGestures { pos ->
                    // Mea 在轮时整块吞掉点击：落点预览用的就是引擎那套按行棋方过滤的生成器，
                    // 非己拍一律空表，放点击过去只会画出「子选中了、一个落点都没有」——
                    // 人测第 5 轮 #3 读到的正是这个。头部此刻写着「Mea 思考中…」，两者口径一致。
                    if (!host.playerCanMove()) return@detectTapGestures
                    val live = host.xiangqi()
                    val file = cellIndex(pos.x, size.width / 9f, 9)
                    val rank = cellIndex(pos.y, size.height / 10f, 10)
                    val sq = rank * 9 + file
                    val from = selected
                    if (from != null && live.legalMovesFrom(from).contains(sq)) {
                        selected = null
                        if (live.play(from, sq)) {
                            uiTick.value++
                            onPlayerMoved()
                        }
                    } else if (live.cellAt(sq)?.second == 'R' && live.legalMovesFrom(sq).isNotEmpty()) {
                        // 无落点的己子不招选。这里翻过两次车，别再翻第三次：
                        // 第 4 轮为「别把无路子变成点了没反应的假子」放宽成任意己子都可选，
                        // 第 6 轮人测 #1/#2 报的正是放宽后的产物——选中、零预览点、什么也落不下去，
                        // 比"点了不改状态"更像一个坏掉的棋盘。空选中才是缺陷本体。
                        selected = sq
                    } else {
                        selected = null
                    }
                }
            },
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            @Suppress("UNUSED_EXPRESSION") uiTick.value
            @Suppress("UNUSED_EXPRESSION") selected
            val cellW = size.width / 9f
            val cellH = size.height / 10f
            // 棋盘格线 + 河界加粗
            for (r in 0..9) {
                drawLine(line, Offset(0f, cellH * r), Offset(size.width, cellH * r), 1.dp.toPx())
            }
            for (c in 0..8) {
                drawLine(line, Offset(cellW * c, 0f), Offset(cellW * c, size.height), 1.dp.toPx())
            }
            drawLine(line, Offset(0f, cellH * 5), Offset(size.width, cellH * 5), 2.dp.toPx())

            // 选中格填充 + 合法落点预览圆点（Mea 在轮时不画：残留叠加盖在她的新局面上，
            // 看着就像「对手执棋时也选中了」，人测第 6 轮 #3）
            val from = selected?.takeIf { host.playerCanMove() }
            if (from != null) {
                drawRect(
                    highlight,
                    topLeft = Offset((from % 9) * cellW, (from / 9) * cellH),
                    size = Size(cellW, cellH),
                )
                val dot = minOf(cellW, cellH) * 0.18f
                for (to in engine.legalMovesFrom(from)) {
                    drawCircle(
                        accent,
                        dot,
                        Offset((to % 9) * cellW + cellW / 2f, (to / 9) * cellH + cellH / 2f),
                    )
                }
            }

            // 棋子：圆底盘 + 字，与格点同一坐标系
            val radius = minOf(cellW, cellH) * 0.42f
            for (sq in 0 until 90) {
                val piece = engine.cellAt(sq) ?: continue
                val cx = (sq % 9 + 0.5f) * cellW
                val cy = (sq / 9 + 0.5f) * cellH
                drawCircle(disc, radius, Offset(cx, cy))
                drawCircle(line, radius, Offset(cx, cy), style = Stroke(1.dp.toPx()))
                val style = TextStyle(
                    fontSize = radius.toSp(),
                    fontWeight = FontWeight.Bold,
                    color = if (piece.second == 'R') red else black,
                )
                val layout = textMeasurer.measure(AnnotatedString(piece.first), style)
                drawText(
                    layout,
                    topLeft = Offset(cx - layout.size.width / 2f, cy - layout.size.height / 2f),
                )
            }

            // 叠加最上层：选中格描边环 + 吃子目标描环（from 已带 Mea 在轮 guard）
            if (from != null) {
                val ringWidth = 2.dp.toPx()
                val pad = ringWidth / 2f
                val strokeRing = Stroke(ringWidth, cap = StrokeCap.Round)
                drawRect(
                    accent,
                    topLeft = Offset((from % 9) * cellW + pad, (from / 9) * cellH + pad),
                    size = Size(cellW - pad * 2, cellH - pad * 2),
                    style = strokeRing,
                )
                for (to in engine.legalMovesFrom(from)) {
                    if (engine.cellAt(to) != null) {
                        drawRect(
                            accent,
                            topLeft = Offset((to % 9) * cellW + pad, (to / 9) * cellH + pad),
                            size = Size(cellW - pad * 2, cellH - pad * 2),
                            style = strokeRing,
                        )
                    }
                }
            }
        }
    }
}

/**
 * 8×8 国际象棋：单 Box 单 Canvas——格底、棋子、选中/落点叠加共用同一坐标空间。
 * 手势、绘制同尺寸，选中格在 tick 变化时清空。
 */
@Composable
private fun ChessBoard(host: GameHost, tick: Int, onPlayerMoved: () -> Unit) {
    val engine = host.chess()
    val uiTick = rememberGameTick(tick)
    var selected by remember { mutableStateOf<Int?>(null) }
    LaunchedEffect(tick) {
        // 同象棋：校验保留而非无条件清空，理由见 [XiangqiBoard] 同段注释。
        val sq = selected ?: return@LaunchedEffect
        val live = host.chess()
        if (!host.playerCanMove() || !live.cellAt(sq).isUpperCase() || live.legalMovesFrom(sq).isEmpty()) {
            selected = null
        }
    }

    val lightCell = Color(0xFFF0D9B5)
    val darkCell = Color(0xFFB58863)
    val highlight = MaterialTheme.colorScheme.primary.copy(alpha = 0.4f)
    val selectBox = MaterialTheme.colorScheme.primary.copy(alpha = 0.55f)
    val accent = MaterialTheme.colorScheme.primary
    val textMeasurer = rememberTextMeasurer(cacheSize = 64)

    Box(
        modifier = Modifier
            .aspectRatio(1f)
            .fillMaxWidth()
            .pointerInput(Unit) {
                detectTapGestures { pos ->
                    // 同象棋：Mea 在轮时整块吞点击，别画「选中却无落点」（见 [XiangqiBoard] 同段注释）。
                    if (!host.playerCanMove()) return@detectTapGestures
                    val live = host.chess()
                    val cell = size.width / 8f
                    val file = cellIndex(pos.x, cell, 8)
                    val row = cellIndex(pos.y, cell, 8)
                    val sq = row * 8 + file
                    val from = selected
                    if (from != null && live.legalMovesFrom(from).any { it.to == sq }) {
                        selected = null
                        if (live.play(from, sq)) {
                            uiTick.value++
                            onPlayerMoved()
                        }
                    } else if (live.cellAt(sq).isUpperCase() && live.legalMovesFrom(sq).isNotEmpty()) {
                        // 无落点的己子不招选，口径与象棋同：避免第 4 轮放宽产出的
                        // 「选中、零预览点、落不下去」假选中（人测第 6 轮 #1/#2）。
                        selected = sq
                    } else {
                        selected = null
                    }
                }
            },
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            @Suppress("UNUSED_EXPRESSION") uiTick.value
            @Suppress("UNUSED_EXPRESSION") selected
            val cell = size.width / 8f
            // 格底
            for (r in 0 until 8) for (c in 0 until 8) {
                drawRect(
                    if (r % 2 == c % 2) lightCell else darkCell,
                    topLeft = Offset(c * cell, r * cell),
                    size = Size(cell, cell),
                )
            }
            // 棋子：大写白方（空心字形）画深色，小写黑方（实心字形）画浅色
            val glyphStyle = TextStyle(fontSize = (cell * 0.62f).toSp(), fontWeight = FontWeight.Bold)
            for (sq in 0 until 64) {
                val pc = engine.cellAt(sq)
                if (pc == '.') continue
                val cx = (sq % 8 + 0.5f) * cell
                val cy = (sq / 8 + 0.5f) * cell
                val layout = textMeasurer.measure(
                    AnnotatedString(chessGlyph(pc)),
                    glyphStyle.copy(color = if (pc.isUpperCase()) Color(0xFF1B1B1B) else Color(0xFFFAFAFA)),
                )
                drawText(
                    layout,
                    topLeft = Offset(cx - layout.size.width / 2f, cy - layout.size.height / 2f),
                )
            }
            // 叠加最上层：选中格高亮 + 描边环 + 合法落点圆点 / 吃子描环
            // Mea 在轮时不画选中叠加：残留的高亮/预览点盖在她的新局面上，
            // 看着就像「对手执棋时也选中了」（人测第 6 轮 #3）。
            val from = selected?.takeIf { host.playerCanMove() } ?: return@Canvas
            val ringWidth = 2.dp.toPx()
            val rect = Size(cell, cell)
            val topLeft = Offset(from % 8 * cell, from / 8 * cell)
            drawRect(highlight, topLeft = topLeft, size = rect)
            drawRect(
                selectBox,
                topLeft = topLeft,
                size = rect,
                style = Stroke(ringWidth, cap = StrokeCap.Round),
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
                        size = Size(cell - inset * 2, cell - inset * 2),
                        style = Stroke(ringWidth, cap = StrokeCap.Round),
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
