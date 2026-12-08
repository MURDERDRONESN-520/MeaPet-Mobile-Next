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
"""按逐文件作者归属添加许可证头（见仓库根 LICENSE 的双许可证边界）。

规则：
- 纯 FlexiAtom 文件 → Apache-2.0 头（完整文本 + SPDX）
- 含任何其它贡献者 → MIT 头（完整文本 + SPDX，版权行按实际作者逐行列出）
- 作者来自 ``git log --follow`` 的 author email 与 ``Co-Authored-By`` 署名
- 第三方组件（NOTICE.md 列出）跳过——它们有独立许可证，加我方头会是虚假声明
- 已有 SPDX / 许可证头的文件跳过（幂等，可重复运行）

用法（在仓库根或任意子目录）：
    python3 tools/license_headers.py            # 实际应用
    python3 tools/license_headers.py --dry-run  # 只报告将要改的文件

判定依据与迁移动机见 LICENSE、NOTICE.md 与 tag ``pre-apache-2.0`` 的 message。
"""

import argparse
import json
import re
import subprocess
import sys
from pathlib import Path

# 邮箱 → 规范署名。llz12 与 llz121517 是同一人（同邮箱），归并到 llz121517。
AUTHOR_NAMES = {
    '3685587367@qq.com': 'FlexiAtom',
    'llz1234562022@outlook.com': 'llz121517',
    'wybtgrw@outlook.com': 'furina315',
    '3299332656@qq.com': '白喵喵喵喵',
    '3796760235@qq.com': 'MuXue',
}
SELF = 'FlexiAtom'
# 版权行顺序：上游原作者在前，FlexiAtom 居中，其余按加入贡献的时间
AUTHOR_ORDER = ['llz121517', 'FlexiAtom', 'furina315', '白喵喵喵喵', 'MuXue']

# 代码与构建脚本源文件；md/json/txt 是数据/文档，加注释头会破坏内容，不覆盖。
SOURCE_SUFFIXES = ('.kt', '.java', '.xml', '.kts', '.properties', '.pro',
                   '.py', '.sh', '.ps1', '.mjs', '.toml')
HASH_COMMENT_SUFFIXES = ('.py', '.sh', '.ps1', '.toml', '.properties', '.pro')
HEAD_MARKERS = ('SPDX-License-Identifier', 'Licensed under the Apache License',
                'Permission is hereby granted', 'Copyright (c) 2026', 'Copyright 2026')

APACHE_BODY = """Licensed under the Apache License, Version 2.0 (the "License");
you may not use this file except in compliance with the License.
You may obtain a copy of the License at

    http://www.apache.org/licenses/LICENSE-2.0

Unless required by applicable law or agreed to in writing, software
distributed under the License is distributed on an "AS IS" BASIS,
WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
See the License for the specific language governing permissions and
limitations under the License."""

MIT_BODY = """Permission is hereby granted, free of charge, to any person obtaining a copy
of this software and associated documentation files (the "Software"), to deal
in the Software without restriction, including without limitation the rights
to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
copies of the Software, and to permit persons to whom the Software is
furnished to do so, subject to the following conditions:

The above copyright notice and this permission notice shall be included in all
copies or substantial portions of the Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
SOFTWARE."""


def repo_root() -> Path:
    """从脚本自身位置定位仓库根（tools/ 的上一级）。"""
    return Path(__file__).resolve().parent.parent


def git(*args: str, cwd: Path) -> str:
    return subprocess.check_output(['git', *args], cwd=cwd, text=True,
                                   stderr=subprocess.DEVNULL)


def is_third_party(rel: str) -> bool:
    """NOTICE.md 声明的第三方组件——加我方头会构成虚假版权声明。"""
    return (rel.startswith('app/src/main/java/com/live2d/')
            or rel.startswith('app/src/main/assets/')
            or bool(re.match(r'app/src/main/res/drawable/ic_.*\.xml$', rel))
            or rel.startswith('tools/tts/vendor/'))


