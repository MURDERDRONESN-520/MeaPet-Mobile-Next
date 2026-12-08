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

"""造 DLC-embedding.zip（语义嵌入包：Qwen3-Embedding-0.6B int8）。

默认素材路径（可命令行覆盖）：
  ~/models/Qwen/Qwen3-Embedding-0.6B-ONNX/{model_int8.onnx,tokenizer.json}

用法::

    python tools/dlc/build_embedding.py
    python tools/dlc/build_embedding.py --model-dir /path/to/embedding --out ~/deliver
"""
from __future__ import annotations

import argparse
from pathlib import Path

from dlc_common import (
    ID_EMBEDDING, add_common_args, build_manifest, collect_sources,
    default_out, die, finish, write_zip,
)

TITLE = "语义嵌入包（Qwen3-Embedding-0.6B int8）"
ZIP_NAME = "DLC-embedding.zip"
DEFAULT_MODEL_DIR = Path("~/models/Qwen/Qwen3-Embedding-0.6B-ONNX").expanduser()
FILES = ["model_int8.onnx", "tokenizer.json"]


def main() -> None:
    ap = argparse.ArgumentParser(description=__doc__)
    ap.add_argument("--model-dir", type=Path, default=DEFAULT_MODEL_DIR, help="嵌入模型素材目录")
    add_common_args(ap)
    args = ap.parse_args()

    mapping = {name: args.model_dir.expanduser() / name for name in FILES}
    try:
        sources = collect_sources(mapping, ID_EMBEDDING)
        manifest = build_manifest(ID_EMBEDDING, TITLE, files=[n for _, n in sources])
    except Exception as e:
        die(str(e))
        return

    out = default_out(ZIP_NAME, args.out)
    write_zip(out, manifest, sources)
    finish(ID_EMBEDDING, out, manifest, do_verify=not args.no_verify)


if __name__ == "__main__":
    main()
