#!/usr/bin/env python3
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

"""widget-appearance-tuning 反证⑤的可算半边：各背景透明度档的文字对比度。

渲染侧口径（WidgetLayer.kt:271、:266）：
    底色 = colorScheme.surface.copy(alpha = 用户选的透明度)
    正文 = onSurface（未显式给色的 Text 走 LocalContentColor）

透明度 < 1 时底色是**半透明**，实际看到的颜色是它与壁纸（Live2D / 背景图）的合成。
所以「透明度档是否可用」不是单看 surface↔onSurface 这一对，而是看合成后还剩多少对比度。

本脚本取**两个极端壁纸**（纯黑 / 纯白）与**最坏预设**做取证：
  composited = alpha * surface + (1 - alpha) * wallpaper   （sRGB 编码空间，与 Compose Color 语义一致）
WCAG 函数复用 tools/contrast_check.py，不另算一套。

退出码非 0 = 有档位在最坏情况下正文低于 4.5:1。
"""
import sys
import os

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from contrast_check import SEEDS, rgb, lighten, darken, contrast, WCAG_BODY

ALPHAS = [1.0, 0.82, 0.5, 0.2, 0.0]
WALLPAPERS = {"白底壁纸": (1.0, 1.0, 1.0), "黑底壁纸": (0.0, 0.0, 0.0)}

# Color.kt 的 surface/onSurface 推导（脚本里复刻，contrast_check.py 的字典只管聊天气泡四对）
LIGHT_BG = rgb(0xF8F8F8)
DARK_BG = rgb(0x1A1A1A)


def surface_pair(mode, seed):
    """返回该模式下的 (surface, onSurface)，公式对齐 Color.kt 的 lightScheme / darkScheme。"""
    if mode == "浅色":
        tinted = tuple(bg * 0.85 + s * 0.15 for bg, s in zip(LIGHT_BG, seed))
        return tinted, darken(seed, 0.5)
    sp = lighten(seed, 0.5)
    tinted = tuple(bg * 0.85 + s * 0.15 for bg, s in zip(DARK_BG, sp))
    return tinted, lighten(sp, 0.55)


def composite(fg_bg, wallpaper, alpha):
    return tuple(alpha * c + (1 - alpha) * w for c, w in zip(fg_bg, wallpaper))


def main() -> int:
    failures = []
    for mode in ("浅色", "深色"):
        surface, on_surface = surface_pair(mode, rgb(0x6A7A8A))  # 钢蓝：全预设里前景最弱的一族，作保守代表
        print(f"\n{mode}模式 · 代表预设 = 钢蓝 steel（正文需 ≥{WCAG_BODY}:1）")
        print("-" * 78)
        print(f"{'透明度档':<10}" + "".join(f"{name:>18}" for name in WALLPAPERS))
        for a in ALPHAS:
            row = f"{int(a * 100):>6}%   "
            for name, wp in WALLPAPERS.items():
                cr = contrast(on_surface, composite(surface, wp, a))
                ok = cr >= WCAG_BODY
                if not ok:
                    failures.append(f"{mode}/alpha={a}/{name} = {cr:.2f}:1")
                row += f"{cr:>13.2f}{'✓' if ok else '✗':>4}"
            print(row)

    print(f"\n12 套预设逐一核对（透明度 {ALPHAS} × 两种极端壁纸）")
    print("-" * 78)
    worst = {}
    for mode in ("浅色", "深色"):
        for preset, hexv in SEEDS.items():
            surface, on_surface = surface_pair(mode, rgb(hexv))
            for a in ALPHAS:
                for name, wp in WALLPAPERS.items():
                    cr = contrast(on_surface, composite(surface, wp, a))
                    if cr >= WCAG_BODY:
                        continue
                    prev = worst.get(a)
                    if prev is None or cr < prev[1]:
                        worst[a] = (f"{mode}/{preset}/{name}", cr)
    for a in ALPHAS:
        if a in worst:
            where, cr = worst[a]
            print(f"  {int(a*100):>4}%  最坏 {cr:5.2f}:1  {where}")
        else:
            print(f"  {int(a*100):>4}%  全部达标")
    print("  0% 档即文字直接落在壁纸上：对比度完全由壁纸决定，这是「全透明」的固有语义，不是档位缺陷。")

    if failures:
        print(f"\n严格判据（代表预设）未达标 {len(failures)} 项")
        return 1
    print("\n代表预设全部达标")
    return 0


if __name__ == "__main__":
    sys.exit(main())



if __name__ == "__main__":
    sys.exit(main())
