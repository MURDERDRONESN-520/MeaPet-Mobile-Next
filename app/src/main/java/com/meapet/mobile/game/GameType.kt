package com.meapet.mobile.game

import androidx.annotation.StringRes
import com.meapet.mobile.R

/**
 * 第一批小游戏（人裁 2026-11-08：五子棋/象棋/飞行棋/围棋/国际象棋，完整做完）。
 *
 * 入口两路（人裁 2026-11-09）：主界面游戏组件点按、斜杠命令直接进入；
 * 组件 style 名与本枚举 lowercase 名一一对应（WidgetCatalog GAMES 类目）。
 *
 * label 走资源 id（i18n L3 批 B3a Variant.label 先例），显示点 stringResource。
 *
 * 这里原先还挂着一份 `slashName` 字面量，**没有任何读取点**，只是 `SlashCommand` 那五个常量的
 * 第二份拷贝——命令名改成英文时它不会报错，只会静静过期。删掉，命令字面只留 SlashCommand 一处。
 */
enum class GameType(@StringRes val labelRes: Int) {
    GOMOKU(R.string.game_type_gomoku),
    XIANGQI(R.string.game_type_xiangqi),
    LUDO(R.string.game_type_ludo),
    GO(R.string.game_type_go),
    CHESS(R.string.game_type_chess),
}
