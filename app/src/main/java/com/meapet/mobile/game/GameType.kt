package com.meapet.mobile.game

/**
 * 第一批小游戏（人裁 2026-11-08：五子棋/象棋/飞行棋/围棋/国际象棋，完整做完）。
 *
 * 入口两路（人裁 2026-11-09）：主界面游戏组件点按、斜杠命令直接进入；
 * 组件 style 名与本枚举 lowercase 名一一对应（WidgetCatalog GAMES 类目）。
 */
enum class GameType(val label: String, val slashName: String) {
    GOMOKU("五子棋", "/五子棋"),
    XIANGQI("象棋", "/象棋"),
    LUDO("飞行棋", "/飞行棋"),
    GO("围棋", "/围棋"),
    CHESS("国际象棋", "/国际象棋"),
}
