# MeaPet —— 梅尔桌宠

Android 上的 Live2D AI 桌宠

本项目由 [suan-11/mea-pet-public](https://github.com/suan-11/mea-pet-public) 衍生，安卓端上游为 llz121517 的 mea-pet-mobile；本仓库是独立维护的社区分支，以 `main` 为发布线。两条线签名证书不同、不能互相覆盖安装。

Vibe Coding 项目

---

## 功能

- **Live2D 模型** — Cubism SDK 渲染，支持触摸交互、视角跟随与分区语音反馈
- **自带形象** — 「外观 → 形象」可换成你自己的：导入一张 PNG 立绘，或导入一个 Live2D 模型 zip（VTube Studio 的目录结构直接可用）。能存多套、随时切回内置，删掉当前这套自动回落；导入时纹理等比缩到所选画质档（**原画质 / 2048 默认 / 1024 / 512**，选原画质则不降、只受设备单张纹理上限约束，代价会在导入结果里按算术写给你看）。主界面与悬浮窗同步切换，悬浮窗尺寸按模型画布比例推导、不再裁切
- **AI 聊天** — OpenAI 兼容 API（可自建中转），多轮对话、System Prompt、到期待办与日记检索上下文注入；助手回复支持 Markdown / LaTeX 渲染，长按气泡出操作菜单（复制 / 修改 / 撤回 / 多选）；`/compact` 可把较早的对话压成前情摘要；聊天记录本地持久化，重启不丢
- **多供应商与模型** — 并存多个供应商（内置预设 / 自定义端点），`/provider` 管理、`/model` 切换并按供应商分组；推理档位可显式选、未知模型自动探测默认档，思考内容与正文分离展示。支持四种协议（openai-completions / openai-responses / anthropic-messages / google-generative-ai）与流式输出
- **记事本（待办）** — 独立的待办库，用户与 AI 都能记（同一入口）；到点把到期事项注入对话让 AI 主动提起；小米风格四档日历视图（整月 / 月+列表 / 紧凑月历 / 周条，上下拖曳切档），支持关键词 / 时间 / 分类 / 语义检索。旧版「记忆系统」已废止，原有记忆一次性转入日记
- **本地语音合成（TTS）** — 梅尔音色端侧离线朗读，完全不走云端；模型按需下载或从本地 zip 资源包导入，主界面 / 悬浮窗可独立开关，支持语速调节与喇叭快捷静音
- **识屏** — 通过无障碍服务读当前屏幕（节点文字 / 本机 OCR / 整屏交给你配置的模型），总开关默认关、黑名单可逐应用排除；可关键词触发、悬浮菜单触发，也可开周期自动档
- **新手引导** — 聚光式引导，首启自动播一次（不跨启动续播），指到真实控件上、不代点、可跳过；初始化页与升级备份门改独占全屏页
- **单击取诗** — 单击桌宠按概率取一句诗（一言 Hitokoto），可配搜索通道与开发者选项里的概率档
- **数据与备份** — 常驻加密（落盘数据整体加密，可开可关，逐路续传迁移）+ 加密导出包（设置 / 对话 / 记事本 / 记忆 / 壁纸 / 形象），换机可导入恢复；旧记忆导入时自动转入日记，数据格式统一登记并走单向向前转换链
- **背景壁纸** — 主界面聊天背景支持相册选图与模糊调节（仅主界面生效，悬浮窗保持透明）
- **聊天气泡透明度** — 主页气泡透明度可调（20%–100%）
- **多主题配色** — Material You 动态取色 + 多套预设色板，支持浅色 / 深色 / 跟随系统；浅色配色已通过 WCAG 对比度校验
- **悬浮窗模式** — 前台 Service 浮窗常驻，拖拽 / 捏合缩放；双击唤起悬浮菜单（关闭悬浮窗 / 唤起输入 / 锁定 / 透明度），快速三击直接关闭；悬浮窗内可直接输入聊天，AI 回复以带尾巴的气泡显示在人物旁，配色跟随主题
- **检测更新** — 启动静默检查 GitHub Releases；关于页可手动检测
- **隐私** — 不接统计 SDK；可查看隐私政策、导出日志；首启只问「是否启用检查更新」这一件事

## 开始使用

### 前置要求

| 项目 | 要求 |
|------|------|
| **Android 版本** | 8.0（API 26）或更高 |
| **API 端点** | 一个 OpenAI 兼容的 API 端点（可自部署或使用第三方服务） |
| **Live2D Cubism Core** | 需自行下载（见下方说明） |
| **构建工具**（手动编译需要） | JDK 21+、Android SDK 36+、Gradle（可使用 wrapper） |

### 获取方式

#### 方式一：下载发行版（推荐）

从 [Releases](https://gitee.com/flexiatom/mea-pet-mobile-fork-fo-pr/releases) 页面下载最新的 APK 直接安装，无需自行编译。

#### 方式二：手动编译

**1. 克隆仓库**

```bash
git clone https://gitee.com/flexiatom/mea-pet-mobile-fork-fo-pr.git
cd mea-pet-mobile-fork-fo-pr
```

**2. 下载 Live2D Cubism Core**

MeaPet 依赖 Live2D Cubism Core 原生库，受 Live2D 专有软件许可协议保护，**不随仓库分发**。你需要手动下载并放入项目：

1. 前往 [Live2D 官方下载页](https://www.live2d.com/download/cubism-sdk/download-java/) 下载 **Cubism 5 Java SDK**
2. 解压后找到 `Core/android/Live2DCubismCore.aar`
3. 将 `Live2DCubismCore.aar` 复制到本项目的 `app/libs/` 目录

```
MeaPet/
└── app/
    └── libs/
        └── Live2DCubismCore.aar   ← 手动放入
```

**3. 编译 APK**

```bash
./gradlew assembleDebug
```

**4. 安装**

```bash
adb install app/build/outputs/apk/debug/app-debug.apk
```

### 配置

应用安装后，在设置页按分组配置。设置页采用二级导航：根页为「提供商 / 对话 / 外观 / 语音 / 识屏 / 数据与备份 / 关于」七个功能域入口（每项显示当前状态摘要，如模型名、主题、发声开关、识屏开关、版本号），点入对应子页进行详细设置；隐私政策全文在「关于」再往里一层。解锁「开发者选项」后会在根页末尾多一项。

#### 新手引导

首次打开会自动播一次**聚光式引导**（不跨启动续播）：聊天页输入 → 点发送（此时还没配 Key，会看到真实报错）→ 自己点右上角菜单进设置 → 供应商页走一遍真实配置流程。

供应商段按多 provider 新流程引导：点「添加服务」→ 在内置列表里找到英伟达 → 点创建 → 打开刚建的英伟达卡 → 填写 Key（这一步 5 秒后自动结束，不填也不会卡住）。列表下方常驻提示「选择一个供应商后点击创建即可」。

引导只**指给你看**，不代点：跳转类步骤都等你真的点下去才继续；讲解类步骤点屏幕任意处走。每一步都画在真实控件上，遮罩按控件坐标抠洞。任何一步都能「跳过引导」，跳过即不再打扰。各设置页首次进入也会播一段按页介绍，走完即止。

#### 供应商

供应商页以卡片并存管理，可添加多个服务，每条卡自带 Key / 地址 / 协议 / 模型列表：`/provider` 打开；聊天页 `/model <供应商>/<模型> [档位]` 切换当前模型；`/model` 单开列表按供应商分组。

**添加服务**两条路：

- **内置预设**：从内置目录选一家（英伟达、DeepSeek 等），URL / 协议 / 模型自动带出，点创建后打开卡填 Key 即可；
- **自定义端点**：自填 ID（永久不可改，改名走新建+删旧）、API 地址、协议，模型列表可手动填或点「获取可用模型」从端点拉取后勾选。

**字段说明**：

| 字段 | 说明 |
|------|------|
| **API Key** | API 密钥。**可留空**——本地模型（Ollama / LM Studio 等）无需鉴权；云端服务缺 Key 会在请求时提示填写。仅存本机、默认不进备份 |
| **API 地址** | 对应协议的基础 URL（OpenAI 兼容含 `/v1` 等版本路径；地址原样使用，不自动附加版本号） |
| **协议** | openai-completions / openai-responses / anthropic-messages / google-generative-ai 四种，兼容字段由内置目录带出、用户不改 |
| **模型列表** | 逐条模型可展开编辑容量声明与推理档位；「获取可用模型」按端点披露自动补全（缺字段用默认值） |

**模型参数**：Temperature（生成温度 0.0–2.0）、最大 Token（单次响应上限）。推理档位走 `/model` 参数，未知模型首次使用会探测默认档并落盘复用。

#### 对话

**System Prompt**：编辑人设提示词；「恢复默认」一键还原内置人设（二次确认）。

**记事本（待办）**：首页菜单「记事本」进入。用户与 AI 都能往同一份待办库里记；给到期的待办设提醒时间后，到点会在对话里由 AI 主动提起（不是系统通知）。日历视图四档（整月 / 月+列表 / 紧凑月历 / 周条）上下拖曳切换，支持关键词 / 时间 / 分类 / 语义检索。旧版「记忆系统」已废止，原有记忆一次性转入日记。

#### 外观

**背景壁纸**：从相册选一张图片作为主界面聊天背景（实时生效；仅主界面生效，悬浮窗保持透明）；「恢复默认」回到主题纯色。同一小节提供 **背景模糊** 滑杆（0–100%），GL 内实时模糊，缩略图预览同步。
**聊天气泡透明度**：滑杆调节用户 / 助手 / 系统气泡透明度（20%–100%，默认不透明）。
**主题**：

| 选项 | 说明 |
|------|------|
| **主题模式** | 跟随系统 / 浅色 / 深色 |
| **使用系统动态颜色** | Android 12+ 可用 Material You 动态取色；关闭后可选预设主题色 |
| **颜色预设** | 多套预设主题色板 |

#### 语音（TTS）

本地 VITS 语音合成，回复以梅尔音色端侧朗读（离线、不走云端）。模型不打包进 APK，首次使用需先就绪语音模型。

**语音模型**（状态卡）：6 个文件、约 84MB —— `model.onnx` / `tokens.txt` / `lexicon.txt` / `fsts/{phone,date,number}.fst`。

| 操作 | 说明 |
|------|------|
| **下载模型** | 从 GitHub Releases 拉取上述 6 个文件（约 84MB；ONNX Runtime 原生库随 APK 打包，无需下载），支持断点续传 |
| **从本地导入** | 网络受限无法访问 GitHub 时，从本地 zip 资源包导入（详见下文「本地导入」）。导入完成后自动切换为就绪状态 |
| **删除模型** | 已就绪时显示，删除模型释放空间（会同时关闭语音开关） |

**发声**（模型就绪后开放，未就绪置灰）：

| 选项 | 说明 |
|------|------|
| **主界面语音** | 对话回复在主界面朗读 |
| **悬浮窗语音** | 悬浮窗回复朗读 |
| **语速** | 滑杆调节朗读速度 0.5x–2.0x（半速 / 原速 / 双倍速） |

**在线下载**：远端以**平铺文件名**上传（GitHub Release 里是 `model.onnx`、`lexicon.txt`、`tokens.txt`、`phone.fst`、`date.fst`、`number.fst`），App 下载后落到 `filesDir/tts_model/`，3 个 `.fst` 仍保留在 `fsts/` 子目录。

**本地导入**：从 [Releases · tts-resource-pack](https://github.com/llz121517/mea-pet-mobile/releases/tag/tts-resource-pack) 下载 `tts-model-v1.zip` 到手机后选择导入。

资源包 zip 约定格式（**保持 `fsts/` 目录结构**）：

```
model.onnx  tokens.txt  lexicon.txt  fsts/phone.fst  fsts/date.fst  fsts/number.fst
```

导入规则：**6 个文件全量导入**；兼容条目平铺，或整体套一层顶层目录（如 `tts-model-v1/`）两种打包方式。原生库（`libonnxruntime.so` 等）随 APK 分发，资源包无需携带。

> 升级提示：1.7.x 的旧版 4-ONNX 模型包升级到 1.8.0 后会在 App 启动时被自动清理（同时关闭主界面与悬浮窗两个语音开关），必须重新下载 / 导入（约 84MB）。

#### 识屏

让桌宠看你正在用的屏幕。**总开关默认关**——关着时不读取任何屏幕内容；打开后，除黑名单里的应用外，前台应用默认可读（这句话就写在开关那一行的关闭态里，拨之前先看到后果）。

**前提**：无障碍服务「梅尔识屏 · 前台检测」（须你在系统设置里手动启用；Android 13 以上还要先允许受限设置）。它只用来知道"当前在哪个应用"，读屏幕内容走下面三条通道。

| 通道 | 拿到什么 | 代价与边界 |
|------|----------|------------|
| **文本通道**（默认） | 当前窗口的无障碍节点文字 | 不需模型、不截屏；自绘界面（游戏、部分阅读器）可能读不到字 |
| **图像通道（OCR）** | 截屏像素在本机识字的行 | 独立子开关、默认关；需 Android 11+ 且从本地 zip 导入 PP-OCRv4（约 15MB）。**像素不出设备** |
| **云端视觉** | 整屏画面直接交给模型看 | 独立 opt-in、默认关；**画面会发送到你配置的 API**。可先「检测识图能力」自动判定聊天模型能不能看图；也可勾「用单独的识图模型」走两模型支（先描述画面、再交聊天模型）。连续失败 3 次自动回退本地识屏 |

另有**本地识图**（端侧 SmolVLM2，四件套约 262MB，只从本地 zip 导入）：在触发识屏时在本机看图并补一句画面描述，多花 10 秒上下，同样**不上传**。

**触发方式**：① 聊天页说话命中「你看…屏幕上」这类关键词；② 双击悬浮桌宠打开菜单里的「识屏」；③ 周期自动档（独立开关、默认关）——每隔 x±随机 P 秒自己看一眼，熄屏跳过、上一次还没回话就跳过这一拍、读不到也不吵你。

**黑名单**（第三级页）：反向勾选——列表里勾着＝可读，取消勾选＝绝对不读，任何触发路径都不例外。出厂黑名单为空。

**明确不做**：不绕过 `FLAG_SECURE`（受保护窗口就是读不到）、不做持续录屏、不在熄屏时读、自家窗口在前台时不读自己；读到的画面**不进对话历史、不留存到磁盘**（只在运存里留最近 5 帧供追问，进程被杀即丢）。

#### 关于

「关于」子页集中了应用信息、更新与隐私入口：

- **应用信息** — 版本号、技术栈等。
- **更新** — 启动时静默检测新版本，发现更新才提示（可在子页关闭）；此处也可手动「检查更新」（按钮 + 进度 + 结果文案与发布页链接）。
- **隐私与数据** — 查看隐私政策全文（再往里一层）；导出日志打包为无密码 zip（含设备 / 版本头信息、native 崩溃 tombstone、logcat），便于反馈问题。

## 发布（GitHub Actions 自动打包与签名）

推 `v<版本>` tag 即自动构建签名并发布 Release，标题形如 **`v1.7.2 / 2026.9.11`**（tag / tag 日期）。
构建复用 [`tools/build-release.sh`](tools/build-release.sh)，与本地产物同名同规则。

**一次性配置**：Settings → Environments 新建 **`keystore`**，加 secrets：

| Secret | 内容 |
| --- | --- |
| `KEYSTORE_BASE64` | 签名 keystore 文件的单行 base64（见下方命令） |
| `KEYSTORE_PASSWORD` | keystore 主密码（`storePassword`） |
| `KEY_ALIAS` | 签名 key 别名（`keyAlias`） |
| `KEY_PASSWORD` | 签名 key 密码（`keyPassword`） |
| `UMENG_APP_KEY` | 可选；不配则 CI 构建的 release 不初始化统计 |

```bash
base64 -w0 release.keystore    # Linux / macOS / Git Bash
```

```powershell
[Convert]::ToBase64String([IO.File]::ReadAllBytes('release.keystore'))   # Windows PowerShell
```

`local.properties` 不入库，CI 以 `local.properties.example` 为模板生成（`umeng.appKey` 由上面的
secret 注入），改公共配置请直接改模板。

**发布**：`git tag v1.7.3 && git push origin v1.7.3`

- tag 须在 `main` 上、且与 `versionName` 一致，否则不发布；`versionCode` 建议递增（未递增只告警）。
- 带后缀的 tag（`v1.7.3-beta1`）照常发布，但标为 pre-release：不占 Latest，也不影响「检测更新」。
- 重跑幂等（已存在的 Release 更新标题/正文并覆盖 APK）。
- 本地预览正文 / 自检：`python tools/release_meta.py --tag v1.7.3 --notes-file -`、`python tools/test-release-meta.py`

## 文档

| 内容 | 位置 |
|------|------|
| 文档地图（**先看这里**） | [`docs/README.md`](docs/README.md) |
| 待办与代码审查遗留项 | [`docs/TODO.md`](docs/TODO.md) |
| 语音合成（TTS）设计、模型包与生成管线 | [`docs/tts/`](docs/tts/) · [`tools/tts/README.md`](tools/tts/README.md) |
| 1.8.0 真机验收记录（已归档） | [`docs/archive/checklists/2026-11-15-tts-device-test-1.8.0.md`](docs/archive/checklists/2026-11-15-tts-device-test-1.8.0.md) |
| 旧版本迁移（1.7.x → 1.8.0）说明与移除计划 | [`docs/legacy-compat.md`](docs/legacy-compat.md) |
| 变更记录 | [`CHANGELOG.md`](CHANGELOG.md) |
| 第三方组件许可与署名 | [`NOTICE.md`](NOTICE.md) |

## 技术栈

```
Live2D Cubism  ·  Jetpack Compose  ·  Ktor  ·  Markwon  ·  Coroutines  ·  GLSurfaceView
sherpa-onnx  ·  Kotlin 2.2 / AGP 9.3 / minSdk 26
```

## Live2D 模型来源

应用内展示的梅尔 Live2D 模型资源来自社区作品，原始出处：

- [Bilibili — [Live2D模型分享 - 梅娅]](https://www.bilibili.com/video/BV1AoX7BXEaN)

使用该模型时请遵循原作者的发布说明与授权要求。模型版权归原作者所有，与本仓库 MIT 许可证无关。

「外观 → 形象」支持导入你自己的 PNG 立绘或 Live2D 模型包：导入的素材只落在本机、不上传、不随应用分发，其授权与使用范围由导入者自行负责。很多分享出来的模型明确禁止商用与二次传播——请照原作者的发布说明办，别把别人的模型打进安装包或转传给别人。

## 贡献

感谢所有为 MeaPet 做出贡献的开发者，名单见 [CONTRIBUTORS.md](CONTRIBUTORS.md)。欢迎通过 [Issues](https://gitee.com/flexiatom/mea-pet-mobile-fork-fo-pr/issues) 或 [Pull Request](https://gitee.com/flexiatom/mea-pet-mobile-fork-fo-pr/pulls) 参与贡献。

## 许可证

本项目基于 [MIT](LICENSE) 许可证开源。版权按贡献分段持有：原版代码归 llz121517，本社区版发布线上的修改与新增归 FlexiAtom，两行版权声明都保留在 `LICENSE` 里（MIT 要求原版权声明随副本一起分发，所以是追加而不是替换）。

本项目包含 Live2D 等第三方组件，其许可证条款详见 [NOTICE.md](NOTICE.md)。使用 Live2D Cubism Core 需要单独下载并接受 Live2D 专有软件许可协议。应用内 Live2D 角色模型来源见上文「Live2D 模型来源」。