def authors_of(rel: str, cwd: Path) -> list[str]:
    """逐文件取作者署名集合（author email + Co-Authored-By trailer）。"""
    emails = set(git('log', '--follow', '--format=%ae', '--', rel, cwd=cwd).split())
    body = git('log', '--follow', '--format=%b%x00', '--', rel, cwd=cwd)
    for record in body.split('\0'):
        for line in record.splitlines():
            m = re.match(r'^co-authored-by:\s*[^<]*<([^>]+)>', line, re.I)
            if m:
                emails.add(m.group(1).strip().lower())
    names = set()
    for email in emails:
        email = email.strip().lower()
        if email in AUTHOR_NAMES:
            names.add(AUTHOR_NAMES[email])
        elif email:
            print(f'警告：{rel} 出现未登记作者邮箱 {email}，按 MIT 处理并保留署名',
                  file=sys.stderr)
            names.add(email)
    return [n for n in AUTHOR_ORDER if n in names] or sorted(names)


def header_for(names: list[str], rel: str) -> str:
    if names == [SELF]:
        spdx, body = 'Apache-2.0', APACHE_BODY
        copyright_lines = [f'Copyright 2026 {SELF}']
    else:
        spdx, body = 'MIT', MIT_BODY
        copyright_lines = [f'Copyright (c) 2026 {n}' for n in names]
    # 许可证正文是多行文本：逐行展开后再加注释前缀，
    # 否则续行会裸在注释外（.pro/.properties 里裸行会被当配置项）。
    lines = (copyright_lines + ['', f'SPDX-License-Identifier: {spdx}', '']
             + body.splitlines())
    if rel.endswith(HASH_COMMENT_SUFFIXES):
        return '\n'.join('# ' + s if s else '#' for s in lines) + '\n\n'
    prefix, suffix = ('<!--', '-->') if rel.endswith('.xml') else ('/*', '*/')
    if rel.endswith('.xml'):
        body_lines = [s for s in lines]  # XML 注释不需要 '*' 前缀
        return prefix + '\n' + '\n'.join(body_lines) + '\n' + suffix + '\n\n'
    return (prefix + '\n'
            + '\n'.join(' * ' + s if s else ' *' for s in lines)
            + '\n' + suffix + '\n\n')


def apply_header(path: Path, names: list[str], rel: str, dry_run: bool) -> bool:
    src = path.read_text(encoding='utf-8')
    if any(k in src[:2000] for k in HEAD_MARKERS):
        return False
    head = ''
    if rel.endswith('.xml') and src.lstrip().startswith('<?xml'):
        decl_end = src.index('?>') + 2
        head, src = src[:decl_end].strip() + '\n', src[decl_end:].lstrip('\n')
    else:
        src = src.lstrip('\ufeff')
        # shebang 必须第一行；coding 声明必须在前两行——两者都要留在许可证头之前。
        # 无 shebang 时 coding 声明原本就在第 1 行，同样要保留。
        lines = src.split('\n', 2)
        head = ''
        if src.startswith('#!'):
            head = lines[0] + '\n'
            lines = lines[1:]
        if lines and 'coding' in lines[0] and lines[0].strip().startswith('#'):
            head += lines[0] + '\n'
            src = lines[1].lstrip('\n') if len(lines) > 1 else ''
        else:
            src = '\n'.join(lines).lstrip('\n')
    if not dry_run:
        path.write_text(head + header_for(names, rel) + src, encoding='utf-8')
    return True


def main() -> int:
    ap = argparse.ArgumentParser(description=__doc__)
    ap.add_argument('--dry-run', action='store_true', help='只报告要改的文件，不写入')
    args = ap.parse_args()
    root = repo_root()
    files = [f for f in git('ls-files', cwd=root).split()
             if f.endswith(SOURCE_SUFFIXES) and not is_third_party(f)]

    changed, skipped, apache, mit = [], [], 0, 0
    mapping = {}
    for rel in files:
        names = authors_of(rel, root)
        mapping[rel] = names
        if names == [SELF]:
            apache += 1
        else:
            mit += 1
        if apply_header(root / rel, names, rel, args.dry_run):
            changed.append(rel)
        else:
            skipped.append(rel)

    print(json.dumps({
        'total': len(files), 'apache': apache, 'mit': mit,
        'changed': len(changed), 'already_headered': len(skipped),
        'dry_run': args.dry_run,
    }, ensure_ascii=False, indent=2))
    return 0


if __name__ == '__main__':
    sys.exit(main())
