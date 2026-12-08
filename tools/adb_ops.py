#!/usr/bin/env python3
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

"""ADB 操作模块（adb-ops-module）：封装"看日志 + 读 AppData"，让 AI 不看屏幕也能操作。

作用：专门调用各种接口——当下给 AI 操作 APP 用，后续转为无障碍配套设施。
只做只读/抓取类操作（不做修改），输出结构化文本便于 AI 直接消费。

用法：
    python3 tools/adb_ops.py devices                    # 设备列表
    python3 tools/adb_ops.py log [tag] [--n N]           # logcat 抓取（可过滤 tag）
    python3 tools/adb_ops.py log-clear                   # 清 logcat
    python3 tools/adb_ops.py pref [key]                  # 读 DataStore（strings，结构化）
    python3 tools/adb_ops.py db <table> [--sql SELECT]   # 读 Room 表（sqlite3）
    python3 tools/adb_ops.py files <path>                # 读 app 内文本文件
    python3 tools/adb_ops.py tables                      # 列出 app 数据库所有表
"""
import argparse
import subprocess
import sys
import tempfile
import os

PKG = "com.meapet.mobile"
DATASTORE = "files/datastore/meapet_preferences.preferences_pb"
DB = "databases/meapet_chat.db"


def adb(*args, timeout=30):
    """跑 adb 命令，返回 stdout（失败抛 CalledProcessError 由上层处理）。"""
    return subprocess.run(["adb", *args], capture_output=True, text=True, timeout=timeout)


def require_device():
    r = adb("devices")
    lines = [l for l in r.stdout.splitlines() if "\tdevice" in l]
    if not lines:
        print("无设备（adb devices 无 device 行）")
        sys.exit(2)
    return lines[0].split("\t")[0]


def run_as(*cmd):
    """在 app 沙箱内跑命令。"""
    shell = " ".join(f"'{c}'" for c in cmd)
    return adb("shell", "run-as", PKG, "sh", "-c", shell)


def cmd_devices(_):
    print(adb("devices").stdout.strip())


def cmd_log_clear(_):
    adb("logcat", "-c")
    print("logcat cleared")


def cmd_log(a):
    args = ["logcat", "-d", "-t", str(a.n)]
    r = adb(*args, timeout=60)
    lines = r.stdout.splitlines()
    if a.tag:
        lines = [l for l in lines if a.tag.lower() in l.lower()]
    print("\n".join(lines[-a.n:]) if lines else "(no log)")


def cmd_pref(a):
    r = subprocess.run(
        ["adb", "exec-out", "run-as", PKG, "strings", DATASTORE],
        capture_output=True, timeout=60,
    )
    if r.returncode != 0:
        print(f"run-as 失败（包不可 debuggable?）: {r.stderr.decode(errors='replace').strip()}")
        return
    lines = r.stdout.decode(errors="replace").splitlines()
    if a.key:
        # 打印 key 及其后若干行（DataStore protobuf strings 常把值放下一行）
        for i, line in enumerate(lines):
            if a.key.lower() in line.lower():
                print("\n".join(lines[i:i + 3]))
        return
    print("\n".join(lines))


def read_db_bytes(remote_path):
    """用 exec-out run-as cat 把指定文件字节直接输出（不经 /sdcard 中转）。"""
    r = subprocess.run(["adb", "exec-out", "run-as", PKG, "cat", remote_path], capture_output=True, timeout=60)
    if r.returncode != 0 or not r.stdout:
        print(f"读取 {remote_path} 失败: {r.stderr.decode(errors='replace').strip()}")
        return None
    return r.stdout


def open_db():
    """返回 (connection, tempdir)；调用方用完需 cleanup tempdir。

    Room 默认 WAL 模式：新写入落在 <db>-wal 而非主库文件。只 cat 主库会读到过期快照
    （亲眼见过 request_attempts 显示 0 行，实际全在 -wal 里）。必须把 db/-wal/-shm
    三件套一起拉到同一临时目录，sqlite 连接时会自动重放 WAL。
    """
    import sqlite3
    d = tempfile.mkdtemp()
    local = os.path.join(d, "chat.db")
    data = read_db_bytes(DB)
    if data is None:
        import shutil
        shutil.rmtree(d, ignore_errors=True)
        return None, None
    with open(local, "wb") as f:
        f.write(data)
    # WAL 与 SHM 可能不存在（应用已干净关闭并 checkpoint），缺失就跳过
    for suffix in ("-wal", "-shm"):
        extra = read_db_bytes(DB + suffix)
        if extra:
            with open(local + suffix, "wb") as f:
                f.write(extra)
    return sqlite3.connect(local), d


def cmd_tables(_):
    con, d = open_db()
    if not con:
        return
    for (name,) in con.execute("SELECT name FROM sqlite_master WHERE type='table' ORDER BY name"):
        cnt = con.execute(f'SELECT COUNT(*) FROM "{name}"').fetchone()[0]
        print(f"{name}: {cnt} rows")
    con.close()
    import shutil
    shutil.rmtree(d, ignore_errors=True)


def cmd_db(a):
    con, d = open_db()
    if not con:
        return
    sql = a.sql or f'SELECT * FROM "{a.table}" ORDER BY rowid DESC LIMIT 20'
    try:
        cur = con.execute(sql)
        cols = [c[0] for c in cur.description]
        print(" | ".join(cols))
        for row in cur.fetchall():
            print(" | ".join("" if v is None else str(v)[:120] for v in row))
    except Exception as e:
        print(f"SQL 失败: {e}")
    finally:
        con.close()
        import shutil
        shutil.rmtree(d, ignore_errors=True)


def cmd_files(a):
    r = run_as("cat", a.path)
    print(r.stdout if r.returncode == 0 else f"读取失败: {r.stderr.strip()}")


def main():
    p = argparse.ArgumentParser(description="ADB 操作模块")
    sub = p.add_subparsers(dest="cmd", required=True)
    sub.add_parser("devices").set_defaults(fn=cmd_devices)
    sub.add_parser("log-clear").set_defaults(fn=cmd_log_clear)
    lg = sub.add_parser("log")
    lg.add_argument("tag", nargs="?", default="")
    lg.add_argument("--n", type=int, default=200)
    lg.set_defaults(fn=cmd_log)
    pf = sub.add_parser("pref")
    pf.add_argument("key", nargs="?", default="")
    pf.set_defaults(fn=cmd_pref)
    sub.add_parser("tables").set_defaults(fn=cmd_tables)
    db = sub.add_parser("db")
    db.add_argument("table", nargs="?", default="")
    db.add_argument("--sql", default="")
    db.set_defaults(fn=cmd_db)
    fl = sub.add_parser("files")
    fl.add_argument("path")
    fl.set_defaults(fn=cmd_files)
    a = p.parse_args()
    require_device()
    a.fn(a)


if __name__ == "__main__":
    main()
