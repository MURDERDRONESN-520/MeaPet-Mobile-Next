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

"""造 DLC-translation.zip（端侧翻译包：Hy-MT3-1.8B ONNX q4f16）。

注意 external data 文件名必须保留 HF 原始名 ``model_q4f16.onnx_data``——
改名会让 ORT 找不到权重（见提案 fa-screen-translate / reference/hy-mt3-onnx）。

默认素材路径（均可命令行覆盖）：
  根目录: ~/models/tencent/Hy-MT3-1.8B-ONNX/{tokenizer.json,config.json,chat_template.jinja}
  onnx/:  ~/models/tencent/Hy-MT3-1.8B-ONNX/onnx/{model_q4f16.onnx,model_q4f16.onnx_data}

用法::

    python tools/dlc/build_translation.py
    python tools/dlc/build_translation.py --model-dir /path/to/Hy-MT3-ONNX --out ~/deliver
"""
from __future__ import annotations

import argparse
from pathlib import Path

from dlc_common import (
    ID_TRANSLATION, add_common_args, build_manifest, collect_sources,
    default_out, die, finish, write_zip,
)

TITLE = "端侧翻译包（Hy-MT3-1.8B ONNX q4f16）"
ZIP_NAME = "DLC-translation.zip"
DEFAULT_MODEL_DIR = Path("~/models/tencent/Hy-MT3-1.8B-ONNX").expanduser()

ROOT_FILES = ["tokenizer.json", "config.json", "chat_template.jinja"]
ONNX_FILES = ["model_q4f16.onnx", "model_q4f16.onnx_data"]


def main() -> None:
    ap = argparse.ArgumentParser(description=__doc__)
    ap.add_argument("--model-dir", type=Path, default=DEFAULT_MODEL_DIR, help="Hy-MT3 ONNX 模型根目录")
    ap.add_argument("--onnx-dir", type=Path, default=None, help="onnx 权重目录（默认 <model-dir>/onnx）")
    add_common_args(ap)
    args = ap.parse_args()

    model_dir = args.model_dir.expanduser()
    onnx_dir = (args.onnx_dir or model_dir / "onnx").expanduser()

    mapping: dict[str, Path] = {}
    for name in ROOT_FILES:
        mapping[name] = model_dir / name
    for name in ONNX_FILES:
        mapping[name] = onnx_dir / name

    try:
        sources = collect_sources(mapping, ID_TRANSLATION)
        manifest = build_manifest(ID_TRANSLATION, TITLE, files=[n for _, n in sources])
    except Exception as e:
        die(str(e))
        return

    out = default_out(ZIP_NAME, args.out)
    write_zip(out, manifest, sources)
    finish(ID_TRANSLATION, out, manifest, do_verify=not args.no_verify)


if __name__ == "__main__":
    main()
