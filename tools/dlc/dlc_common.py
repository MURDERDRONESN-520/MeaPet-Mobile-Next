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

"""DLC 包构建的公共库：生成 dlc.json、校验素材、平铺打 zip。

对齐 app 侧 ``com.meapet.mobile.screen.dlc.DlcPackManager`` 的契约：
- zip 内**平铺**放 ``dlc.json`` + 各模型文件（无子目录）；
- ``dlc.json`` 字段：version(Int,必填) / id(String) / title(String) / files(List<String>) / capabilities(List<String>)；
- 读侧版本闸：``version <= DLC_MANIFEST_VERSION`` 才放行；未知 id 拒收；
- ``files`` 必须覆盖该包的必需文件（manifest 自身除外），否则 app 导入报"包内缺文件"。

各 build_*.py 只负责"声明这个包是什么 + 素材在哪"，公共逻辑全在这里。
"""
from __future__ import annotations

import json
import os
import sys
import zipfile
from pathlib import Path
from typing import Iterable

# 与 app 侧 DlcPackManager.DLC_MANIFEST_VERSION 保持一致
MANIFEST_VERSION = 1
MANIFEST_NAME = "dlc.json"

# 已知包 id（与 app 侧常量对齐）——写错 id 造出的包 app 会拒收
ID_LOCAL_SCREEN = "dlc-local-screen"
ID_EMBEDDING = "dlc-embedding"
ID_TOOLBOX = "dlc-toolbox"
ID_ASR = "dlc-asr"
ID_TRANSLATION = "dlc-translation"
KNOWN_IDS = {
    ID_LOCAL_SCREEN, ID_EMBEDDING, ID_TOOLBOX, ID_ASR, ID_TRANSLATION,
}

# 各包必需文件（与 app 侧 requiredByPack / ASR_REQUIRED_FILES 对齐）——校验用
REQUIRED_FILES: dict[str, list[str]] = {
    ID_LOCAL_SCREEN: [
        "ch_PP-OCRv4_det_infer.onnx", "ch_PP-OCRv4_rec_infer.onnx", "ppocr_keys_v1.txt",
        "vision_encoder_int8.onnx", "decoder_model_merged_int8.onnx",
        "embed_tokens_int8.onnx", "tokenizer.json",
    ],
    ID_EMBEDDING: ["model_int8.onnx", "tokenizer.json"],
    ID_TOOLBOX: [],  # 纯声明包，无模型文件
    ID_ASR: ["model.int8.onnx", "tokens.txt", "silero_vad.onnx"],
    ID_TRANSLATION: [
        "model_q4f16.onnx", "model_q4f16.onnx_data",
        "tokenizer.json", "config.json", "chat_template.jinja",
    ],
}


class BuildError(RuntimeError):
    """构建期错误（缺文件/契约不符），直接打印给人看，不吞。"""


def build_manifest(
    pack_id: str,
    title: str,
    files: Iterable[str],
    capabilities: Iterable[str] = (),
) -> dict:
    """构造 dlc.json 内容并做基本契约校验。"""
    if pack_id not in KNOWN_IDS:
        raise BuildError(
            f"未知包 id: {pack_id}（app 只认 {sorted(KNOWN_IDS)}）"
        )
    files = list(files)
    capabilities = list(capabilities)
    required = REQUIRED_FILES[pack_id]
    missing = [f for f in required if f not in files]
    if missing:
        raise BuildError(f"包 {pack_id} 的 files 缺必需项: {missing}（app 会拒收）")
    return {
        "version": MANIFEST_VERSION,
        "id": pack_id,
        "title": title,
        "files": files,
        "capabilities": capabilities,
    }


def collect_sources(
    mapping: dict[str, Path],
    pack_id: str,
) -> list[tuple[Path, str]]:
    """
    校验每个目标文件名对应的源文件存在且非空，返回 [(源文件路径, zip 内文件名)]。

    mapping: {zip 内文件名 -> 源文件路径}。只要求覆盖该包的必需文件；
    额外文件也允许（会一并打进包并写进 manifest.files）。
    """
    out: list[tuple[Path, str]] = []
    for name, src in mapping.items():
        p = Path(src).expanduser()
        if not p.is_file():
            raise BuildError(f"[{pack_id}] 源文件不存在: {p}（要放进包里的 {name}）")
        if p.stat().st_size == 0:
            raise BuildError(f"[{pack_id}] 源文件为空: {p}")
        out.append((p, name))
    required = REQUIRED_FILES[pack_id]
    have = set(mapping.keys())
    missing = [f for f in required if f not in have]
    if missing:
        raise BuildError(f"[{pack_id}] 素材映射缺必需项: {missing}")
    return out


