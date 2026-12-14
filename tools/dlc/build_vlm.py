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

"""造 vision-model-v1.zip（本地识图包：SmolVLM-256M int8 四件套）。

从原 ``DLC-LocalScreen.zip`` 拆出（dlc-as-plain-import 步 8）：识字用户不必再搬这 251MB。
旧合包仍可用——它含这 4 件，喂识图入口照样成；新 OCR 包喂识图入口则缺 4 件，
按定 3 报「这个 zip 不是本地识图模型包，缺：…」。包内平铺、无 dlc.json。

默认素材路径（可命令行覆盖）：
  SmolVLM: ~/models/smolvlm2-256m/onnx/{vision_encoder_int8.onnx,decoder_model_merged_int8.onnx,embed_tokens_int8.onnx}
  tokenizer: ~/models/smolvlm2-256m/tokenizer.json

用法::

    python tools/dlc/build_vlm.py
    python tools/dlc/build_vlm.py --vlm-dir /path/to/vlm --tokenizer /path/to/tokenizer.json --out ~/deliver
"""
from __future__ import annotations

import argparse
from pathlib import Path

from dlc_common import (
    add_common_args, collect_sources, default_out, die, finish, write_zip,
)

ZIP_NAME = "vision-model-v1.zip"
DEFAULT_VLM = Path("~/models/smolvlm2-256m/onnx").expanduser()
DEFAULT_TOKENIZER = Path("~/models/smolvlm2-256m/tokenizer.json").expanduser()

# 与 SmolVlmModelManager.REQUIRED_MODEL_FILES 逐条对齐（含 tokenizer.json）
FILES = ["vision_encoder_int8.onnx", "decoder_model_merged_int8.onnx", "embed_tokens_int8.onnx", "tokenizer.json"]
ENCODER_FILES = FILES[:3]


def main() -> None:
    ap = argparse.ArgumentParser(description=__doc__)
    ap.add_argument("--vlm-dir", type=Path, default=DEFAULT_VLM, help="SmolVLM onnx 素材目录")
    ap.add_argument("--tokenizer", type=Path, default=DEFAULT_TOKENIZER, help="tokenizer.json")
    add_common_args(ap)
    args = ap.parse_args()

    base = args.vlm_dir.expanduser()
    mapping: dict[str, Path] = {name: base / name for name in ENCODER_FILES}
    mapping["tokenizer.json"] = args.tokenizer.expanduser()
    try:
        sources = collect_sources(mapping)
    except Exception as e:
        die(str(e))
        return

    out = default_out(ZIP_NAME, args.out)
    write_zip(out, sources)
    finish(out, sources, do_verify=not args.no_verify)


if __name__ == "__main__":
    main()
