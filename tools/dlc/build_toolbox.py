#!/usr/bin/env python3
# -*- coding: utf-8 -*-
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

"""造 DLC-Toolbox.zip（小工具声明包：无模型文件，只有 capabilities）。

app 侧只认 ToolboxCapabilities.KNOWN 里登记的 id，且能力项必须在本包的
capabilities 里声明才会显示。本脚本默认声明全部五项（含新增的清空翻译贴图与 FPS读数）。

用法::

    python tools/dlc/build_toolbox.py
    python tools/dlc/build_toolbox.py --capabilities toolbox:screen-translate,toolbox:clear-translation
    python tools/dlc/build_toolbox.py --out ~/deliver
"""
from __future__ import annotations

import argparse
from pathlib import Path

from dlc_common import (
    ID_TOOLBOX, add_common_args, build_manifest, default_out,
    die, finish, write_zip,
)

# app 侧 ToolboxCapabilities.KNOWN 的全部 id；默认全声明，保证小工具行完整
DEFAULT_CAPABILITIES = [
    "toolbox:ocr-copy",
    "toolbox:ocr-read-aloud",
    "toolbox:screen-translate",
    "toolbox:clear-translation",  # fa-screen-translate 配套：清空译文贴图
    "toolbox:fps-overlay",        # fps-overlay-dlc：点击 toggle 品红数字悬浮窗
]
KNOWN_CAPABILITIES = set(DEFAULT_CAPABILITIES)

TITLE = "小工具（OCR复制/OCR朗读/整屏翻译/清空翻译贴图/FPS读数）"
ZIP_NAME = "DLC-Toolbox.zip"


def main() -> None:
    ap = argparse.ArgumentParser(description=__doc__)
    ap.add_argument(
        "--capabilities", type=str, default=None,
        help="逗号分隔的 capabilities（默认全部五项）；只认 app 已知的 id",
    )
    add_common_args(ap)
    args = ap.parse_args()

    caps = (
        [c.strip() for c in args.capabilities.split(",") if c.strip()]
        if args.capabilities else list(DEFAULT_CAPABILITIES)
    )
    unknown = [c for c in caps if c not in KNOWN_CAPABILITIES]
    if unknown:
        die(f"未知 capability（app 侧 ToolboxCapabilities.KNOWN 不认）: {unknown}")

    # 声明包：files 为空，素材列表为空
    manifest = build_manifest(ID_TOOLBOX, TITLE, files=[], capabilities=caps)
    out = default_out(ZIP_NAME, args.out)
    write_zip(out, manifest, sources=[])
    finish(ID_TOOLBOX, out, manifest, do_verify=not args.no_verify)


if __name__ == "__main__":
    main()
