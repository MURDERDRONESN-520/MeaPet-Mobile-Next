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

"""造 ocr-model-v1.zip（本地识字包：PP-OCRv4 det/rec + 字典，三件套）。

从原 ``DLC-LocalScreen.zip`` 拆出（dlc-as-plain-import 步 8）：只要 OCR 的用户
不再被迫搬 SmolVLM 那 251MB。旧合包仍可用——它含这 3 件，喂识字入口照样成。
包内平铺、无 dlc.json（app 侧按文件名认，不靠声明）。

默认素材路径（可命令行覆盖）：
  PP-OCR:  ~/models/ppocr-v4-infer/{ch_PP-OCRv4_det_infer.onnx,ch_PP-OCRv4_rec_infer.onnx,ppocr_keys_v1.txt}

用法::

    python tools/dlc/build_ocr.py
    python tools/dlc/build_ocr.py --ppocr-dir /path/to/ppocr --out ~/deliver
"""
from __future__ import annotations

import argparse
from pathlib import Path

from dlc_common import (
    add_common_args, collect_sources, default_out, die, finish, write_zip,
)

ZIP_NAME = "ocr-model-v1.zip"
DEFAULT_PPOCR = Path("~/models/ppocr-v4-infer").expanduser()

# 与 PpOcrModelManager.REQUIRED_MODEL_FILES 逐条对齐
FILES = ["ch_PP-OCRv4_det_infer.onnx", "ch_PP-OCRv4_rec_infer.onnx", "ppocr_keys_v1.txt"]


def main() -> None:
    ap = argparse.ArgumentParser(description=__doc__)
    ap.add_argument("--ppocr-dir", type=Path, default=DEFAULT_PPOCR, help="PP-OCR 素材目录")
    add_common_args(ap)
    args = ap.parse_args()

    base = args.ppocr_dir.expanduser()
    mapping = {name: base / name for name in FILES}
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