def write_zip(
    out_path: Path,
    manifest: dict,
    sources: list[tuple[Path, str]],
    *,
    overwrite: bool = True,
) -> Path:
    """平铺打 zip：dlc.json 在最前，随后各素材文件（zip 内无子目录）。"""
    out_path = Path(out_path).expanduser()
    out_path.parent.mkdir(parents=True, exist_ok=True)
    if out_path.exists() and not overwrite:
        raise BuildError(f"输出文件已存在（--overwrite 可覆盖）: {out_path}")

    tmp = out_path.with_suffix(out_path.suffix + ".tmp")
    manifest_bytes = json.dumps(manifest, ensure_ascii=False, separators=(",", ":")).encode("utf-8")
    with zipfile.ZipFile(tmp, "w", compression=zipfile.ZIP_DEFLATED, compresslevel=6) as zf:
        zf.writestr(MANIFEST_NAME, manifest_bytes)
        for src, name in sources:
            # 目标是平铺：zip 内文件名不能有 '/'
            if "/" in name or "\\" in name:
                raise BuildError(f"zip 内文件名必须平铺（无子目录）: {name}")
            zf.write(src, arcname=name)
    os.replace(tmp, out_path)
    return out_path


def verify_zip(zip_path: Path) -> dict:
    """打包后自检：读回 dlc.json、核对 files 与实际条目一一对应、必需项齐全。"""
    zip_path = Path(zip_path).expanduser()
    with zipfile.ZipFile(zip_path, "r") as zf:
        names = [n for n in zf.namelist() if not n.endswith("/")]
        if MANIFEST_NAME not in names:
            raise BuildError(f"包内没有 {MANIFEST_NAME}")
        manifest = json.loads(zf.read(MANIFEST_NAME).decode("utf-8"))
    pack_id = manifest.get("id")
    files = manifest.get("files", [])
    entries = set(n for n in names if n != MANIFEST_NAME)
    if set(files) != entries:
        raise BuildError(
            f"manifest.files 与实际条目不符: 声明={sorted(files)} 实际={sorted(entries)}"
        )
    if not set(REQUIRED_FILES.get(pack_id, [])).issubset(entries):
        raise BuildError(f"包 {pack_id} 缺必需文件: {REQUIRED_FILES.get(pack_id)}")
    return manifest


def default_out(name: str, out_dir: Path | None = None) -> Path:
    """默认输出到 ~/models/MeaPet-DLC/<name>，可用 out_dir 覆盖。"""
    base = Path(out_dir).expanduser() if out_dir else Path("~/models/MeaPet-DLC").expanduser()
    return base / name


def add_common_args(parser) -> None:
    """各 build 脚本通用参数。"""
    parser.add_argument(
        "--out", type=Path, default=None,
        help="输出目录（默认 ~/models/MeaPet-DLC）",
    )
    parser.add_argument(
        "--overwrite", action="store_true", default=True,
        help="覆盖已存在的输出包（默认覆盖）",
    )
    parser.add_argument(
        "--no-verify", action="store_true",
        help="打包后不做自检读回（默认自检）",
    )


def finish(pack_id: str, out_path: Path, manifest: dict, *, do_verify: bool = True) -> None:
    """统一的收尾输出 + 自检。"""
    if do_verify:
        verify_zip(out_path)
    size_mb = out_path.stat().st_size / 1024 / 1024
    print(f"OK  {pack_id}  ->  {out_path}  ({size_mb:.1f} MB)")
    print(f"    manifest: files={len(manifest['files'])} capabilities={manifest.get('capabilities', [])}")
    if size_mb > 600:
        print("    ⚠ 包体 >600MB：真机导入注意运存/lmkd（见提案 fa-screen-translate）", file=sys.stderr)


def die(msg: str) -> "NoReturn":  # type: ignore[valid-type]
    print(f"ERROR: {msg}", file=sys.stderr)
    raise SystemExit(2)
