#!/usr/bin/env python3
"""从 pi-ai 固化 catalog（npm 包）生成内置模型 catalog（5 字段裁剪）。

用途：供应商页「获取模型列表」采纳模型时，按 id 预填 name/contextWindow/maxOutput/input。

数据源（关键）：@earendil-works/pi-ai@1.3.0 的 dist/providers/data/*.json（42 个 provider，
1.1MB）——这是 pi-ai 构建时从 models.dev v2 固化并经过 nvidia.ts 的 include/map/id 规范化后的
**最终 catalog**，正是 DSH 页面预填的来源。不是 models.dev 原始 TOML（id 匹配不上）。

获取：npm pack @earendil-works/pi-ai@1.3.0 --registry https://registry.npmmirror.com
      tar -xzf earendil-works-pi-ai-1.3.0.tgz -C ~/clone/pi-ai-pkg
用法：python3 tools/gen-model-catalog.py <pi-ai-pkg/package/dist/providers/data 路径>

裁剪规则（人裁 2026-11-28「5 字段全量」）：只留 id/name/context/output/input。
1150 个 chat 模型，约 136KB。
"""
import json
import os
import sys

SRC = sys.argv[1] if len(sys.argv) > 1 else "/home/flexiatom/clone/pi-ai-pkg/package/dist/providers/data"
OUT = "app/src/main/assets/model_catalog/models.dev.json"


def main():
    out = {}
    for fn in sorted(os.listdir(SRC)):
        if not fn.endswith(".json") or ".manifest" in fn:
            continue
        with open(os.path.join(SRC, fn), encoding="utf-8") as f:
            data = json.load(f)
        for _api, models in data.items():
            if not isinstance(models, dict):
                continue
            for key, m in models.items():
                if not key.startswith("chat:"):  # 只取 chat 模型
                    continue
                mid = m.get("id") or key[5:]
                if mid in out:
                    continue
                inputs = []
                for x in m.get("input", []):
                    if x == "text" and "text" not in inputs:
                        inputs.append("text")
                    elif isinstance(x, str) and x.startswith("image") and "image" not in inputs:
                        inputs.append("image")
                out[mid] = {
                    "id": mid,
                    "name": m.get("name", mid),
                    "context": m.get("contextWindow"),
                    "output": m.get("maxTokens"),
                    "input": inputs,
                }
    os.makedirs(os.path.dirname(OUT), exist_ok=True)
    with open(OUT, "w", encoding="utf-8") as f:
        json.dump(list(out.values()), f, ensure_ascii=False, separators=(",", ":"))
    print(f"written {OUT}: {len(out)} models, {os.path.getsize(OUT)} bytes")


if __name__ == "__main__":
    main()
