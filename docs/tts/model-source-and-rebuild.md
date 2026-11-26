# Mea 语音模型：来源、获取与重建（权威文档）

> 目的：避免后来人拿不到 `model.onnx` / `G_latest.pth` 而卡死。
> 配套：[`model-package.md`](model-package.md)（包的指纹与分发）、[`g2p-pipeline.md`](g2p-pipeline.md)（G2P 侧重建）、
> `../../tools/tts/build_model.md`（产物契约与导出步骤）。

## 一句话结论

`tts-model-v1.zip`（App 里"从本地导入"的语音包）里的 `model.onnx` **不在本仓库、也不是本仓库管线生成的**。
它的训练源 `G_latest.pth` 由 **Neko_mea** 在早期 **MeaPet-PC** 项目训练，后来人须从本项目仓外获取；
本仓库只固化"G2P 侧可复现 + 产物指纹 + 接口契约"。

## 1. 两个权威来源（2026-11-26 实测）

| 来源 | 路径 | 内容 |
|---|---|---|
| **训练 checkpoint** | `/home/flexiatom/work/met-pet-public-fix-linux-compat/vits_models/G_latest.pth`（最新 PC 版）<br>`/home/flexiatom/mea-pet-public-v1.3.1/vits_models/G_latest.pth`（早期 PC 版） | 两份 **sha256 完全相同**：`6c412ff42a3ae364c1871fa7ba451f83396c10ca1cbe8a2efe69350611f6aa08`，152MB。Neko_mea 训练，VITS2 / Mea 音色 / 22050Hz。 |
| **现成语音包** | llz 仓库 Release `tts-resource-pack` → `tts-model-v1.zip`（71MB） | 1.8.0+ 用这个；App 内"从本地导入"即可。下载前读该 Release 的来源声明。 |

配套文件：
- **严格加载代码** `vits_core/models_infer.py`：仅在早期 PC 版（`mea-pet-public-v1.3.1/`）有，最新版已移除该封装。
- **模型配置** `vits_models/finetune_speaker.json`：与 `model.onnx` metadata 逐项一致（`sample_rate=22050`、`n_speakers=1`、`add_blank=true`、`speakers={Mea:0}`）。
- **参考产物** `model.onnx`：74,864,089 B，sha256 `2d4f52c6b6fdabf62a8b027bdfd53183342c0ddf8b8867bc45edbc6171b026f5`。

> **权利**：角色「梅尔·艾什礼佩克」权利归 Cabbage Soft；权重与语音素材是以该声线为对象的衍生制品，本项目不据此主张权利。分发遵守 llz Release 的来源声明。模型架构 VITS 为 MIT。

## 2. 获取（没有现成包时怎么走）

1. **优先用现成包**：从 llz `tts-resource-pack` Release 下 `tts-model-v1.zip`，设"从本地导入"；校验 6 文件按 `model-package.md` 的指纹。
2. **只有 checkpoint、要自己产包**：
   - `G_latest.pth` 从上面两个 PC 仓路径取（同一权重，任一均可）；
   - G2P 侧资产用本仓库 `tools/tts/` 重建（`download_data.py` → `build_tokens.py` → `build_lexicon_{zh,en,ja}.py` → `build_bloom.py` → `verify_assets.py`）；
   - 权重转 ONNX 见第 3 节；
   - 打包：`python tools/tts/build_package.py --assets tools/tts/out --model <model.onnx> --out tools/tts/dist`。

## 3. 从 checkpoint 重建 model.onnx（步骤明确，脚本需自建）

`tools/tts/build_model.md` 记载了产物契约，但**导出/拼接脚本从未归档**——
`export_full_onnx.py` / `stitch_mixed.py` 是 spike 期一次性脚本，既不在本仓库，也不在 llz 仓库（dev 分支已核），
只在 `.tools/tts-spike/` 里被 gitignore。所以这一步要按契约重写脚本：

1. **严格加载**：用 `vits_core/models_infer.py` 的 `strict=True` 加载 `G_latest.pth`（参数须逐项匹配）。
2. **拆四子图导出**：按 `enc_p → dp → flow → dec` 导出；enc_p/dp 用 fp32、flow/dec 用 fp16，对外声明 fp32 I/O。
3. **拼接单图**：在子图边界直接拼（不做精度转换），写入 metadata（见 `build_model.md` 表），得到 74.9MB 的 `model.onnx`。
4. **数值校验**：ORT vs PyTorch 最大误差约 `3e-5`；用 `build_samples.py` 跑 13 条样本确认音色/语速，日志不应出现 `Ignore OOV`。
5. **对齐指纹**：若产物 sha256 ≠ `2d4f52c6…`，须同步更新 `artifacts.json` 与 `model-package.md`。

## 4. 已知差异（别当成 bug）

- llz Release 包里的 `lexicon.txt` 与本项目 `artifacts.json` 记的 sha256 不同（同为 8,916,530 B）：Release 打包时 lexicon 与记录不同步。App 的 `TtsModelManager.isFileComplete` **只按大小校验、不校 sha**，音色由 `model.onnx` 决定，故不阻断导入。
- `TTS-Resource-Pack.zip`、四个拆分 onnx（enc_p/dp/flow/dec）、两个 `libonnxruntime-*.so` 都是 **1.7.x 旧版**，1.8.0+ 不用。

## 5. 版本与责任

- 建档 2026-11-26：排查确认 checkpoint 来源（Neko_mea / 早期 MeaPet-PC），下载校验 tts-model-v1.zip 并推真机。
- 维护约定：**任何 `model.onnx` 来源/获取路径变化，先改本文档，再改 `model-package.md` 指纹表**。
