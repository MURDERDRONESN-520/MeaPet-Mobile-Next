# DLC 包 vs 模型包：分类判据（权威）

> 人裁 2026-11-27。本页是**新增外部资源包时的分类权威**——先判类，再定打包与导入路径。
> 违反判据的两种典型错误见 §4，fa-asr 曾踩过（把模型包做成 DLC）。

## 1. 两类包的判据

判定问一句：**这个能力是不是"太大的基础功能，只能拆成模型包"？**

| | **DLC 包**（非基础功能） | **模型包**（太大的基础功能） |
|---|---|---|
| 本质 | 可选能力，用户按需要装载 | 基础能力，只因体积拆包 |
| 容器 | zip + `dlc.json` 声明（id/version/files） | zip 平铺模型文件，**无 `dlc.json`** |
| 能力声明 `capabilities` | 可有（小工具包就是纯声明包） | **绝对禁止** |
| 导入后 | 导入态 ≠ 装载态：**DLC 页必须有"每个已导入包一行装载开关"**，勾上才启用 | 导入即用，**不进 DLC 页装载开关** |
| 分发 | `DlcPackManager` 读声明→验 id→按 id 分发给各 `ModelManager.importFromZip` | 不走 `DlcPackManager`，直接由对应 `ModelManager.importFromZip` / 专用路径落盘 |
| 现状实例 | 小工具包（`dlc-toolbox`，纯声明+capabilities）、本地识屏包（`dlc-local-screen`）、语义嵌入包（`dlc-embedding`） | TTS 语音包（`tts-model-v1.zip`，设置页「从本地导入」，无能力声明） |

## 2. 为什么这样分

- **DLC = 可选**：非基础功能不该默认占用内存/CPU，所以"导入"和"启用"必须是两轴——导入只是把包放上设备，装载开关才决定它运行。故 DLC 页逐包一行开关是**硬性要求**，不是可选 UI。
- **模型包 = 基础但因体积拆分**：它本该是默认能力，只是文件太大不能打进 APK，所以拆成包让用户导入。导入即用——不存在"导入了但先不启用"的语义，因此没有装载开关。
- **能力声明只能出现在 DLC**：`capabilities` 的含义是"这个包提供哪些可选能力"，与"基础功能拆分"根本冲突。模型包一旦带 `capabilities`，就等于把基础功能伪装成可选能力，分类就错了。

## 3. 判据流程（新增外部资源包时照走）

1. 这个能力是不是基础功能、只因体积拆包？
   - **是** → 模型包：无 `dlc.json`、无 capabilities、不走 DlcPackManager、导入即用、不进 DLC 页。
   - **否（可选能力）** → DLC 包：`dlc.json` 必带 id/version/files；塞模型文件允许；**必须在 DLC 页加一行装载开关**（导入态/装载态两轴分离，判定用状态机不用开关值）；按 id 经 DlcPackManager 分发。
2. 不确定时问人，不要自行降级成"先做成模型包再说"——分类错了，导入路径和 UI 全要返工。

## 4. 两种典型错误（fa-asr 实例，勿再犯）

- **错误 A：把模型包做成了 DLC。** 给一个"基础功能拆分"的包硬塞 `dlc.json` + `capabilities` + 走 DlcPackManager。症状：基础能力被当成可选功能，导入后还要找装载开关，而模型包本不该有开关。
- **错误 B：把 DLC 做成了模型包。** 一个可选能力的包省略 `dlc.json`、不进 DLC 页、导入即用。症状：没有装载开关，用户无法关闭可选能力，常驻内存/CPU 白白占用。
- fa-asr 当前归类：**非基础功能 → DLC 包**，保留 `dlc.json` + DlcPackManager 路径，**但必须补 DLC 页一行装载开关**（这是待补项，未补前不算完成）。

## 5. 新增包 id 的三处同登记（编译查不出，须测试钉死）

新增 DLC 包 id 时，`DlcPackManager` 里**三处要同时改**：
1. `companion object` 的 `const val ID_xxx` 常量；
2. `requiredByPack` map 的 `ID_xxx to REQUIRED_FILES` 登记；
3. `importPack` 的 `when (manifest.id)` 分发分支。

**漏第 2 处的症状**：导入时报「不是已知 DLC 包」——编译期无错（常量和分支都在，只有 map 查不到），只能靠真机导入暴露。fa-asr 2026-11-27 实际踩过。

**防呆已装**：`DlcManifestContractTest.everyKnownPackIdHasRequiredFilesEntry` 断言所有已知 id 都登记在 `requiredByPack`（`requiredByPack` 为此改 `internal`）。新增 id 时不登记 → 该测试红。

## 6. 相关代码锚点

- `DlcPackManager`：包级导入（读 dlc.json / 验版本 / 验 id / 按 id 分发）；类注另有 dlc.json 字段契约。
- `DlcSettings`：DLC 页「每个已导入包一行装载开关」的 UI；判定用状态机（未导入连行都没有，已导入才出现开关行）。
- `SettingsViewModel.importDlcPack`：导入编排；各 `ModelManager.importFromZip` 只解压自己认得的文件名。
