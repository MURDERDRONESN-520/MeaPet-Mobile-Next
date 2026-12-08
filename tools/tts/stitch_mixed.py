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

"""把 export_full_onnx.py 产出的四个子图拼成一张混合精度 ONNX 图。

build_model.md 第 3 步的可复现实现。子图接口（见 export_full_onnx.py）：
  enc_p: x, x_lengths                                → enc_out_0(x), enc_out_1(m_p), enc_out_2(logs_p), enc_out_3(x_mask)
  dp:    x, x_mask, g, noise_scale_w, length_scale   → dp_out_0(w_ceil), dp_out_1(y_mask), dp_out_2(attn)
  flow:  m_p, logs_p, attn, y_mask, g, noise_scale   → flow_out_0(z)
  dec:   z, y_mask, g                                → dec_out_0(audio)

拼接规则：
  - 每个子图的节点与 initializer 加子图前缀（enc_/dp_/flow_/dec_）防重名；
  - 节点输入引用分三类：外部输入（保持原名）、跨图连接（REWIRE）、本图局部张量/initializer（加前缀）；
  - 四图按 enc→dp→flow→dec 串联即拓扑序，再 onnx.topological_sort 保险；
  - 暴露 6 个外部输入、1 个 audio 输出，写入 metadata。

用法：
  python tools/tts/stitch_mixed.py --sub-dir tools/tts/out --out model.onnx
"""
import argparse
import os

import onnx
from onnx import helper, TensorProto


# 外部输入名（保持原名暴露）
EXTERNAL = {"x", "x_lengths", "noise_scale", "length_scale", "noise_scale_w", "sid", "g"}
# 跨图连接：下游图的输入名 → 上游子图输出名（全局唯一）
REWIRE = {
    ("dp", "x"): "enc_out_0",
    ("dp", "x_mask"): "enc_out_3",
    ("flow", "m_p"): "enc_out_1",
    ("flow", "logs_p"): "enc_out_2",
    ("flow", "attn"): "dp_out_2",
    ("flow", "y_mask"): "dp_out_1",
    ("dec", "z"): "flow_out_0",
    ("dec", "y_mask"): "dp_out_1",
}
# 子图输出名（这些名字是跨图连接点，不加前缀）
SUB_OUTPUTS = {
    "enc_p": {"enc_out_0", "enc_out_1", "enc_out_2", "enc_out_3"},
    "dp": {"dp_out_0", "dp_out_1", "dp_out_2"},
    "flow": {"flow_out_0"},
    "dec": {"dec_out_0"},
}

METADATA = {
    "sample_rate": "22050", "n_speakers": "1", "speaker_id": "0",
    "add_blank": "1", "blank_id": "0", "language": "Chinese",
    "voice": "Mea", "comment": "icefall", "use_eos_bos": "0",
    "version": "1", "model_type": "vits", "jieba": "1",
}


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--sub-dir", required=True)
    ap.add_argument("--out", default="model.onnx")
    args = ap.parse_args()

    subs = {}
    for name in ("enc_p", "dp", "flow", "dec"):
        subs[name] = onnx.load(os.path.join(args.sub_dir, f"{name}.onnx")).graph

    all_nodes, all_inits = [], []
    for name, g in subs.items():
        ins = {i.name for i in g.input}
        outs = SUB_OUTPUTS[name]
        # 本图 initializer 原名集合（引用它们时要同步加前缀）
        init_names = {t.name for t in g.initializer}
        # 本图产生的中间张量（节点输出且不是子图输出）
        local_produced = set()
        for n in g.node:
            for out in n.output:
                if out and out not in outs:
                    local_produced.add(out)

        def map_input(t):
            if not t:
                return t
            # REWIRE 优先：dp 的输入 x 虽与外部 x 同名，但它是 enc_p 的输出（enc_out_0）
            rewired = REWIRE.get((name, t))
            if rewired:
                return rewired
            if t in EXTERNAL:
                return t
            if t in outs:
                return t  # 子图输出名是跨图连接点，保持全局唯一
            # 其余（本图 initializer、节点内部张量、trace 自动名）一律加子图前缀
            return name + "_" + t

        def process_node(n):
            """递归处理节点及其控制流子图（If/Loop 的 then_branch/else_branch 等）。"""
            n.input[:] = [map_input(t) for t in n.input]
            n.output[:] = [t if t in outs else (name + "_" + t if t else t) for t in n.output]
            if not n.name.startswith(name + "_"):
                n.name = name + "_" + n.name
            # If/Loop 子图里的节点也要改名（否则 Checker 认为拓扑unordered）
            for attr in n.attribute:
                if attr.type == onnx.AttributeProto.GRAPH:
                    sg = attr.g
                    for subn in sg.node:
                        process_node(subn)
                    # 子图的 input/output/initializer 与子图节点同步改名
                    for io in list(sg.input) + list(sg.output):
                        if io.name and io.name not in outs:
                            io.name = name + "_" + io.name
                    for t in sg.initializer:
                        if t.name and not t.name.startswith(name + "_"):
                            t.name = name + "_" + t.name

        for n in g.node:
            process_node(n)
            all_nodes.append(n)

        for t in g.initializer:
            if not t.name.startswith(name + "_"):
                t.name = name + "_" + t.name
            all_inits.append(t)

    # dec_out_0 → audio
    for n in all_nodes:
        n.output[:] = ["audio" if t == "dec_out_0" else t for t in n.output]

    graph_inputs = [
        helper.make_tensor_value_info("x", TensorProto.INT64, [None, None]),
        helper.make_tensor_value_info("x_lengths", TensorProto.INT64, [None]),
        helper.make_tensor_value_info("noise_scale", TensorProto.FLOAT, [1]),
        helper.make_tensor_value_info("length_scale", TensorProto.FLOAT, [1]),
        helper.make_tensor_value_info("noise_scale_w", TensorProto.FLOAT, [1]),
        helper.make_tensor_value_info("sid", TensorProto.INT64, [1]),
    ]
    graph_outputs = [
        helper.make_tensor_value_info("audio", TensorProto.FLOAT, [None, 1, None]),
    ]
    graph = helper.make_graph(all_nodes, "vits_mixed", graph_inputs, graph_outputs, initializer=all_inits)
    # 四图按 enc→dp→flow→dec 串联，本身就是拓扑序（依赖单向），无需再排序
    model = helper.make_model(graph, opset_imports=[helper.make_opsetid("", 18)], ir_version=9)
    for k, v in METADATA.items():
        model.metadata_props.add(key=k, value=v)
    onnx.checker.check_model(model)
    onnx.save(model, args.out)
    print(f"stitched {args.out}: {len(all_nodes)} nodes, {len(all_inits)} initializers")


if __name__ == "__main__":
    main()
