# MeaPet —— 梅尔桌宠

Android 上的 Live2D AI 桌宠

本项目由 [suan-11/mea-pet-public](https://github.com/suan-11/mea-pet-public) 衍生，安卓端上游为 llz121517 的 mea-pet-mobile；本仓库是独立维护的官方分支，以 `main` 为发布线。两条线签名证书不同、不能互相覆盖安装。

**Next 发布线**：主线仓库为 Gitee [flexiatom/MeaPet-Mobile-Next](https://gitee.com/flexiatom/MeaPet-Mobile-Next) 与 GitHub [MURDERDRONESN-520/MeaPet-Mobile-Next](https://github.com/MURDERDRONESN-520/MeaPet-Mobile-Next)，由 @MURDERDRONESN-520 与 @FlexiAtom 共同维护。本仓库保留作历史发布线——`v1.10.0` 及以前的 Release 与全部历史提交都在这里，既有外部引用不失效。

> **⚠️ 获取渠道声明：本软件仅能从以下官方渠道获取：Gitee（[MeaPet-Mobile-Next](https://gitee.com/flexiatom/MeaPet-Mobile-Next)、历史发布线 [mea-pet-mobile-fork-fo-pr](https://gitee.com/flexiatom/mea-pet-mobile-fork-fo-pr)）与 GitHub（[MeaPet-Mobile-Next](https://github.com/MURDERDRONESN-520/MeaPet-Mobile-Next)、[上游安卓仓库](https://github.com/llz121517/mea-pet-mobile)）。其他任何渠道均非官方渠道，其所造成的后果我们（开发者、贡献者）概不负责。**

Vibe Coding 项目

---

## 功能

- **快速启动** — 启动页承担桌面入口：窗口即开即显（MD3 花朵变形加载动画 + 下方进度），设置快照、形象定源与模型加载走后台流水线、就绪即进主界面（GL 首帧直接拿到已加载的模型，不再空等）；任一环超时或失败照常放行、不卡启动；全应用加载指示统一为同一套花朵变形动画
- **Live2D 模型** — 自研 Ayagami（Rust + wgpu）渲染 Live2D 模型文件，不依赖 Live2D 官方 SDK；支持触摸交互、视角跟随与分区语音反馈
- **自带形象** — 「外观 → 形象」可换成你自己的：导入一张 PNG 立绘，或导入一个 Live2D 模型压缩包（zip / rar / 7z / tar / gz 均可，VTube Studio 的目录结构直接可用）。能存多套、随时切回内置，删掉当前这套自动回落；导入时纹理等比缩到所选画质档（**原画质 / 2048 默认 / 1024 / 512**，选原画质则不降、只受设备单张纹理上限约束，代价会在导入结果里按算术写给你看）。主界面与悬浮窗同步切换，悬浮窗尺寸按模型画布比例推导、不再裁切
- **AI 聊天** — 多协议 API（可自建中转；openai-completions / openai-responses / anthropic-messages / google-generative-ai，见「多供应商与模型」），多轮对话、System Prompt、到期待办与日记检索上下文注入；助手回复支持 Markdown / LaTeX 渲染，长按气泡出操作菜单（复制 / 修改 / 撤回 / 多选）；`/compact` 可把较早的对话压成前情摘要；聊天记录本地持久化，重启不丢；生成中点击转圈或按 Esc 可**打断**当前轮次，半截回复即时上屏
- **聊天附件** — 输入框侧边加号附图片（按模型视觉能力发送）或文本 / 文档（转文本），附件落盘随历史回放，多轮追问能回看
- **多供应商与模型** — 并存多个供应商（内置预设 / 自定义端点），`/provider` 管理、`/model` 切换并按供应商分组；推理档位可显式选、未知模型自动探测默认档，思考内容与正文分离展示。支持四种协议（openai-completions / openai-responses / anthropic-messages / google-generative-ai）与流式输出
- **MCP 工具服务器** — 设置页连接远程 MCP（Model Context Protocol）服务器，服务器上的工具出现在聊天模型的可调用工具里；目前只支持 Streamable HTTP，token 存本机、默认不随设置包导出
- **小工具（悬浮菜单一组）** — OCR复制 / OCR朗读 / 整屏翻译 / 清空翻译贴图 / FPS读数五项，各有独立功能开关、整组受总开关控制（关掉则悬浮菜单不显示该组、小工具页子卡置灰）；OCR 两项前置识屏页的本地识字模型，整屏翻译前置本页端侧翻译模型，FPS 读数需 Shizuku 授权；Shizuku 授权激活完成后检测缺失权限、弹卡片询问是否一键补全（不点不动）
- **端侧语音输入（ASR）** — 聊天页「按住说话」在本机识别并填入输入框、不自动发送、不上传；Paraformer 模型 + 词表 + Silero VAD（约 75MB）从本地压缩包导入；麦克风按钮显隐绑功能开关
- **端侧语义嵌入** — 日记检索在本机算向量、不出端；模型从本地压缩包导入，算好的向量为旁挂派生物，删模型不删向量
- **记事本（待办）** — 独立的待办库，用户与 AI 都能记（同一入口）；到点把到期事项注入对话让 AI 主动提起；小米风格四档日历视图（整月 / 月+列表 / 紧凑月历 / 周条，上下拖曳切档），支持关键词 / 时间 / 分类 / 语义检索。旧版「记忆系统」已废止，原有记忆一次性转入日记
- **日记与本地知识库** — 每日事件自动补记生成日记，日记页列表 / 详情 / 编辑三态；「现在写日记」手动补记；检索四路并行（关键词 / 时间 / 分类 / 端侧语义嵌入），空白日合并存储
- **桌面组件** — 桌宠周围可摆可分别调位的小组件：天气（图标 / 图标+温度 / 图标+温度+天气条件三变体，51 个天气码收敛 7 族图标）、记事本（月格日历在待办落日出「待办」黄字，点任意日期就地弹当日待办弹窗，勾选 / 编辑 / 记一条全在弹窗内完成、不跳页）、备忘文字（字号与长宽比档位、行数自适应，同类目允许多条并存）、日记 / 记事本 / 关系入口瓦片、音乐（只摆位 + 播放 / 暂停）、时钟 / 日历 / 地点 / 小游戏
- **小游戏** — 五子棋 / 中国象棋 / 围棋等五款棋，棋风与 AI 节奏可在对话页调整，围棋 9 / 13 / 19 路一键切换，带规则页、提示与终局摘要
- **每日开场白** — 启动时的问候：注册式多源 + RSS 资讯源，无实质输入时走本地动态兜底响应（零 API 调用，随日期 / 节日 / 时段变化），独立设置页可开关与增删订阅源
- **本地语音合成（TTS）** — 梅尔音色端侧离线朗读，完全不走云端；模型按需下载或从本地压缩包资源包导入，主界面 / 悬浮窗可独立开关，支持语速调节与喇叭快捷静音
- **音乐播放** — SAF 导入本地曲库（ogg / mp3 / m4a / flac / wav / opus 六种格式），media3 后台播放（并入现有前台服务的那条通知、不另起常驻媒体通知），主界面菜单进音乐页（列表 / 播放控制 / 音量百分比弹窗 / 长按拖曳排序 / 封面缩略），退出时按设置自动关音乐；另有只带摆位与播放 / 暂停的最小音乐小组件；曲库随备份「音乐」类别走
- **识屏** — 通过无障碍服务读当前屏幕（节点文字 / 本机 OCR / 整屏交给你配置的模型），总开关默认关、黑名单可逐应用排除；可关键词触发、悬浮菜单触发，也可开周期自动档
- **单击取诗** — 单击桌宠按概率取一句诗（一言 Hitokoto），可配搜索通道与开发者选项里的概率档
- **数据与备份** — 常驻加密（落盘数据整体加密，可开可关，逐路续传迁移）+ 加密导出包（设置 / 对话 / 记事本 / 日记（知识库）/ 记忆（过渡类别）/ 壁纸 / 形象 / 助手头像 / 聊天附件 / 音乐 / 本地状态 / 凭证），换机可导入恢复；入包口径是「不能从官方重新获取的都算用户数据、都要进包」，API Key 等敏感凭证单列「凭证」类别、默认不勾选；旧记忆导入时自动转入日记，数据格式统一登记并走单向向前转换链；数据页管理节支持 11 类数据按类清除（确认闸 + 现存量读数）
- **背景壁纸** — 主界面聊天背景支持相册选图与模糊调节（仅主界面生效，悬浮窗保持透明）
- **聊天气泡透明度** — 主页气泡透明度可调（20%–100%）
- **多主题配色** — Material You 动态取色 + 多套预设色板，支持浅色 / 深色 / 跟随系统；浅色配色已通过 WCAG 对比度校验
- **悬浮窗模式** — 前台 Service 浮窗常驻，拖拽 / 捏合缩放，长按进入边框编辑（四角手柄拖拽调大小，角色在窗内等比缩放）；双击唤起悬浮菜单（关闭悬浮窗 / 唤起输入 / 锁定·解锁 / 透明度 / 识屏 / 小工具组），快速三击直接关闭；锁定后悬浮窗触摸全穿透到下方应用（连点窗体 5 次也会弹出询问，解锁在设置里）；进应用自动摘窗、退出自动重建窗（位置与大小保留）；悬浮窗内可直接输入聊天，AI 回复以带尾巴的气泡显示在人物旁，配色跟随主题
- **检测更新** — 检查地址（releases API 完整 URL）由用户在「关于」页自填，**留空 = 不检查**；填了才会启动静默检查、发现更新才提示，关于页也可手动检测
- **隐私** — 不接统计 SDK；可查看隐私政策、导出日志；首启的统一知情页一次性展示「已启用但没告知过」的出端功能（出厂默认：日记生成、检查更新、每日开场白），做出选择后永不再问；默认关闭的功能首开不出现，之后在设置页拨开关、告知在下次启动的统一页

## 开始使用

### 前置要求

| 项目 | 要求 |
|------|------|
| **Android 版本** | 8.0（API 26）或更高 |
| **API 端点** | 一个可用的模型服务端点（openai-completions / openai-responses / anthropic-messages / google-generative-ai 四种协议之一；可自部署或使用第三方服务，本地模型可无 Key） |
| **构建工具**（手动编译需要） | JDK 21+、Android SDK 36+、Gradle（可使用 wrapper）；改渲染后端才额外需要 Rust + Android NDK 29 |

### 获取方式

#### 方式一：下载发行版（推荐）

从 [Gitee Releases](https://gitee.com/flexiatom/MeaPet-Mobile-Next/releases) 或 [GitHub Releases](https://github.com/MURDERDRONESN-520/MeaPet-Mobile-Next/releases) 下载最新的 APK 直接安装，无需自行编译；`v1.10.0` 及以前的历史版本在[旧发布线 Releases](https://gitee.com/flexiatom/mea-pet-mobile-fork-fo-pr/releases)。

#### 方式二：手动编译

**1. 克隆仓库**

```bash
git clone https://gitee.com/flexiatom/MeaPet-Mobile-Next.git
cd MeaPet-Mobile-Next
```

（Next Gitee 仓建立初期，也可克隆历史发布线 [mea-pet-mobile-fork-fo-pr](https://gitee.com/flexiatom/mea-pet-mobile-fork-fo-pr.git)，`v1.10.0` 及以前的全部历史与 tag 都在那里。）

**2. 编译 APK**

模型渲染用的 Ayagami 原生库（`app/src/main/jniLibs/<abi>/libayagami_android.so`）**已随仓库提交**，克隆下来直接编译即可，不需要下载任何 Live2D 官方 SDK 或专有核心库。

```bash
./gradlew assembleDebug
```

<details>
<summary>只有改动渲染后端时才需要重新生成 .so（可选）</summary>

渲染后端源码在 `tools/ayagami-android/`（Rust cdylib，vendored ayagami 0.2.0 + wgpu 29）。改过它才需要重新交叉编译：

```bash
cd tools/ayagami-android
cargo build --release --target aarch64-linux-android
cargo build --release --target armv7-linux-androideabi
cp target/aarch64-linux-android/release/libayagami_android.so ../../app/src/main/jniLibs/arm64-v8a/
cp target/armv7-linux-androideabi/release/libayagami_android.so ../../app/src/main/jniLibs/armeabi-v7a/
```

需要 Android NDK（linker 路径见 `tools/ayagami-android/.cargo/config.toml`）。

</details>

**3. 安装**

```bash
adb install app/build/outputs/apk/debug/app-debug.apk
```

### 配置

应用安装后，在设置页按分组配置。设置页采用二级导航：根页为「供应商 / MCP / 小工具 / 对话 / 开场白 / 外观 / 语音 / 音乐 / 识屏 / 数据与备份 / 地点 / 关于」十二个功能域入口（每项显示当前状态摘要，如模型名、服务器数、小工具开关、主题、发声开关、音乐开关、识屏开关、版本号），点入对应子页进行详细设置；隐私政策全文在「关于」再往里一层。解锁「开发者选项」后会在根页末尾多一项。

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

#### 音乐

主界面菜单「音乐」进入音乐页：SAF 添加本地曲目（ogg / mp3 / m4a / flac / wav / opus 六种格式，`MusicLibrary.FORMATS`），列表长按拖曳排序，音量按百分比弹窗调节，封面自动读取并缓存缩略。后台播放走 media3，并入现有前台服务的那条通知（不另起常驻媒体通知）。设置页「音乐」子页两把开关：**退出桌宠自动关音乐**（开着：桌宠在后台且没有悬浮窗时结束播放）与**锁屏继续播**（开着：悬浮窗挂着时锁屏继续播）。另有最小音乐小组件（只摆位 + 播放 / 暂停）。

#### MCP

设置页「MCP」连接远程 MCP（Model Context Protocol）服务器：服务器上的工具会出现在聊天模型的可调用工具里。目前只支持 Streamable HTTP；token 存本机、默认不随设置包导出。

#### 小工具

设置页「小工具」：总开关 + 整屏翻译卡（端侧翻译模型导入与目标语言）+ 五项只读一览卡。五项为 OCR复制 / OCR朗读 / 整屏翻译 / 清空翻译贴图 / FPS读数，各有独立功能开关；总开关关掉时悬浮菜单不显示「小工具」组、页内子卡置灰（界面照渲染）。前置条件逐项标注：OCR 两项指「识屏」页的本地识字模型，整屏翻译指本页模型，清空贴图跟整屏翻译，FPS 读数需 Shizuku 授权。

#### 语音输入（ASR）与语义嵌入

ASR（按住说话）的模型卡与开关落**对话页**：Paraformer 模型 + 词表 + Silero VAD（约 75MB）从本地压缩包导入，识别结果只填进输入框、不自动发送，语音只在本机处理、不上传；麦克风按钮显隐绑功能开关。语义嵌入同样落对话页：日记检索在本机算向量、不出端，算好的向量为旁挂派生物，删模型不删向量。

#### 地点

设置页「地点」按省 / 市 / 区县 / 街道（可选）四级选位置，供地点与天气小组件使用（四级数据随 APK 分发，来源见 NOTICE.md）。未设置时组件显示占位。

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
| **下载模型** | 从 `app.ttsModelBaseUrl` 配置所指的下载地址拉取上述 6 个文件（约 84MB；ONNX Runtime 原生库随 APK 打包，无需下载），支持断点续传。该地址在 `local.properties` 里配置（示例见 `local.properties.example`），**未配置的构建里下载按钮置灰**，只能走本地导入 |
| **从本地导入** | 网络受限无法访问 GitHub 时，从本地压缩包资源包导入（详见下文「本地导入」）。导入完成后自动切换为就绪状态 |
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
| **图像通道（OCR）** | 截屏像素在本机识字的行 | 独立子开关、默认关；需 Android 11+ 且从本地压缩包导入 PP-OCRv4（约 15MB）。**像素不出设备** |
| **云端视觉** | 整屏画面直接交给模型看 | 独立 opt-in、默认关；**画面会发送到你配置的 API**。可先「检测识图能力」自动判定聊天模型能不能看图；也可勾「用单独的识图模型」走两模型支（先描述画面、再交聊天模型）。连续失败 3 次自动回退本地识屏 |

另有**本地识图**（端侧 SmolVLM2，四件套约 262MB，只从本地压缩包导入）：在触发识屏时在本机看图并补一句画面描述，多花 10 秒上下，同样**不上传**。

**触发方式**：① 聊天页说话命中「你看…屏幕上」这类关键词；② 双击悬浮桌宠打开菜单里的「识屏」；③ 周期自动档（独立开关、默认关）——每隔 x±随机 P 秒自己看一眼，熄屏跳过、上一次还没回话就跳过这一拍、读不到也不吵你。

**黑名单**（第三级页）：反向勾选——列表里勾着＝可读，取消勾选＝绝对不读，任何触发路径都不例外。出厂黑名单为空。

**明确不做**：不绕过 `FLAG_SECURE`（受保护窗口就是读不到）、不做持续录屏、不在熄屏时读、自家窗口在前台时不读自己；读到的画面**不进对话历史、不留存到磁盘**（只在运存里留最近 5 帧供追问，进程被杀即丢）。

#### 关于

「关于」子页集中了应用信息、更新与隐私入口：

- **应用信息** — 版本号、技术栈等。
- **更新** — 检查地址（完整 releases API URL）由用户在此自填，**留空 = 不检查**；填了才会在启动时静默检测新版本、发现更新才提示（可关闭自动检查）；此处也可手动「检查更新」（按钮 + 进度 + 结果文案与发布页链接）。默认预置的地址指向旧发布线（`mea-pet-mobile-fork-fo-pr` 的 releases），跟 Next 线发布的用户建议自行改为 Next 仓地址。
- **隐私与数据** — 查看隐私政策全文（再往里一层）；导出日志打包为无密码 zip（含设备 / 版本头信息、native 崩溃 tombstone、logcat），便于反馈问题。

## 发布

提交检查由 GitHub Actions 的 [Build](.github/workflows/build.yml) 与 [Tests](.github/workflows/tests.yml) 自动运行（Debug APK 构建 + JVM 单测）；发布仍走本地构建 + 手动上传 Gitee Release。

**1. 准备**：在根目录放好 `keystore.properties`（从 `keystore.properties.example` 复制填写）；确认 `app/build.gradle.kts` 的 `versionName` / `versionCode` 已递增到目标版本。

**2. 本地构建签名 + 生成 Release 文案**：

```bash
tools/build-release.sh                 # 三档全打（v7a / v8a / both）
ABIS="v8a" tools/build-release.sh      # 只打一档
NOTES=off tools/build-release.sh       # 跳过文案生成
```

产物落到 `dist/MeaPet-v<版本>-<ABI>.APK`。脚本从 `versionName` 读版本号、用 `keystore.properties` 签名，未签名会直接报错。产完 APK 后脚本自动调用 `tools/release_meta.py --draft` 生成文案草稿 `dist/RELEASE-NOTES-v<版本>.md`（含三档大小与 SHA-256）。

`tools/build-release.ps1` 是 `build-release.sh` 的 Windows 镜像（口径相同：产物名、签名来源、文案生成，`-Notes off` 跳过），**但未在本维护线验证过**——维护线只跑过 sh 版，ps1 供自备 PowerShell 的 Windows 使用者参考、可用性自行确认；改动两个文件须同步。

**3. 打 tag 后定稿文案并自检**：

```bash
git tag -a v1.8.4 -m "v1.8.4 / 2026-12-02"
python tools/release_meta.py --tag v1.8.4 --notes-file dist/RELEASE-NOTES-v1.8.4.md   # 正式正文
python tools/test-release-meta.py                          # 自检
```

**4. 上传**：在 [Gitee MeaPet-Mobile-Next Releases](https://gitee.com/flexiatom/MeaPet-Mobile-Next/releases) 手动建 Release（GitHub [MURDERDRONESN-520/MeaPet-Mobile-Next](https://github.com/MURDERDRONESN-520/MeaPet-Mobile-Next/releases) 同步一份），标题形如 `v1.11.0 / 2026.12.x`，正文粘贴 `dist/RELEASE-NOTES-v1.11.0.md`，把 `dist/` 下三档 APK 作为附件上传。正文的 SHA-256 列应在上传后与附件复核（附件重传可能换包）。

**5. 推送**：`git push origin main v1.8.4`（tag 已在步骤 3 打好）。

tag 须在 `main` 上、与 `versionName` 一致；`versionCode` 须递增。带后缀的 tag（`v1.8.4-beta1`）标为预发布，不占 Latest，也不影响「检测更新」。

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
Ayagami(Rust + wgpu)  ·  Jetpack Compose  ·  Ktor  ·  Markwon  ·  Coroutines  ·  GLSurfaceView
sherpa-onnx  ·  Kotlin 2.2 / AGP 9.3 / minSdk 26
```

## Live2D 模型来源

应用内展示的梅尔 Live2D 模型资源来自社区作品，原始出处：

- [Bilibili — [Live2D模型分享 - 梅娅]](https://www.bilibili.com/video/BV1AoX7BXEaN)

使用该模型时请遵循原作者的发布说明与授权要求。模型版权归原作者所有，与本仓库 MIT 许可证无关。

「外观 → 形象」支持导入你自己的 PNG 立绘或 Live2D 模型包：导入的素材只落在本机、不上传、不随应用分发，其授权与使用范围由导入者自行负责。很多分享出来的模型明确禁止商用与二次传播——请照原作者的发布说明办，别把别人的模型打进安装包或转传给别人。

## 贡献

感谢所有为 MeaPet 做出贡献的开发者，名单见 [CONTRIBUTORS.md](CONTRIBUTORS.md)。Next 线的 Issues / Pull Request 走 [GitHub MURDERDRONESN-520/MeaPet-Mobile-Next](https://github.com/MURDERDRONESN-520/MeaPet-Mobile-Next/issues) 或 [Gitee flexiatom/MeaPet-Mobile-Next](https://gitee.com/flexiatom/MeaPet-Mobile-Next/issues)；旧发布线的既有 Issue 编号留在原仓库不迁。

## 许可证

本项目采用**逐文件双许可证**（per-file dual license），自 tag `pre-apache-2.0`（MIT 截止点）之后生效：

| 文件头标注 | 适用文件 | 许可证全文 |
|---|---|---|
| `SPDX-License-Identifier: Apache-2.0` | 仅 FlexiAtom 持有版权的文件 | [`LICENSES/Apache-2.0.txt`](LICENSES/Apache-2.0.txt) |
| `SPDX-License-Identifier: MIT` | 含其它贡献者（llz121517、furina315、白喵喵喵喵、MuXue 等）贡献的文件 | [`LICENSES/MIT.txt`](LICENSES/MIT.txt) |

每个源文件的头部 SPDX 行是该文件的权威许可声明；仓库根的 [`LICENSE`](LICENSE) 是 Apache-2.0 原文（给工具识别项目主许可证用），两份全文都在 `LICENSES/`。

判定依据是 `git log --follow` 的作者与 `Co-Authored-By` 署名：只要出现非 FlexiAtom 的作者，该文件即保持 MIT——不经其他版权持有人同意不单方改变其作品的许可条款。`pre-apache-2.0` 及之前的所有提交一律为 MIT。边界与脚本见 [`tools/license_headers.py`](tools/license_headers.py) 与 [`NOTICE.md`](NOTICE.md) 的 Project Copyright 节。

本项目包含第三方组件，其许可证条款详见 [NOTICE.md](NOTICE.md)。模型渲染用的 Ayagami 已 vendored 进仓库（上游 MIT OR Apache-2.0，本仓库按 Apache-2.0 侧分发，署名与两份许可原文随 `tools/ayagami-android/vendor/` 一起带走）；不再需要单独下载 Live2D 官方 Cubism Core。应用内 Live2D 角色模型来源见上文「Live2D 模型来源」。
