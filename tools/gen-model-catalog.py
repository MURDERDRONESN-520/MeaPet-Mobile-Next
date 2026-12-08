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

"""从 pi-ai 固化 catalog（npm 包）生成内置供应商预设 + 模型目录（providers.json）。

用途：供应商页「添加服务」从内置预设选（每个预设自带 baseUrl/协议/模型目录），
采纳模型按 provider 分组预填 name/context/output/input/reasoning/efforts。

数据源（关键）：@earendil-works/pi-ai@1.3.0 的 dist/providers/data/*.json（42 个 provider，
1.1MB）——pi-ai 构建时从 models.dev v2 固化并经 nvidia.ts 的 include/map/id 规范化后的
**最终 catalog**，正是 DSH 页面预填的来源。不是 models.dev 原始 TOML（id 匹配不上）。

获取：npm pack @earendil-works/pi-ai@1.3.0 --registry https://registry.npmmirror.com
      tar -xzf earendil-works-pi-ai-1.3.0.tgz -C ~/clone/pi-ai-pkg
用法：python3 tools/gen-model-catalog.py <pi-ai-pkg/package/dist/providers/data 路径>

结构（人裁 2026-11-28）：42 个 preset，每个含 id/name/baseUrl/protocols/models；
每个 model 7 字段 id/name/context/output/input/reasoning/efforts。
"""
import json
import os
import sys

SRC = sys.argv[1] if len(sys.argv) > 1 else "/home/flexiatom/clone/pi-ai-pkg/package/dist/providers/data"
OUT = "app/src/main/assets/model_catalog/providers.json"


def model_entry(m):
    mid = m.get("id")
    inputs = []
    for x in m.get("input", []):
        if x == "text" and "text" not in inputs:
            inputs.append("text")
        elif isinstance(x, str) and x.startswith("image") and "image" not in inputs:
            inputs.append("image")
    tlm = m.get("thinkingLevelMap")
    # thinkingLevelMap 值 None 表示"发送时等于档位名"→ 空串；字符串是自定义写法
    efforts = {k: (v if isinstance(v, str) else "") for k, v in tlm.items()} \
        if isinstance(tlm, dict) else None
    # compat 是 model 级字段（pi-ai/DSH 语义）：同 provider 下不同模型思考格式可能不同
    c = m.get("compat") or {}
    compat = {k: c[k] for k in (
        "supportsDeveloperRole", "supportsReasoningEffort", "maxTokensField", "thinkingFormat",
        "chatTemplateArgs", "chatTemplateKwargs", "thinkingTokenBudgetField",
        "supportsThinkingTokenBudget", "openRouterRouting",
    ) if k in c}
    return {
        "id": mid,
        "name": m.get("name", mid),
        "context": m.get("contextWindow"),
        "output": m.get("maxTokens"),
        "input": inputs,
        "reasoning": bool(m.get("reasoning")),
        "efforts": efforts,
        "compat": compat,
    }


def main():
    presets = []
    for fn in sorted(os.listdir(SRC)):
        if not fn.endswith(".json") or ".manifest" in fn:
            continue
        pid = fn[:-5]
        with open(os.path.join(SRC, fn), encoding="utf-8") as f:
            data = json.load(f)
        models = {}
        base_urls = set()
        protocols = []
        compat = {}
        for api, ms in data.items():
            if not isinstance(ms, dict):
                continue
            protocols.append(api)
            for key, m in ms.items():
                if not key.startswith("chat:"):  # 只取 chat 模型
                    continue
                mid = m.get("id") or key[5:]
                if m.get("baseUrl"):
                    base_urls.add(m["baseUrl"])
                # compat 是 provider 级声明：取该 provider 第一个 chat 模型的 compat 有限字段
                if not compat and isinstance(m.get("compat"), dict):
                    c = m["compat"]
                    compat = {k: c[k] for k in (
                        "supportsDeveloperRole", "supportsReasoningEffort",
                        "maxTokensField", "thinkingFormat",
                        "chatTemplateArgs", "chatTemplateKwargs",
                        "thinkingTokenBudgetField", "supportsThinkingTokenBudget",
                        "openRouterRouting",
                    ) if k in c}
                if mid not in models:
                    models[mid] = model_entry({**m, "id": mid})
        presets.append({
            "id": pid,
            "name": pid,
            "baseUrl": sorted(base_urls)[0] if base_urls else "",
            "protocols": protocols,
            "compat": compat,
            "models": list(models.values()),
        })
    os.makedirs(os.path.dirname(OUT), exist_ok=True)
    with open(OUT, "w", encoding="utf-8") as f:
        json.dump(presets, f, ensure_ascii=False, separators=(",", ":"))
    total = sum(len(p["models"]) for p in presets)
    print(f"written {OUT}: {len(presets)} presets, {total} models, {os.path.getsize(OUT)} bytes")


if __name__ == "__main__":
    main()
