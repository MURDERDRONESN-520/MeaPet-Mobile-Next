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

"""造 DLC-asr.zip（端侧语音识别包：Paraformer + VAD 三件套）。

本机可能没有现成素材（fa-asr 收口时模型在测试机上导入过），默认路径给一个
常见位置，找不到时用 --model-dir 指向实际素材目录。

必需文件（zip 内平铺）：
  model.int8.onnx / tokens.txt / silero_vad.onnx

用法::

    python tools/dlc/build_asr.py --model-dir ~/clone/xxx/asr-model
    python tools/dlc/build_asr.py --model-int8 /p/model.int8.onnx --tokens /p/tokens.txt --vad /p/silero_vad.onnx
"""
from __future__ import annotations

import argparse
from pathlib import Path

from dlc_common import (
    ID_ASR, add_common_args, build_manifest, collect_sources,
    default_out, die, finish, write_zip,
)

TITLE = "端侧语音识别包（Paraformer-zh-small + Silero VAD）"
ZIP_NAME = "DLC-asr.zip"
DEFAULT_MODEL_DIR = Path("~/models/MeaPet-DLC/asr-src").expanduser()
FILES = ["model.int8.onnx", "tokens.txt", "silero_vad.onnx"]


def main() -> None:
    ap = argparse.ArgumentParser(description=__doc__)
    ap.add_argument("--model-dir", type=Path, default=DEFAULT_MODEL_DIR, help="三件套所在目录（作为各文件默认前缀）")
    ap.add_argument("--model-int8", type=Path, default=None, help="model.int8.onnx 路径（覆盖 --model-dir）")
    ap.add_argument("--tokens", type=Path, default=None, help="tokens.txt 路径（覆盖 --model-dir）")
    ap.add_argument("--vad", type=Path, default=None, help="silero_vad.onnx 路径（覆盖 --model-dir）")
    add_common_args(ap)
    args = ap.parse_args()

    base = args.model_dir.expanduser()
    mapping = {
        "model.int8.onnx": (args.model_int8 or base / "model.int8.onnx").expanduser(),
        "tokens.txt": (args.tokens or base / "tokens.txt").expanduser(),
        "silero_vad.onnx": (args.vad or base / "silero_vad.onnx").expanduser(),
    }

    try:
        sources = collect_sources(mapping, ID_ASR)
        manifest = build_manifest(ID_ASR, TITLE, files=[n for _, n in sources])
    except Exception as e:
        die(str(e))
        return

    out = default_out(ZIP_NAME, args.out)
    write_zip(out, manifest, sources)
    finish(ID_ASR, out, manifest, do_verify=not args.no_verify)


if __name__ == "__main__":
    main()
