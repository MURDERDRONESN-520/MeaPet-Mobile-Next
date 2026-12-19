#!/usr/bin/env bash
# dlc-as-plain-import 的 A0 只读检查脚本（提案 §6 前提闸门）。
#
# 只读：只用 grep/find 读仓库，不写文件、不动 git 状态，可反复跑。
# 判的是「迁移做到哪一步」三档，不是「通过/不通过」：
#   未动   —— DLC 形态要素全部还在，新导入面全部没有
#   半途   —— 两边都有（例：DLC 页已删但 DLC_* 键还在）
#   完成   —— 判死侧全空 + 样板侧全部到位
# 退出码即档位：0=未动 1=半途 2=完成 3=前置失败（不在工作仓内）
#
# 用法：tools/dlc/check-migration.sh
# 基线用法：迁移开工前跑一次存读数，迁移后复跑对照（提案 §6）。

set -uo pipefail   # 故意不开 -e：探测类 grep 无匹配属正常，不得中止脚本

ROOT="$(git rev-parse --show-toplevel 2>/dev/null)" || {
  echo "FATAL: 不在 git 工作仓内"; exit 3
}
cd "$ROOT" || exit 3

SRC=app/src/main/java/com/meapet/mobile

# 命中总数；路径不存在或 grep 非零一律折成 0，不参与档位判定。
# 判死侧判的是**代码落点**：注释里追述「某键已删」不算还在（迁移越往后，这类追述越多，
# 不滤的话脚本永远读成半途）。注释行 = 以 // 或 KDoc 续行 * 或 <!-- 开头。
hits() {
  local pattern="$1"; shift
  local targets=() f
  for f in "$@"; do [ -e "$f" ] && targets+=("$f"); done
  [ ${#targets[@]} -eq 0 ] && { echo 0; return; }
  grep -hE "$pattern" "${targets[@]}" 2>/dev/null \
    | grep -vE '^[[:space:]]*(//|/\*|\*|<!--)' \
    | wc -l | awk '{print $1+0}'
}

dead_total=0 dead_left=0 alive_total=0 alive_ok=0

check_dead() { # 判死侧：完成后应消失
  local label="$1" pattern="$2"; shift 2
  local n; n="$(hits "$pattern" "$@")"; dead_total=$((dead_total+1))
  if [ "${n:-0}" -gt 0 ]; then dead_left=$((dead_left+1)); printf '  [还在] %-52s %s 处\n' "$label" "$n"
  else printf '  [已去] %-52s\n' "$label"; fi
}

check_alive() { # 样板侧：完成后必须存在
  local label="$1" pattern="$2"; shift 2
  local n; n="$(hits "$pattern" "$@")"; alive_total=$((alive_total+1))
  if [ "${n:-0}" -gt 0 ]; then alive_ok=$((alive_ok+1)); printf '  [在]   %-52s %s 处\n' "$label" "$n"
  else printf '  [缺]   %-52s\n' "$label"; fi
}

check_alive_each() { # 同上，但每个目标文件都要各自命中——只有一半算没到位
  # 用在「实现文件 + 页面挂载点」两处的场合：模型卡文件建了、页面却没挂，
  # 编译照样过（internal 未用不报错），聚合计数会把它读成「已到位」。
  local label="$1" pattern="$2"; shift 2
  local n total=0 miss=0 f
  alive_total=$((alive_total+1))
  for f in "$@"; do
    n="$(hits "$pattern" "$f")"; total=$((total + ${n:-0}))
    [ "${n:-0}" -gt 0 ] || miss=$((miss+1))
  done
  if [ "$miss" -eq 0 ] && [ "$total" -gt 0 ]; then
    alive_ok=$((alive_ok+1)); printf '  [在]   %-52s %s 处\n' "$label" "$total"
  else printf '  [缺]   %-52s（%d 个目标文件无命中）\n' "$label" "$miss"; fi
}

echo "=== A0 迁移读数 · dlc-as-plain-import ==="

# ---------- 判死侧 ----------
echo "[判死侧] DLC 形态两条构成要素在仓内的落点（要素①关闭后隐藏 / 要素②靠声明存在）"
check_dead "D1  SettingsKeys 的 DLC_* 键声明"        'DLC_[A-Z_]+_(ENABLED|IMPORTED)' "$SRC/settings/SettingsKeys.kt"
check_dead "D2  SettingsManager 的 isDlc*/setDlc*"   'fun (is|set)Dlc[A-Za-z]+' "$SRC/settings/SettingsManager.kt"
check_dead "D3  dlc.json 读侧容器 DlcPackManager"    'DlcPackManager|dlc\.json' "$SRC/screen/dlc/DlcPackManager.kt"
check_dead "D4  DLC 页本体（DlcScreen/DlcImportFab）" 'fun DlcScreen|DlcImportFab' "$SRC/ui/screen/settings/DlcSettings.kt"
check_dead "D5  SettingsPage.DLC 枚举与渲染"         'SettingsPage\.DLC' "$SRC/ui/screen/settings/SettingsScreen.kt"
check_dead "D6  识屏页 dlcLocalScreenEnabled 闸"     'dlcLocalScreenEnabled' "$SRC/ui/screen/settings/ScreenRecognitionSettings.kt"
check_dead "D7  派生装载态 dlcLocalPackLoadedByDefault" 'dlcLocalPackLoadedByDefault' "$SRC"
check_dead "D8  localOcrEffective 的 packLoaded 乘"  'localOcrEffective\(packLoaded' "$SRC/screen/ScreenRoute.kt"
check_dead "D9  菜单显隐受 toolbox imported/enabled" 'isDlcToolboxImported|isDlcToolboxEnabled' "$SRC/live2d/overlay"
check_dead "D10 ASR 按钮显隐受 isDlcAsrEnabled"      'isDlcAsrEnabled' "$SRC"
check_dead "D11 注册表 DLC 半（声明注册路径）"       'dlcEntries|registerToolboxCapabilities|markImported' "$SRC/screen/dlc/CapabilityRegistry.kt"
check_dead "D12 slash 预览里的 registry DLC 项"      'visibleSlashIds' "$SRC"
check_dead "D13 文案档 settings_screen_ocr_not_loaded" 'settings_screen_ocr_not_loaded' app/src/main/res
check_dead "D14 打包侧 build_toolbox.py 造声明包"    '.' tools/dlc/build_toolbox.py
check_dead "D15 三语 *dlc* 串"                       'name="[^"]*[Dd][Ll][Cc][^"]*"' app/src/main/res

# ---------- 地基（不变量：迁移全程必须都在，缺了是能力受损、不是进度问题） ----------
echo "[地基] 各家 importFromZip 必须始终在——容器层是叠加，剪容器不许剪掉各家实现"
inv_total=0 inv_ok=0
check_inv() {
  local label="$1" pattern="$2"; shift 2
  local n; n="$(hits "$pattern" "$@")"; inv_total=$((inv_total+1))
  if [ "${n:-0}" -gt 0 ]; then inv_ok=$((inv_ok+1)); printf '  [在]   %-52s %s 处\n' "$label" "$n"
  else printf '  [受损] %-52s\n' "$label"; fi
}
for m in PpOcrModelManager SmolVlmModelManager TtsModelManager TranslationModelManager EmbeddingModelManager AsrModelManager; do
  f="$(find "$SRC" -name "$m.kt" -print -quit 2>/dev/null)"
  check_inv "I1  $m.importFromZip" 'fun importFromZip' "${f:-}"
done

# ---------- 迁移增量（档位只由这两组算） ----------
echo "[迁移增量] 新导入面与新键"
check_alive "A2  识屏页导入入口（还原 a8109868 删掉的）" 'pickZip|importPpOcrModelZip|importSmolVlmModelZip' "$SRC/ui/screen/settings/ScreenRecognitionSettings.kt"
# 实现落在独立文件、挂载点在 SettingsScreen 对应分支。落点随人裁更新（2026-12-15）：
# ASR 归对话页（「ASR 应该归到对话」）、整屏翻译归小工具页（它是 Toolbox 的子项）。
check_alive_each "A3  ASR 模型卡落对话页（人裁 2026-12-15）" 'AsrModelCard|AsrSection' "$SRC/ui/screen/settings/AsrSettings.kt" "$SRC/ui/screen/settings/SettingsScreen.kt"
check_alive_each "A3b 翻译模型卡落小工具页（人裁 2026-12-15）" 'TranslationModelCard|TranslationSection' "$SRC/ui/screen/settings/TranslationSettings.kt" "$SRC/ui/screen/settings/ToolboxSettings.kt"
# 步 5 的挂载点同样在 SettingsScreen 的 CHAT 分支（挂 EmbeddingSection）
check_alive_each "A4  对话页嵌入模型卡（新做）"         'importEmbeddingModelZip|EmbeddingModelCard|EmbeddingSection' "$SRC/ui/screen/settings/ChatSettings.kt" "$SRC/ui/screen/settings/SettingsScreen.kt"
# \b 判据：DLC_EMBEDDING_ENABLED 里 EMBEDDING 前是 `_`（词字符）不构成边界，故不误判。
check_alive "A5  新键 ASR_MAIN_ENABLED"                 '\bASR_MAIN_ENABLED\b' "$SRC/settings/SettingsKeys.kt"
check_alive "A5  新键 EMBEDDING_ENABLED"                '\bEMBEDDING_ENABLED\b' "$SRC/settings/SettingsKeys.kt"
check_alive "A5  新键 TRANSLATION_ENABLED"              '\bTRANSLATION_ENABLED\b' "$SRC/settings/SettingsKeys.kt"
# 小工具功能开关（人裁 2026-12-15）：它是功能开关、不是被判死的装载开关，钉它键名恒在
check_alive "A5  功能开关 TOOLBOX_ENABLED"              '\bTOOLBOX_ENABLED\b' "$SRC/settings/SettingsKeys.kt"
check_alive "A5  五项独立开关 *_ENABLED"               'TOOLBOX_(OCR_COPY|OCR_READ_ALOUD|CLEAR_TRANSLATION|FPS)_ENABLED' "$SRC/settings/SettingsKeys.kt"
check_alive "A6  RETIRED_KEYS 含 DLC 旧名"              'dlc_[a-z_]+_(enabled|imported)' "$SRC/backup/SettingsWhitelist.kt"

# ---------- 档位 ----------
echo "=== 结论 ==="
if [ "$inv_ok" -ne "$inv_total" ]; then
  echo "地基受损：$((inv_total-inv_ok))/${inv_total} 家 importFromZip 找不到了——先修这个再谈进度"
fi
if [ "$dead_left" -eq 0 ] && [ "$alive_ok" -eq "$alive_total" ]; then
  echo "档位：完成（判死侧 0/${dead_total} 还在，增量侧 ${alive_ok}/${alive_total} 到位）"; exit 2
elif [ "$dead_left" -eq "$dead_total" ] && [ "$alive_ok" -eq 0 ]; then
  echo "档位：未动（判死侧 ${dead_left}/${dead_total} 全在，增量侧 0/${alive_total} 出现）"; exit 0
else
  echo "档位：半途（判死侧还剩 ${dead_left}/${dead_total}，增量侧 ${alive_ok}/${alive_total} 到位）"
  echo "  半途判读：已去的判死项与已到位的增量项须出自同一家，那一家才算闭环"
  exit 1
fi
