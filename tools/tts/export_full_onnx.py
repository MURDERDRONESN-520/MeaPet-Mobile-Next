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

"""VITS2（Mea 音色）整图导出：checkpoint → 四个混合精度 ONNX 子图。

build_model.md 第 2 步的可复现实现（原 spike 脚本从未归档，本文件按 infer 数据流重写）。

做法（对齐已发布 model.onnx 的结构）：把 SynthesizerTrn.infer 拆成四段，各自导出一个
ONNX 子图，节点名带子图前缀（enc_/dp_/flow_/dec_），避免拼接时重名：
  enc_p: x, x_lengths            → x, m_p, logs_p, x_mask          (fp32)
  dp:    x, x_mask, g, nsw       → w_ceil, y_mask, attn            (fp32)
  flow:  m_p, logs_p, attn, y_mask, g, noise_scale → z             (fp16 权重)
  dec:   z, y_mask, g            → audio                           (fp16 权重)

flow/dec 在导出前把模块权重转 fp16、前向里把 fp32 输入 cast 到 fp16、输出 cast 回 fp32
（对外声明 fp32 I/O）。enc_p/dp 保持 fp32。拼接由 stitch_mixed.py 完成。

用法（需 torch + onnx，建议 torch 2.14 / onnx 1.17，opset 18 / ir 9）：
  python tools/tts/export_full_onnx.py \
      --checkpoint /path/to/G_latest.pth \
      --config     /path/to/finetune_speaker.json \
      --vits-core  /path/to/vits_core \
      --out-dir    tools/tts/out
"""
import argparse
import json
import os
import sys

import torch


def load_net(checkpoint, config, vits_core):
    """严格加载 checkpoint 到 SynthesizerTrn（strict=True，参数数须精确匹配）。"""
    sys.path.insert(0, vits_core)
    import utils
    from models import SynthesizerTrn

    hps = utils.get_hparams_from_file(config)
    net = SynthesizerTrn(
        len(hps.symbols),
        hps.data.filter_length // 2 + 1,
        hps.train.segment_size // hps.data.hop_length,
        n_speakers=hps.data.n_speakers,
        **hps.model,
    )
    net.eval()
    utils.load_checkpoint(checkpoint, net, None)
    return torch, net, hps


class EncSubgraph(torch.nn.Module):
    """enc_p: 文本编码 → x / m_p / logs_p / x_mask。"""

    def __init__(self, net):
        super().__init__()
        self.enc_p = net.enc_p

    def forward(self, x, x_lengths):
        x, m_p, logs_p, x_mask = self.enc_p(x, x_lengths)
        return x, m_p, logs_p, x_mask


class DpSubgraph(torch.nn.Module):
    """dp: duration predictor + path 生成 → w_ceil / y_mask / attn。sid→g 在图内算。"""

    def __init__(self, net, use_sdp):
        super().__init__()
        self.dp = net.dp
        self.emb_g = net.emb_g
        self.use_sdp = use_sdp

    def forward(self, x, x_mask, sid, noise_scale_w, length_scale):
        import torch
        import commons
        g = self.emb_g(sid).unsqueeze(-1)
        if self.use_sdp:
            logw = self.dp(x, x_mask, g=g, reverse=True, noise_scale=noise_scale_w)
        else:
            logw = self.dp(x, x_mask, g=g)
        w = torch.exp(logw) * x_mask * length_scale
        w_ceil = torch.ceil(w)
        y_lengths = torch.clamp_min(torch.sum(w_ceil, [1, 2]), 1).long()
        y_mask = torch.unsqueeze(commons.sequence_mask(y_lengths, None), 1).to(x_mask.dtype)
        attn_mask = torch.unsqueeze(x_mask, 2) * torch.unsqueeze(y_mask, -1)
        attn = commons.generate_path(w_ceil, attn_mask)
        return w_ceil, y_mask, attn


class FlowSubgraph(torch.nn.Module):
    """flow: 注意力扩展 + flow reverse → z。权重导出前转 fp16。sid→g 在图内算。"""

    def __init__(self, net):
        super().__init__()
        self.flow = net.flow
        self.emb_g = net.emb_g

    def forward(self, m_p, logs_p, attn, y_mask, sid, noise_scale, length_scale):
        import torch
        g = self.emb_g(sid).unsqueeze(-1)
        # 权重已转 fp16，输入须 cast 到 fp16；输出 cast 回 fp32（对外 fp32 I/O）
        m_p = m_p.half()
        logs_p = logs_p.half()
        attn = attn.half()
        y_mask = y_mask.half()
        g = g.half()
        m_p = torch.matmul(attn.squeeze(1), m_p.transpose(1, 2)).transpose(1, 2)
        logs_p = torch.matmul(attn.squeeze(1), logs_p.transpose(1, 2)).transpose(1, 2)
        z_p = m_p + torch.randn_like(m_p) * torch.exp(logs_p) * noise_scale.half()
        z = self.flow(z_p, y_mask, g=g, reverse=True)
        return z.float()


