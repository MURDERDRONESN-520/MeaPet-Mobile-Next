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

"""DLC 模型包构建的公共库：校验素材、平铺打 zip。

拆包后形态（dlc-as-plain-import 步 8）：包内**只有模型文件**、平铺、无子目录；
不再写 ``dlc.json`` —— app 侧各家 ``importFromZip`` 按自家必需文件名过滤落盘，
「这是什么包」由文件本身决定，不靠声明（裁定要素②）。

各 build_*.py 只负责「这个包要哪几个文件 + 素材在哪」，公共逻辑全在这里。
"""
from __future__ import annotations

import os
import sys
import zipfile
from pathlib import Path


class BuildError(RuntimeError):
    """构建期错误（缺文件/契约不符），直接打印给人看，不吞。"""


def collect_sources(mapping: dict[str, Path]) -> list[tuple[Path, str]]:
    """
    校验每个目标文件名对应的源文件存在且非空，返回 [(源文件路径, zip 内文件名)]。

    mapping: {zip 内文件名 -> 源文件路径}。各脚本自己的 FILES 清单就是「必需项」——
    清单里的文件缺了，这里逐个报错，不会造出半套包。
    """
    out: list[tuple[Path, str]] = []
    for name, src in mapping.items():
        p = Path(src).expanduser()
        if not p.is_file():
            raise BuildError(f"素材不存在: {p}（要放进包里的 {name}）")
        if p.stat().st_size == 0:
            raise BuildError(f"素材为空: {p}")
        if "/" in name or "\\" in name:
            raise BuildError(f"zip 内文件名必须平铺（无子目录）: {name}")
        out.append((p, name))
    return out


def write_zip(
    out_path: Path,
    sources: list[tuple[Path, str]],
    *,
    overwrite: bool = True,
) -> Path:
    """平铺打 zip：各素材文件直接放根级，不写 manifest、无子目录。"""
    out_path = Path(out_path).expanduser()
    out_path.parent.mkdir(parents=True, exist_ok=True)
    if out_path.exists() and not overwrite:
        raise BuildError(f"输出文件已存在（--overwrite 可覆盖）: {out_path}")

    tmp = out_path.with_suffix(out_path.suffix + ".tmp")
    with zipfile.ZipFile(tmp, "w", compression=zipfile.ZIP_DEFLATED, compresslevel=6) as zf:
        for src, name in sources:
            zf.write(src, arcname=name)
    os.replace(tmp, out_path)
    return out_path


def verify_zip(zip_path: Path, expected_files: list[str]) -> list[str]:
    """打包后自检：读回条目，核对与预期文件一一对应（平铺、无子目录、无 manifest）。"""
    zip_path = Path(zip_path).expanduser()
    with zipfile.ZipFile(zip_path, "r") as zf:
        names = [n for n in zf.namelist() if not n.endswith("/")]
    if set(names) != set(expected_files):
        raise BuildError(
            f"包内条目与预期不符: 实际={sorted(names)} 预期={sorted(expected_files)}"
        )
    if "dlc.json" in names:
        raise BuildError("包内仍有 dlc.json —— app 已不读声明，别再写进去")
    return names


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


def finish(out_path: Path, sources: list[tuple[Path, str]], *, do_verify: bool = True) -> None:
    """统一的收尾输出 + 自检。"""
    expected = [n for _, n in sources]
    if do_verify:
        verify_zip(out_path, expected)
    size_mb = out_path.stat().st_size / 1024 / 1024
    print(f"OK  {out_path}  ({size_mb:.1f} MB)")
    print(f"    files={len(sources)}: {', '.join(expected)}")
    if size_mb > 600:
        print("    ⚠ 包体 >600MB：真机导入注意运存/lmkd（见提案 fa-screen-translate）", file=sys.stderr)


def die(msg: str) -> "NoReturn":  # type: ignore[valid-type]
    print(f"ERROR: {msg}", file=sys.stderr)
    raise SystemExit(2)
