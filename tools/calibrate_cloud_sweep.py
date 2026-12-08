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

"""CloudSweepPath 切片量标定（rag-cloud-slice-calibration）。

用本地假服务（fake-llm-provider，OpenAI 兼容）替代云侧语料，消除真金成本。
构造 N 个候选条目（id 前 8 位 c0000001..c0000360），按 CloudSweepPath 的
listing 形状（id前8 | date | 摘要前40字）请求假服务；假服务剧本固定返回
pick id=c0000180，验证「候选截断」边界——N<180 时该 id 不在请求里、回查失败；
N>=180 时回查成功。同时记录请求体字符数/估算 token（外发预算）。

注意：本标定验证的是「截断链路 + 外发预算」，不是真实语义召回质量
（那是真模型判断，假服务给不出）——见提案失效边界。

用法：
  python3 tools/calibrate_cloud_sweep.py [base_url] [out_json]
  # base_url 默认 http://127.0.0.1:18788/v1
"""
import json, sys, time, urllib.request

BASE = sys.argv[1] if len(sys.argv) > 1 else "http://127.0.0.1:18788/v1"
OUT = sys.argv[2] if len(sys.argv) > 2 else "/tmp/cloud_sweep_calibration.json"
ID_PREFIX_LEN = 8
SNIPPET_LEN = 40
SYSTEM_PROMPT = "你是检索助手。只输出 JSON：picks 数组，id 为候选前8位，score 0..1。"


def make_candidates(n: int):
    out = []
    for i in range(1, n + 1):
        cid = f"c{i:07d}"  # 8 位：c0000001 .. c0000360
        assert len(cid) == ID_PREFIX_LEN
        out.append({
            "id": cid,
            "date": "2026-01-01",
            "content": f"第{i}条候选的摘要内容，用于切片量标定，重复填充以达到摘要长度。",
        })
    return out


def listing(cands):
    return "\n".join(
        f"{c['id'][:ID_PREFIX_LEN]} | {c['date']} | {c['content'][:SNIPPET_LEN]}"
        for c in cands
    )


def probe(n: int):
    cands = make_candidates(n)
    # 真实现：batch = candidates.take(maxCandidates=180)，listing 只由 batch 生成
    batch = cands[:min(n, 180)]
    user = (
        "用户的问题：第180条候选讲的是什么？\n"
        "候选条目（id | 日期 | 摘要）：\n" + listing(batch) +
        '\n只输出 JSON：{"picks":[{"id":"前8位","score":0.0到1.0}]}，无相关条目时 picks 为空数组。'
    )
    body = json.dumps({
        "model": "fake-llm",
        "messages": [
            {"role": "system", "content": SYSTEM_PROMPT},
            {"role": "user", "content": user},
        ],
        "temperature": 0.0,
        "max_tokens": 300,
    }, ensure_ascii=False).encode("utf-8")

    t0 = time.time()
    req = urllib.request.Request(
        f"{BASE}/chat/completions", data=body,
        headers={"Content-Type": "application/json", "Authorization": "Bearer zzz"},
    )
    with urllib.request.urlopen(req, timeout=15) as resp:
        raw = resp.read().decode("utf-8")
    elapsed_ms = (time.time() - t0) * 1000

    d = json.loads(raw)
    content = d["choices"][0]["message"]["content"]
    # 模拟 CloudSweepPath.parse + 回查：batch = candidates.take(maxCandidates)
    # 回查判据是 batch 里有 id 以 pick.id 开头的条目（真实现见 SemanticPath.score）
    picks = json.loads(content)["picks"] if content else []
    batch_ids = [c["id"] for c in batch]
    hit = any(
        any(batch_id.startswith(p["id"]) for batch_id in batch_ids)
        for p in picks
        if p["id"]
    )
    in_request = any(cid.startswith("c0000180") for cid in batch_ids)
    # 粗估 token：中文/符号按 1 token/字符保守算（英文数字更省，这里取上界）
    return {
        "n_candidates": n,
        "batch_size": len(batch),
        "body_chars": len(body),
        "body_est_tokens_upper": len(body),
        "elapsed_ms": round(elapsed_ms, 1),
        "target_in_request": in_request,
        "pick_returned": bool(picks),
        "recall_target": hit,
        "completion_tokens": d.get("usage", {}).get("completion_tokens"),
    }


def main():
    rows = [probe(n) for n in (30, 60, 120, 180, 360)]
    result = {
        "meta": {
            "source": "fake-llm-provider OpenAI-compatible endpoint",
            "base": BASE,
            "script": "cloud-sweep-calibration.json (fixed pick c0000180 score=0.9)",
            "note": "验证截断链路与外发预算；非语义召回质量标定（假服务无语义判断）",
        },
        "rows": rows,
    }
    with open(OUT, "w", encoding="utf-8") as f:
        json.dump(result, f, ensure_ascii=False, indent=2)
    print(json.dumps(result, ensure_ascii=False, indent=2))


if __name__ == "__main__":
    main()