class DecSubgraph(torch.nn.Module):
    """dec: 解码器 → audio。权重导出前转 fp16。sid→g 在图内算。"""

    def __init__(self, net):
        super().__init__()
        self.dec = net.dec
        self.emb_g = net.emb_g

    def forward(self, z, y_mask, sid):
        g = self.emb_g(sid).unsqueeze(-1)
        z = z.half()
        y_mask = y_mask.half()
        g = g.half()
        return self.dec((z * y_mask), g=g).float()


def export_one(torch, onnx, sub, inputs, out_path, prefix, fp16_weights):
    """导出单个子图；flow/dec 先把权重转 fp16 并在前向 cast。"""
    if fp16_weights:
        # 把该子图所有浮点权重转 fp16；推理时输入 cast 到 fp16、输出 cast 回 fp32
        for p in sub.parameters():
            if p.is_floating_point():
                p.data = p.data.half()
    # 动态轴：batch 与时间维都可变
    dynamic_axes = {}
    for name, tensor in inputs.items():
        dims = {i: name + f"_d{i}" for i in range(tensor.dim())}
        dynamic_axes[name] = dims
    onnx_out = out_path
    torch.onnx.export(
        sub,
        tuple(inputs.values()),
        onnx_out,
        input_names=list(inputs.keys()),
        output_names=[prefix + "_out_" + str(i) for i in range(len(sub(*inputs.values())))],
        dynamic_axes=dynamic_axes,
        opset_version=18,
        do_constant_folding=True,
        # 参考图是老式 trace 导出（ir 9 / opset 18）；2.14 默认 dynamo 导出对 VITS 的动态
        # 时间维推断过严（VR[192,192] 之类），走传统 torchscript trace 路径更贴合参考结构。
        dynamo=False,
    )
    # 重命名节点加前缀，避免拼接重名
    m = onnx.load(onnx_out)
    for n in m.graph.node:
        if not n.name.startswith(prefix + "_"):
            n.name = prefix + "_" + n.name
    onnx.save(m, onnx_out)
    print(f"exported {out_path}")


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--checkpoint", required=True)
    ap.add_argument("--config", required=True)
    ap.add_argument("--vits-core", required=True)
    ap.add_argument("--out-dir", default="tools/tts/out")
    args = ap.parse_args()

    torch, net, hps = load_net(args.checkpoint, args.config, args.vits_core)
    import onnx
    os.makedirs(args.out_dir, exist_ok=True)

    B, Tx = 1, 12
    x = torch.randint(0, len(hps.symbols), (B, Tx), dtype=torch.long)
    x_lengths = torch.tensor([Tx], dtype=torch.long)
    sid = torch.zeros(B, dtype=torch.long)
    noise_scale = torch.tensor(0.667, dtype=torch.float32)
    noise_scale_w = torch.tensor(0.6, dtype=torch.float32)
    length_scale = torch.tensor(1.0, dtype=torch.float32)
    x_out, m_p, logs_p, x_mask = EncSubgraph(net)(x, x_lengths)
    w_ceil, y_mask, attn = DpSubgraph(net, net.use_sdp)(x_out, x_mask, sid, noise_scale_w, length_scale)

    export_one(torch, onnx, EncSubgraph(net),
               {"x": x, "x_lengths": x_lengths},
               os.path.join(args.out_dir, "enc_p.onnx"), "enc", fp16_weights=False)
    export_one(torch, onnx, DpSubgraph(net, net.use_sdp),
               {"x": x_out, "x_mask": x_mask, "sid": sid, "noise_scale_w": noise_scale_w,
                "length_scale": length_scale},
               os.path.join(args.out_dir, "dp.onnx"), "dp", fp16_weights=False)
    export_one(torch, onnx, FlowSubgraph(net),
               {"m_p": m_p, "logs_p": logs_p, "attn": attn, "y_mask": y_mask,
                "sid": sid, "noise_scale": noise_scale, "length_scale": length_scale},
               os.path.join(args.out_dir, "flow.onnx"), "flow", fp16_weights=True)
    # dec 的输入 z 用 flow 真实输出（长度须与 y_mask 的第 2 维一致）
    z_real = FlowSubgraph(net)(m_p, logs_p, attn, y_mask, sid, noise_scale, length_scale)
    export_one(torch, onnx, DecSubgraph(net),
               {"z": z_real, "y_mask": y_mask, "sid": sid},
               os.path.join(args.out_dir, "dec.onnx"), "dec", fp16_weights=True)
    print("done: 4 subgraphs in", args.out_dir)


if __name__ == "__main__":
    main()
