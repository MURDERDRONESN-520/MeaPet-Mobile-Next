#!/usr/bin/env bash
# Copyright 2026 FlexiAtom
#
# SPDX-License-Identifier: Apache-2.0
#
# Licensed under the Apache License, Version 2.0 (the "License");
# you may not use this file except in compliance with the License.
# You may obtain a copy of the License at
#
#     http://www.apache.org/licenses/LICENSE-2.0
#
# Unless required by applicable law or agreed to in writing, software
# distributed under the License is distributed on an "AS IS" BASIS,
# WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
# See the License for the specific language governing permissions and
# limitations under the License.

# 把 assets/voice/ 下的触摸语音递归原地重新编码为 Opus（.ogg）
# Linux/macOS 对偶版，与 tools/encode-voice-assets.ps1 同逻辑。
#
# 1.7.x 及更早版本的触摸语音是 32kHz 单声道 WAV（21 个文件共 2.7MB）。
# 1.8.0 起改为 Opus 48kHz 单声道 48kbps（共约 225KB，−92%），听感无明显损失。
# 原 WAV 已从仓库移除；需要重转时先从 git 历史取回，再运行本脚本：
#   git checkout v1.7.2 -- app/src/main/assets/voice
#
# 依赖带 libopus 的 ffmpeg（Linux: apt install ffmpeg / macOS: brew install ffmpeg），
# 默认从 PATH 查找，也可用 FFMPEG 环境变量指定完整路径：
#   FFMPEG=/path/to/ffmpeg tools/encode-voice-assets.sh
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
VOICE_ROOT="$ROOT/app/src/main/assets/voice"
FFMPEG="${FFMPEG:-ffmpeg}"

die() { echo "✖ $*" >&2; exit 1; }

command -v "$FFMPEG" >/dev/null 2>&1 || die "找不到 ffmpeg：$FFMPEG（需带 libopus）"

# 递归收集 .wav（含子目录，如 lower_left/ lower_right/），文件名含空格/中文故用数组。
WAVS=()
while IFS= read -r -d '' wav; do WAVS+=("$wav"); done < <(find "$VOICE_ROOT" -type f -iname '*.wav' -print0)
[[ ${#WAVS[@]} -gt 0 ]] || die "未找到 wav 文件：$VOICE_ROOT（原 WAV 已从仓库移除，见脚本说明）"

in_total=0
out_total=0
for wav in "${WAVS[@]}"; do
    out="${wav%.*}.ogg"
    "$FFMPEG" -y -hide_banner -loglevel error -i "$wav" \
        -c:a libopus -b:a 48k -ac 1 -ar 48000 -application audio "$out"
    [[ -f "$out" ]] || die "编码未产出文件：$out"

    in_size=$(stat -c%s "$wav")
    out_size=$(stat -c%s "$out")
    in_total=$((in_total + in_size))
    out_total=$((out_total + out_size))
    printf '%s  %d KB -> %d KB\n' "$(basename "$wav")" $((in_size / 1024)) $((out_size / 1024))
    rm -f "$wav"
done

printf '完成：%d 个文件，%d KB -> %d KB（节省 %.2f MB）\n' \
    "${#WAVS[@]}" $((in_total / 1024)) $((out_total / 1024)) \
    "$(awk "BEGIN{printf \"%.2f\", ($in_total - $out_total) / 1048576}")"
