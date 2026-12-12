# 贡献者

感谢每一位为 MeaPet 付出时间与精力的人，以下名单按加入贡献的时间排序。

**当前维护者**：[@MURDERDRONESN-520](https://github.com/MURDERDRONESN-520) 与 [@FlexiAtom](https://gitee.com/FlexiAtom)。

**这个仓库是独立维护的社区分支**：1.7.3 起由
[@FlexiAtom](https://gitee.com/FlexiAtom) 在本仓库（Gitee）建立独立发布线；
Next 发布线起由 **@MURDERDRONESN-520 与 @FlexiAtom 共同维护**。
原签名证书不随项目移交，故各发布线不能互相覆盖安装。
因此下表里标着 `PR #n` 的条目属于**上游仓库的历史记录**，在本仓库里查不到那些编号；
1.7.3 之后的工作以版本号标注。


|                                                         头像                                                          | GitHub                                     | 贡献                                                                                                       |
|:-------------------------------------------------------------------------------------------------------------------:|--------------------------------------------|----------------------------------------------------------------------------------------------------------|
| <img src="https://github.com/llz121517.png?s=48" style="width:48px;height:48px;border-radius:50%;" alt="llz121517"> | [@llz121517](https://github.com/llz121517) | 上游项目作者（1.7.2 及更早），整体架构、功能开发与维护 |
| <img src="https://github.com/starmiaoa.png?s=48" style="width:48px;height:48px;border-radius:50%;" alt="starmiaoa"> | [@starmiaoa](https://github.com/starmiaoa) | 记忆 / 聊天 / 悬浮窗 / 设置链路关键缺陷修复，获取模型列表，`/v1` API 路径自动拼接（PR #5 等）                                              |
| <img src="https://gitee.com/FlexiAtom.png" style="width:48px;height:48px;border-radius:50%;" alt="FlexiAtom"> | [@FlexiAtom](https://gitee.com/FlexiAtom) | System Prompt 恢复默认（PR #7）；**1.7.3 起本社区版维护者**：社区版接手与发布线迁移（署名、仓库地址、更新检查地址改为用户自填并吃 Gitee 返回形状、新签名证书），1.8.0 的识屏（三通道 + 端侧 OCR / 本地识图 + 隐私边界）、自带形象导入（PNG / Live2D zip、画质档、一包多套、GBK 条目名）、常驻加密与加密导出导入（含形象进备份、导入不再被体积闸挡住）、五段新手引导、主界面摆位、`/compact` 压缩上下文、消息级操作（撤回 / 修改 / 多选 / 复制）与发送失败保留、关于页可读 MIT 与第三方声明、移除友盟统计、构建可移植性（CJK 资源名、AGP 9 生成 assets 通路）与 476 项单元测试 |
| <img src="https://github.com/furina315.png?s=48" style="width:48px;height:48px;border-radius:50%;" alt="furina315"> | [@furina315](https://github.com/furina315) | 助手消息 Markdown / LaTeX 渲染 + 气泡文字选择复制（PR #11）；设置界面二级导航重构、ErrorBubble 错误卡片、浅色配色 WCAG 对比度修复、21 个矢量图标（PR #12）；Temperature 参数说明气泡（PR #16）；48 项代码审查的问题复核与修复（PR #18、#20）：系统气泡寿命反向延长、失败消息回滚与重试重复、网关错误详情可见性、宽表格分段横向滚动等；代码审查进度与待办文档（PR #21） |
| MuXue | MuXue &lt;3796760235@qq.com&gt; | 源码检查报告（MP-S01 附件重试按 turnId 整轮解析、MP-S02 clear 后重启首轮不带旧消息、MP-S03 流内失败不写成功历史 + SSE 增量解析）的产出，修复移植入 1.10.0（见 CHANGELOG，提交署名 Co-Authored-By） |
| <img src="https://github.com/MURDERDRONESN-520.png?s=48" style="width:48px;height:48px;border-radius:50%;" alt="MURDERDRONESN-520"> | [@MURDERDRONESN-520](https://github.com/MURDERDRONESN-520) | **Next 发布线共同维护者**：Android 文件调用改造（导入时锁定系统「文件」选择器，不可用时回退系统默认）、形象导入类型识别（按文件内容区分图片与 Live2D 包，并把识别结论回显给用户）、UI 优化；Next 线仓库建立与文档（README、构建说明、Ayagami 重写方向评估） |

---

## 反馈致谢

内置文件选择器（`built-in-file-picker`）这项功能来自一位 **vivo 机型反馈用户**：该 ROM 用自家「安全」
选择器替换了 SAF，选文件功能整层失效。这位用户在真机上逐级排除了口令、包体、网络、权限等变量，
并把厂商选择器改动 SAF 语义的实际读数提供给维护者，使根因得以确认——「SAF 的**选择器组件本身**是
厂商可替换的」，而不是我方用法有误。据此才有了「所有文件访问权限 + 自建选择器」这条行业通解。
未留署名，特此致谢。

---

## 参考来源

部分实现参考了社区公开的成熟做法，出处注明如下。

| 来源 | 参考内容 |
|------|----------|
| [@atifmahmood29](https://github.com/atifmahmood29) — [`FloatingWindow.java`](https://github.com/atifmahmood29/overlays-floating-window-like-facebook-messenger/blob/master/app/src/main/java/innovativepocket/com/systemalertwindow/FloatingWindow.java)（[完整仓库](https://github.com/atifmahmood29/overlays-floating-window-like-facebook-messenger)） | 悬浮输入条「按需聚焦」的窗口 flag 组合：带 `FLAG_WATCH_OUTSIDE_TOUCH` 以收取窗外触摸的 `ACTION_OUTSIDE`，再按需切换 `FLAG_NOT_FOCUSABLE` 并 `updateViewLayout` —— 窗口既能弹软键盘，又不长期占着焦点挡住下层应用。本项目只借鉴该思路，代码为自行实现（`app/src/main/java/com/meapet/mobile/live2d/overlay/OverlayInputFocus.kt`） |
| AOSP DocumentsUI（`platform/frameworks/base` → `packages/DocumentsUI`，Apache-2.0） | 内置文件选择器的交互语义标杆：roots、面包屑、目录优先列表、隐藏过滤、搜索、排序、MIME 组过滤、排除 `Android/data` 与 `Android/obb`。DocumentsUI 是 privileged 系统应用、编译不进普通 APK，本项目只抄语义、用 Compose material3 自行实现（`app/src/main/java/com/meapet/mobile/storage/`、`ui/component/BuiltinFilePickerPage.kt`）；详见 NOTICE.md |
| [deepseek-ai/deepseek-harness](https://github.com/deepseek-ai/deepseek-harness) | 请求/会话底层架构语义的标杆：流式 SSE 按空行切完整帧（照 `sse.ts` 的 `parseSse`）、session event append-only 日志与 `deriveMessages()` 投影、请求三路径的 setttle-then-commit、interceptor waterfall 与重试冻结证据复用、inbox 排队、core/tools 受保护执行与 outcome 归一化、agent events/scope、compaction 事务括号与孤儿锁检测。表层 UI 按手机端重设计，底层逐项对齐；代码均为本项目自行实现（`app/src/main/java/com/meapet/mobile/chat/pipeline/`、`chat/tools/`） |

---

## 如何贡献

欢迎通过 [Issues](https://github.com/MURDERDRONESN-520/MeaPet-Mobile-Next/issues) 反馈问题、提出建议，
或直接提交 [Pull Request](https://github.com/MURDERDRONESN-520/MeaPet-Mobile-Next/pulls)；
报障与请求都发到**本发布线**的仓库——这里才是 Next 线的维护方，把 Issues 导去上游仓库对本版的问题没人应答。
被合并的贡献会出现在上面的名单中。

报障前请先核对「关于」页的版本号与本仓库发布线一致：本社区版与上游的包**签名证书不同**，
两者不能互相覆盖安装，混着装时看到的差异不是 bug。
