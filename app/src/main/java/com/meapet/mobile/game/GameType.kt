package com.meapet.mobile.game

import androidx.annotation.StringRes
import com.meapet.mobile.R

/**
 * 第一批小游戏（人裁 2026-11-08：五子棋/象棋/飞行棋/围棋/国际象棋，完整做完）。
 *
 * 入口两路（人裁 2026-11-09）：主界面游戏组件点按、斜杠命令直接进入；
 * 组件 style 名与本枚举 lowercase 名一一对应（WidgetCatalog GAMES 类目）。
 *
 * label 走资源 id（i18n L3 批 B3a Variant.label 先例），显示点 stringResource；
 * slashName 是命令字面，不迁（同 B1 `compact` 口径）。
 */
enum class GameType(@StringRes val labelRes: Int, val slashName: String) {
    GOMOKU(R.string.game_type_gomoku, "/五子棋"),
    XIANGQI(R.string.game_type_xiangqi, "/象棋"),
    LUDO(R.string.game_type_ludo, "/飞行棋"),
    GO(R.string.game_type_go, "/围棋"),
    CHESS(R.string.game_type_chess, "/国际象棋"),
}
