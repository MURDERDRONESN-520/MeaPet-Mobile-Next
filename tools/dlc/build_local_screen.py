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

"""造 DLC-LocalScreen.zip（本地识屏包：PP-OCRv4 det/rec + SmolVLM-256M int8）。

默认素材路径（均可命令行覆盖）：
  PP-OCR:  ~/models/ppocr-v4-infer/{ch_PP-OCRv4_det_infer.onnx,ch_PP-OCRv4_rec_infer.onnx,ppocr_keys_v1.txt}
  SmolVLM: ~/models/smolvlm2-256m/onnx/{vision_encoder_int8.onnx,decoder_model_merged_int8.onnx,embed_tokens_int8.onnx}
  tokenizer: ~/models/smolvlm2-256m/tokenizer.json

用法::

    python tools/dlc/build_local_screen.py
    python tools/dlc/build_local_screen.py --ppocr-dir /path/to/ppocr --vlm-dir /path/to/vlm --out ~/deliver
"""
from __future__ import annotations

import argparse
from pathlib import Path

from dlc_common import (
    ID_LOCAL_SCREEN, add_common_args, build_manifest, collect_sources,
    default_out, die, finish, write_zip,
)

TITLE = "本地识屏包（PP-OCRv4 + SmolVLM-256M int8）"
ZIP_NAME = "DLC-LocalScreen.zip"

DEFAULT_PPOCR = Path("~/models/ppocr-v4-infer").expanduser()
DEFAULT_VLM = Path("~/models/smolvlm2-256m/onnx").expanduser()
DEFAULT_TOKENIZER = Path("~/models/smolvlm2-256m/tokenizer.json").expanduser()

PPOCR_FILES = ["ch_PP-OCRv4_det_infer.onnx", "ch_PP-OCRv4_rec_infer.onnx", "ppocr_keys_v1.txt"]
VLM_FILES = ["vision_encoder_int8.onnx", "decoder_model_merged_int8.onnx", "embed_tokens_int8.onnx"]


def main() -> None:
    ap = argparse.ArgumentParser(description=__doc__)
    ap.add_argument("--ppocr-dir", type=Path, default=DEFAULT_PPOCR, help="PP-OCR 素材目录")
    ap.add_argument("--vlm-dir", type=Path, default=DEFAULT_VLM, help="SmolVLM onnx 素材目录")
    ap.add_argument("--tokenizer", type=Path, default=DEFAULT_TOKENIZER, help="SmolVLM tokenizer.json")
    add_common_args(ap)
    args = ap.parse_args()

    mapping: dict[str, Path] = {}
    for name in PPOCR_FILES:
        mapping[name] = args.ppocr_dir.expanduser() / name
    for name in VLM_FILES:
        mapping[name] = args.vlm_dir.expanduser() / name
    mapping["tokenizer.json"] = args.tokenizer.expanduser()

    try:
        sources = collect_sources(mapping, ID_LOCAL_SCREEN)
        manifest = build_manifest(ID_LOCAL_SCREEN, TITLE, files=[n for _, n in sources])
    except Exception as e:
        die(str(e))
        return

    out = default_out(ZIP_NAME, args.out)
    write_zip(out, manifest, sources)
    finish(ID_LOCAL_SCREEN, out, manifest, do_verify=not args.no_verify)


if __name__ == "__main__":
    main()
