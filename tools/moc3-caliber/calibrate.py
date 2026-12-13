#!/usr/bin/env python3
"""打印 moc3 口径单测三个变体的**脚本侧真值**（Moc3CaliberTest 断言的来源）。

为什么要有这个脚本：`Moc3CaliberTest` 在测试里现场构造变体（不把 6 MB 二进制塞进仓库）。
它断言的每个数字都得有个**独立口径**可核对 —— 否则"Kotlin 判出什么"只能自证。
这里的读数由 `moc3tool.py` 自己给出（人裁 2026-12-13「在转换上应完全以原脚本为准」）：
脚本认为某个变体判出什么、以及该变体与基准差几个字节，是同一次运行产出的。

默认只打印、不落盘。想留副本再给 --out-dir：
  python3 tools/moc3-caliber/calibrate.py [--out-dir DIR] [--tool PATH/to/moc3tool.py]
默认 --tool = /tmp/m3t/moc3tool.py；换机器时把自己那份 moc3tool.py 的路径传进来。

基准 = 出厂内置资产 app/src/main/assets/live2d/mea_live2d/mea.moc3
（2,091,520 字节 / MOC3 v5 / 148 网格 / 253 part / 113 形变器 / 168 参数）。
"""
import os
import struct
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.abspath(os.path.join(HERE, "..", ".."))
SRC = os.path.join(ROOT, "app/src/main/assets/live2d/mea_live2d/mea.moc3")

TOOL = "/tmp/m3t/moc3tool.py"
OUT_DIR = None
argv = sys.argv[1:]
i = 0
while i < len(argv):
    if argv[i] == "--tool":
        TOOL = argv[i + 1]; i += 2
    elif argv[i] == "--out-dir":
        OUT_DIR = argv[i + 1]; i += 2
    else:
        print("未知参数: %s（可用 --tool / --out-dir）" % argv[i]); sys.exit(2)

sys.path.insert(0, os.path.dirname(os.path.abspath(TOOL)))
import moc3tool as T  # noqa: E402

# 内置资产上 part 0 恰有 3 个成员（114/115/116）——旧 Kotlin 写法 `part >= 0`
# 给它们各多加 10 分的那三个网格。
TARGETS = (114, 115, 116)


def variant_bytes(raw, model, part_of, full_uv_rows):
    """part_of: {网格下标: 新 parent_part}；full_uv_rows: 把这些网格的 UV 前两端撑成 (0,0)/(1,1)。

    改法与 Moc3CaliberTest.variant() 一致：只碰 parent_part 槽和 uv.xys 里指定的两对端点。
    """
    b = bytearray(raw)
    off_pp = model.m.sec_offset("art_mesh.parent_part_indices")
    off_uv = model.m.sec_offset("uv.xys")
    for i, p in part_of.items():
        struct.pack_into("<i", b, off_pp + i * 4, p)
    for i in full_uv_rows:
        s = off_uv + model.uvb[i] * 4
        struct.pack_into("<ff", b, s, 0.0, 0.0)       # 第一个顶点
        struct.pack_into("<ff", b, s + 8, 1.0, 1.0)   # 第二个顶点 ⇒ uv 包围盒 1.0×1.0 ⇒ C 判据(+25)
    return bytes(b)


def report(model):
    prim, linked, cand = model.score()
    return dict(
        mesh=len(model.rows), part=len(model.pids), hidden=len(model.hidden()),
        prim=[(r["i"], r["id"], r["score"], r["why"]) for r in prim],
        linked=[(r["i"], r["id"], r["score"], r["why"]) for r in linked],
        cand=[(r["i"], r["id"], r["score"], r["why"]) for r in cand],
        focus=[(r["i"], r["part"], model.part_members[r["part"]], r["score"], r["why"])
               for r in model.rows if r["i"] in TARGETS],
    )


CASES = [
    # A：114 撑满 UV，parent_part 保持 0（成员数 3）
    #   脚本判 25 分、候选 0；旧 Kotlin 写法判 35 分、候选 1 ⇒ 钉"part 0 不加分"
    ("vA part0_fulluv", {}, [114]),
    # B：115 撑满 UV，parent_part 改 252（合法索引、成员数 1）
    #   脚本判 35 分、候选 1 ⇒ 对侧的闸：钉"合法孤立 part 该加分"，防把 F 改窄改过头
    ("vB part252_fulluv", {115: 252}, [115]),
    # C：116 撑满 UV，parent_part 改 500（越界，part 总数 253）
    #   脚本判 25 分、候选 0（脚本条件含 `part < len(part.ids)`）
    ("vC part500_fulluv", {116: 500}, [116]),
]


def main():
    raw = open(SRC, "rb").read()
    print("基准 %s" % SRC)
    base = report(T.Model(SRC))
    print("  基准读数: mesh=%d part=%d 主犯%d 连带%d 候选%d 已隐藏%d"
          % (base["mesh"], base["part"], len(base["prim"]), len(base["linked"]),
             len(base["cand"]), base["hidden"]))
    print("  基准 114/115/116 (i, part, 成员数, 分, 判据): %s" % base["focus"])

    if OUT_DIR:
        os.makedirs(OUT_DIR, exist_ok=True)

    for name, part_of, uv_rows in CASES:
        v = variant_bytes(raw, T.Model(SRC), part_of, uv_rows)
        diff = sum(1 for x, y in zip(raw, v) if x != y)
        print("\n%s" % name)
        print("  与基准不同的字节数: %d" % diff)
        if OUT_DIR:
            path = os.path.join(OUT_DIR, name.split()[0] + ".moc3")
            with open(path, "wb") as fh:
                fh.write(v)
            print("  已写副本: %s" % path)
        # moc3tool.Model 只收路径，故用临时文件走同一条解析路
        import tempfile
        with tempfile.NamedTemporaryFile(suffix=".moc3", delete=False) as tf:
            tf.write(v)
            tmp = tf.name
        try:
            r = report(T.Model(tmp))
        finally:
            os.unlink(tmp)
        print("  主犯 %d 连带 %d 候选 %d 已隐藏 %d"
              % (len(r["prim"]), len(r["linked"]), len(r["cand"]), r["hidden"]))
        print("  114/115/116: %s" % r["focus"])
        print("  候选: %s" % r["cand"])


if __name__ == "__main__":
    main()
