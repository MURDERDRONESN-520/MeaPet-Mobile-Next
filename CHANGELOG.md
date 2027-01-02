# Changelog

All notable changes to this project will be documented in this file.

The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.1.0/),
and this project adheres to [Semantic Versioning](https://semver.org/spec/v2.0.0.html).

该项目的所有重大更改都会记录在此文件中。

格式基于 [Keep a Changelog](https://keepachangelog.com/en/1.1.0/)，
本项目遵循 [语义化版本控制](https://semver.org/spec/v2.0.0.html)。

---

## [Unreleased]

### Added

- **只表述真实存在的部分，不制造「本该有日记」的虚假共识（2026-12-30 人裁，射程含两处）**：`KnowledgeInjector` 的 `CLARIFY_THEN_BACKFILL` / `NO_ENTRY_IN_WINDOW` 不再注入「日记里没有…不要编造」「那几天的日记一条都没记…不要现编」块，三条空出路一律 `null`（块缺席）；命中块同步去掉 `groundingNote` 的「条目里没有的细节就说不知道，不要编」，保留真实条目的 `referenceNote` 分寸。`OpeningGenerator` 与 `TalkNowGenerator` 的 systemPrompt 去掉「不编造 / 不硬编内容」禁令。理由：声明空集并禁止编造会先预设模型认为应该有日记，再把该预设钉成共识；真实部分才进文本，包括其预设。`KnowledgeInjectorTest` 同步改钉三语命中块非空、三条空出路全缺席。全量 252 XML tests=1764 / 1 skipped / 0 failures。

- **开发者选项：重置开场白当日守卫（2026-12-30 反证 3 路由格复跑用）**：adb 在本机 HyperOS 上无法写 app 私有 DataStore（`run-as` 身份 `u0_a363` 的 `runas_app` SELinux 域只读、无 `su`、Shizuku server 未运行，读写诊断见 evidence/self-initiative-system/2026-12-30-dev-reset-opening-guard.md），故按人裁补 App 内入口：`SettingsViewModel.resetOpeningLastDate()` 把 `opening_last_date` 置空（不动开关/告知态/API 配置），`DeveloperSettings` 加按钮与三语文案。用于清掉当日守卫后有实质输入时复跑 M4 开场白 API 生成路由（H1 字面 / H2 未做 API 生成部分的分拆验证）。全量 252 XML tests=1764 / 1 skipped / 0 failures。

- **开场白收编迁移（self-initiative-system M4）**：`MainActivity` 直调 `openingController.runIfNeeded()` 退役，新建 `initiative/DailyOpeningInstance`（纯事件型，`beatSpec()=null`、`events()=[AppLaunch]`）经内核 `InitiativeEvent.AppLaunch` 派发并走 `tryDispatch` 闸链；`AppContainer.openingReady` 前置门由 Activity 在日记补记 settle + 启动页门控全过后 `signal`，保住「日记先落库、开场白后生成并读昨日回归」，内核与实例不认识 UI 状态。`DailyOpeningRunGuard` 一天一条、NeedsAck、Generated/Fallback 两分支共享 `InitiativeBeatClock.mark()` 全留实例私有；结局经 `AppContainer.openingOutcomes` 单向通道回传 UI 更新 `openingStory`/`reloadHistory()`/`showAckPage`。素材/生成模块（`OpeningSourceRegistry`/`OpeningGenerator`/`ResponseSelector`）由此获得第二消费者（`talk_now` + `daily_opening`），契约零改动；四阶段 M1–M4 全落码。`/quit` 加 `unregister(DAILY_OPENING_ID)`。新增 `DailyOpeningInstanceTest` 5 组；全量 252 XML tests=1764 / 1 skipped / 0 failures。**真机反证 3 拆判（2026-12-30，人否决「整行判绿」）**：判绿 = 响应系统（NPC 响应表+随机池的本地兜底 `ResponseSelector`）与触发/守卫/结局投递——热启动 `dispatch event=app_launch id=daily_opening` → `beat id=daily_opening result=dispatched` → 无实质输入走本地兜底、`opening_last_date="2026-12-30"` 落盘、对话库无新 assistant 消息、人目视兜底面板弹出；同日二次热启再派发但无 `OpeningController` 输出、面板不弹出。第三轮补路由格判绿（开发者选项清当日守卫 + 备好昨日日记后热启动）：`16:47:33.492 OpenAiCompatibleClient: chat request path=…/v1/chat/completions` + `KtorTiming: start url=…/v1/chat/completions`，守卫落 `"2026-12-30"`，对话库最新 assistant 消息引用「昨天你的日记里写的是『今日无事』」（Generated 落历史 + `YesterdayDiarySource` 素材实证），人确认成功调用 API——前两轮拆出的 H1 字面问题 / H2 没做 API 生成部分均排除，**反证 3 整行全绿**。反证 5 共存整格仍待人工验收。

- **请求 Shizuku 权限按钮归位权限页功能开关块（2026-12-29 人裁更正）**：仅把识屏总闸卡 `ShizukuStatusCard` 的「请求 Shizuku 权限」按钮与四态/授权结果监听并入功能开关块已有的 `ShizukuRow`（左侧四态显示权限到位、右侧按钮常驻：未授权显示「授权」并请求权限，已授权显示「已授权」且点击幂等回读（被拒反馈仅未授权态出现），删除重复的 `ShizukuStatusCard`；「启动无障碍」按钮（Shizuku 补救授权串+回读）留在识屏总闸卡原位不动。

- **识屏页总开关位置独立块（2026-12-29 人裁）**：识屏总闸卡在设置页重构时整卡搬去「权限管理」（`PermissionSettings.kt:115`），识屏页找不到总开关；识屏页 `SettingsPage.SCREEN_RECOGNITION` 在 `!state.screenRecEnabled`（**仅没打开时**，打开后消失）多显示一个与既有独立块同形式、无功能的 `SettingsCard`，文案「识屏总开关在权限页下面」（三语 `settings_screen_master_in_permissions`）。

- **实例自治、注册即上线（self-initiative-system 微服务式解耦，人裁 2026-12-29）**：「节拍」与「在场需求」完全无关，不该绑在同一函数——旧 `AppContainer.ensure/disarmInitiativePresence` 把内核 start、noop/talkNow/cycleScreen 三条节拍与 `acquire/release(INITIATIVE_CONSUMER)` 写死在一起，使在场需求成为所有实例的隐式宿主（档1/档2 不复活连坐停节拍）、且增减实例必须改总控函数，违反提案「新增发起 = 注册一个实例、不改内核」「注册即上线」。改：`InitiativeInstance` 加 `beatSpec(): BeatSpec?`（实例自带周期参数现读、null = 纯事件型）；`InitiativePacer` 改收 `tryDispatch` 函数槽、归内核持有；`InitiativeKernel.register` 自动排程、`unregister` 撤注册与节拍、`reschedule(id)` 现读实例 `beatSpec`（内核不认设置键）；三实例各自实现 `beatSpec()`；`ensure/disarmInitiativePresence` 退化为只 `acquire/release` 保活消费者，warmUp 无条件注册实例并各自订阅参数 Flow；`/quit` 改 `unregister`。I7 三档只裁决保活注册表那一个消费者，与实例节拍彻底分离。新增 `InitiativeKernelTest` 虚拟时间钉「注册即上线 / 撤注册 / 重排现读 beatSpec」，`CycleScreenInstanceTest` 补 `beatSpec()` 下限；全量 251 XML tests=1759 / 1 skipped / 0 failures。

- **周期识屏收编迁移（self-initiative-system M3）**：既有 `FloatingLive2dService.startAutoScreenLoop` 退役，改注册 `initiative/CycleScreenInstance` 由 `InitiativePacer` 统一供拍——节拍宿主由窗服务变为自发起系统（旧两实例获独立生命周期），熄屏归内核 `InteractiveGate`（`skipped:screen_off`）、单拍在途归 pacer（`skipped:inflight`）、开关 `screen_auto_trigger_enabled` 归 A4 第 1 闸（`skipped:disabled`）、失败静默沿用；参数在实例、改设置经两 Flow 即时重排（参数未变不重排以免重置相位）。`FloatingLive2dService` 退化为呈现宿主（`runAutoScreenOnce` 通道，无窗时仍跑 `screenAskFlow.askAndSend` 落历史、不呈气泡），周期模块由此有第二个真实消费者。新增 `CycleScreenInstanceTest` 5 组；全量 251 XML tests=1758 / 1 skipped / 0 failures。真机反证 2（同机同摆位比对节拍与画面）与 I7 接线（档2 关窗撤在场→周期识屏停、档3 关窗仍保活→继续跑）待人工验收。

- **桌宠自发起系统 + 「主动说点什么」（self-initiative-system，M1 骨架 `a78f1c25` + M2 接线 `192c1a76`）**：新增薄内核 `initiative/`（注册表 + 作息/让路闸链 + 守卫 + 每拍一行观测 `TAG=InitiativeKernel`）与周期模块 `InitiativePacer`（`schedule(id, periodMs, jitterMaxMs, onBeat)`；单拍在途、失败静默、被闸的拍整拍跳过不排队）。首个实例 **talkNow**：桌宠周期性主动找主人说一句——素材走开场白既有聚合 `OpeningSourceRegistry`（就地升格，新注册第 5 源 `ChatRecencySource`：近因三重窗 = 最近 6 条 ∧ ≤30min ∧ 未跨 AppLaunch 边界，越界只降级、不删历史），经一次 API 生成；**先落对话历史再路由呈现**（消息即普通消息，可直接续聊）：悬浮窗开着 → 窗侧气泡 + TTS；App 在前台 → 聊天页内重读；其余 → 独立通知渠道 `talk_now`（锁屏可见性 **private**、无权限时降级为只落历史）。设置页「桌宠配置」新增「主动说点什么」卡：总开关 + 「打开软件时也可能说」+ 三滑杆（间隔 300..7200s、随机偏移 0..900s、每天上限 0..10）；出厂默认 30min±5min、日上限 3、最小间隔 10min（实例常量）。首开必经统一知情页告知（AckGate.TALK_NOW）。六键进备份 → `SettingsWhitelist.KEY_COUNT` 110→116。**新的对外可见面**：release 构建开机即有常驻通知 1002「桌宠在场」（自发起的在场需求经保活系统），与 pet-keepalive 期的「无消费者不留常驻」不同。验证（M1+M2 落码时）：全量 248 XML tests=1741 / 1 skipped / 0 failures（新增 12 钉：三重窗各腿、供应者实时性、共享间隔槽、只判不记的守卫、事件交付）；真机冷启读数 `beat … dispatch event=app_launch` → `skipped:no_material`、周期拍实测间隔 1819s、告知页首开弹出并由人处理（prefs 实测 `talk_now_enabled=1 / acked=1`），读数 `evidence/self-initiative-system/2026-12-27-m1-boot-beat.md`、`…-m1-boot-only-round.md`、`…-m2-wiring-static.md`。**生成腿修正（`5dfd2f98` 观测 + 本轮，人裁 2026-12-27/28）**：真机造出素材后每拍都进到生成，但 21 次请求全 `outcome=ReasoningOnly、finish=MAX_TOKENS` —— 生成器当时自带一套 `temperature 0.9 / max_tokens 512 / 不发推理档位与 compat`，即「预设搭话不是正式回答」的残留；人裁定「完全复用即可解决问题（因为本身就是一个东西）」并澄清「复用指复用参数，不是实现（这是独立模块）」，故 `TalkNowGenerator` 保留、参数改为全量现读「当前选择」同源（`getTemperature()` / `getMaxTokens()` / `chatCompletionFor(protocol)` / 档位走 `ChatService.resolveEffortWire` 校验 / `compatFor(model)`），与压缩摘要请求同一先例。契约日志同时补 `finish=` 一格。同轮白捡反证：最后一条聊天 01:17:49 → 01:28/01:36/01:38 三拍素材在位、01:48（距 30.6min）起回落 `skipped:no_material` —— 近因 30min 时间窗实测切换成立。新增 `TalkNowGeneratorTest` 7 钉（参数同源、旧自带值不复现、档位/compat 形状、off 语义、改设置即生效、闸未开不发、真机 ReasoningOnly 形状三次耗尽）。全量 249 XML tests=1748 / 1 skipped / 0 failures。**真机成功格（页内腿）**：`present id=talk_now channel=history ok source=cycle` ×2（03:56:05 与 04:12:26），产物是对话库里的普通 assistant 消息（`injected=0 / summary=0 / failed=0`，可直接续聊）——「都凌晨三点了，主人还在发1，眼睛不累吗？快去睡，明天要是累着可别哭鼻子喵」，引用了主人连发的 `1`，近因聊天作话头实测成立。同轮白捡两格：`skipped:chat_busy`（主人正在连发、API 在途 → 整拍跳过）＝ 让路判据真机坐实；`skipped:no_material` 在聊天冷却 30min 后自动回落 ＝ 近因时间窗坐实。**观测分类修正**：日上限与最小间隔两条守卫原本都报 `quota`，真机 `skipped:quota` 两拍被读成「上限已满」而实际 prefs 上限键缺席（默认 3）、当天只成功 1 次——真凶是 10min 最小间隔，故最小间隔系守卫改报 `min_gap`（拦截行为不变，只让观测分得开）。**overlay 腿真机成功（`232d1cf1` 版）**：`04:53:10 present id=talk_now channel=overlay ok source=cycle`，`dumpsys window` 实测悬浮窗 `ty=APPLICATION_OVERLAY` 在位；同拍 `TtsManager speak(OVERLAY) 进入，content 36 字 → 开关关闭，跳过朗读`（TTS 腿在、被悬浮窗语音开关闸住）。人质疑「无法保证用了气泡」成立：`channel=overlay ok` 只证路由判到 overlay 分支、不证气泡真落窗，`observeOverlaySpeechRequest` 成功路径原本静默 —— 补一行落点读数（`b8585b97`）。通知侧、通知 private 实测、拒权限轮、熄屏轮仍待跑。

- **档3 恒保活（2026-12-29 档3 真机判红后修）**：档3 `ALWAYS` = 「任何情况都复活」即恒保活，但 `markOverlayLastPresent(false)` 此前无论档位都无条件撤在场，故档3 下主动关窗把 `INITIATIVE_CONSUMER` + 两拍 + 闹钟链 + 1002 一并撤掉——恒保活出现例外。修：关窗落假时先读复活档，`ALWAYS` 只落旗标、不撤自发起在场（窗本体由关窗方 release `WINDOW_CONSUMER` 正常撤掉；新进程 `reconcileInitiativePresence` 在 ALWAYS + 旗标假时仍 `revive=true` 补后台在场、`reopen=false` 不凭空造窗）；档1/档2 仍一并撤；`/quit` 由 ChatScreen 独立全撤。真机三档全判绿（档3 `ALWAYS lastPresent=false → revive=true reopenWindow=false` 约 2.4s 内立 `initiative` 需求与 1002、无窗；档3 关窗只落旗标不撤在场；档1/档2 见下条读数）。

- **服务入口门：堵系统重发 crashed service 绕过复活档（2026-12-29 档1 真机判红后修）**：档1 `NONE` 下 App 侧裁决正确判 `revive=false` 并撤在场，但系统随后按 `for start-requested` / `for connection` 重发三个 crashed service（ScreenRecognitionService / FloatingLive2dService / KeepAliveService），直接进服务 `onCreate` 绕过裁决与显式 start 调用方，悬浮窗与 1002 常驻通知全部回归。修法：`FloatingLive2dService.onCreate` 先查注册表 `WINDOW_CONSUMER` 在册、`KeepAliveService.onCreate` 先查 `registry.hasAny()`，无真实消费者即 `stopSelf`（空注册表检查从 `onStartCommand` 前移到 `onCreate`，不给通知栏留 1002）。三条主动开窗路径（主界面开关、复活重开、权限页开关）均先 acquire 后 start；权限页开关原先漏了 `WINDOW_CONSUMER` acquire，补齐并对称 release。读数 `evidence/self-initiative-system/2026-12-29-i7-first-revive-round.md` 档1 轮；修后真机判绿（07:20–07:21 档1 `NONE` + 上次窗在旗标真，系统两轮 `for start-requested` 补发均被 `onCreate dropped` 挡住，活跃 1002 = 0、无窗、手动开窗照常放行）。

- **明确退出一并撤在场（2026-12-29 档2 逆场景真机判红后修）**：档2 真场景（被系统杀→意外复活连窗重开）判绿后，逆场景「上次存在悬浮窗、明确退出后不复活」判红——主动关窗旗标确实落假、窗也撤了，但复活时立起的 `INITIATIVE_CONSUMER` + 两条节拍 + 闹钟链 + 1002 常驻通知未撤，「明确退出」成了只关窗不退出在场，与 `/quit` 全撤不对称。修法：所有旗标写入统一收口 `AppContainer.markOverlayLastPresent`（`Mutex` 串行，杜绝「加窗落真」覆写「关窗落假」的并发竞态）；`present=false`（明确退出）时一并 `disarmInitiativePresence` → 注册表空 → 撤链、停机器、1002 消失。`FloatingLive2dService.markOverlayPresent` 改委托该入口，`onDestroy` 仍不碰旗标（被系统杀不落假）。读数 `evidence/self-initiative-system/2026-12-29-i7-first-revive-round.md` 判红轮；修后真机两格全判绿（真场景 01:53 被系统杀→`revive=true reopenWindow=true` 连窗重开；逆场景 02:53 关窗当下 `registry empty`、新进程 `lastPresent=false → revive=false`，活跃通知 1002 = 0）。

- **在场复活判据更正（2026-12-29 真机反证）**：I7 首轮真机档2 + 上次窗在旗标假（两键缺席＝默认 OVERLAY+false）开机后仍复活。根因是自造的「用户起算免检」：开机时桌面以 MAIN/LAUNCHER 拉起 MainActivity（比 BOOT_COMPLETED 早 1.03s），把复活档整条架空；同根因第二格是服务被杀重启的新进程因 BootWakeupSeen 清零而无条件立在场。人裁「免检的判据错误……用户亲手点开 App 照常在场 = 恒复活，判据仅当存在悬浮窗时」，并给出推理：真问题「如何判定用户希望桌宠一直在场」不可解，假问题「存在悬浮窗」可解且它是用户表达该意愿的结果（有悬浮窗本体作抓手）；假问题可阻断真问题的发生（另有恒复活档出口），解决问题与解决真问题脱钩、真目标达成。据此剪掉 `BootWakeupSeen` / `userLaunchedSeen` / 补仲裁入口，判据收成唯一一格：复活档 + 上次窗在旗标；`AppContainer.reconcileInitiativePresence` 为唯一裁决点，BOOT 抢跑由 `shouldGrabBootSurvival`（纯内存读数）门控以保判红④。读数 `evidence/self-initiative-system/2026-12-29-i7-first-revive-round.md`。

- **在场复活三档（self-initiative-system I7，人裁 2026-12-28）**：修的是「保活把保护做成了复活」——原先进程一起就 `warmUp` 无条件 `acquire(INITIATIVE_CONSUMER)`、BOOT 路径 `onBootWakeup()` 亦无条件 acquire，全仓 release 只有一个 `/quit`，而 `KeepAliveRegistry` 是内存态（声明不残留），于是**上一次真退出的意愿不在任何地方留下痕迹**，每次开机桌宠重新在场；连带第二格：`talk_now_enabled=0` 时照样持前台服务 + 1002 常驻通知 + 闹钟链。新增 `ReviveMode`（纯 JVM 三档：`NONE` 不复活 / `OVERLAY` 上次悬浮窗在才复活（默认，真场景「如果上次存在悬浮窗，就需要在意外情况下复活」）/ `ALWAYS` 任何情况都复活＝被否决的现行为）。判据两格持久化：`overlay_revive_mode` + `overlay_last_present`（加窗成功落真；三击关窗、菜单关窗、主界面开关关窗、权限页开关关窗、`/quit` 落假；**`onDestroy` 刻意不落**——被系统杀时 onDestroy 照跑，在那儿落假会把「意外」写成「真退出」）。真退出与意外的分界照裁决：被系统杀需要复活，但前提是「上次存在悬浮窗」——不滑进「哪怕没有悬浮窗也复活」的纯复活陷阱（出厂旗标 false＝没开过窗的人第一次 BOOT 不复活）。射程（人裁「连同悬浮窗本体一起重开」）：BOOT 复活时 acquire `WINDOW_CONSUMER` 并重起悬浮窗服务；旗标假时 `ALWAYS` 也不凭空造从未存在过的窗。门只装 BOOT 路径——用户亲手点开 App 不算复活、照常在场（`BootWakeupSeen` 区分起算者，用户起算优先于仲裁）。形制「先抢生存、后 reconcile」保住判红④：`onBootWakeup` 仍无条件快 acquire（boot 冷启 cached 态 adj 905、LMK 在 onReceive 后 ~28ms 下刀），复活决策读 DataStore 快照放 `awaitLoaded()` 之后，判「不复活」则撤两条节拍 + release → 注册表空 → 自动撤链、停机器、1002 通知消失。设置页「权限管理 → 功能开关」新增复活档三选一（`FlowRow` + `FilterChipLike`，照五子棋棋风先例）+ 三语文案。两键进备份 → `SettingsWhitelist.KEY_COUNT` 116→118。`ReviveModeTest` 5 组钉（三档真值表 / 陷阱格 / 射程格 / parse 宽容 / 出厂默认同源）。
- **音乐播放（music-player）**：SAF 导入本地曲库并后台播放。格式白名单六种——ogg / mp3 / m4a / flac / wav / opus（`music/MusicLibrary.FORMATS`；opus 于 12-24 追加，不被 mime 兜底改写成 ogg）。曲库本体与元数据 JSON 同目录存 `filesDir/music/`，按身份保档；封面从内嵌图解析（FLAC PICTURE / MP4 covr / Vorbis comment METADATA_BLOCK_PICTURE / RIFF id3 chunk，逐项真样本单测），缩略缓存派生（`MusicCoverThumbnails`）。播放内核 media3 ExoPlayer + `MediaSession`，**并入现有前台服务的那条通知、不另起常驻媒体 FGS**（人裁 12-04）。主界面菜单进音乐页（三段式：列表 / 播放控制 / 设置入口；添加音乐沉底、音量百分比弹窗、长按拖曳排序——人 12-24 三项）。设置页「音乐」子页两开关：退出桌宠自动关音乐、锁屏继续播。最小音乐小组件（只摆位 + 播放 / 暂停，无封面、不进页）。备份新增 MUSIC 类别（整个 `filesDir/music` 打成内嵌 bundle，ATTACHMENTS 先例；人裁 12-23「曲库本体是用户产生、官方拿不到的数据，进包」）。验证：`MusicLibraryTest` / `MusicCoverTest` / 备份 MUSIC 往返钉等；主干全量 1712 tests / 1 skipped / 0 failures（2026-12-25 重跑）。

- **应用快捷方式：悬浮窗 / 设置（app-shortcuts-floating-window-settings）**：长按桌面 App 图标出现两条静态 App Shortcut——人裁 2026-12-17 只做这两条、标准静态 `res/xml/shortcuts.xml` 挂 launcher 长按菜单（钉桌面是 launcher 对条目自带操作，不主动调 `requestPinShortcut`；不做动态 shortcut）。悬浮窗条目走 `toggleOverlay()` 完整权限链后 `startOverlayAndGoBack()` 一步拉起 service 并退后台；设置条目经 `pendingShortcutSettings` 一次性信号直达 `Page.SETTINGS`。两条各带显式 Intent 指向已 exported 的 MainActivity，在 `readTalkIntent`（onCreate/onNewIntent 两路共用的现成分流点）按 action 分流；图标复用现成 `ic_menu_overlay`/`ic_menu_settings`；三语文案。`AppShortcutsContractTest` 5 格；全量 1545 tests / 1 skipped / 0 failures。真机（包 md5 `ac863954`）长按图标+点条目整体确认成功，读数 `evidence/app-shortcuts-floating-window-settings/2026-12-17-real-device.md`。

- **崩溃堆栈捕获与只读展示（crash-stack-trace-activity）**：应用 Java 层意外闪退时，不再只丢 logcat（台账已证真机 logcat 频繁缺行），而是把堆栈写进应用私有 `cache/logs`（自动进 `LogExporter` 既有「最近 5 份保留 + zip 导出 + FileProvider 分享」链路，**零新增留存机制**），并当场拉起新 Activity 只读显示。人裁 2026-12-17 两项：① **常开（所有用户）**，不用开发者选项门控——排除「打扰用户」顾虑（崩溃页是崩溃后才拉起的独立页、只读、不绑定操作，崩溃本就中断操作；形态与仓内既有 40 处 AlertDialog / 3 个 exported Activity 一致），隐私口径与 LogExporter 导出本就打包版本/设备/tombstone 相同。② **只读、手动返回**——显示堆栈、可选中复制、底部返回退出，不自动重启、不绑定操作（符合大多数用户习惯）。实现：`CrashHandler` 注册 `Thread.setDefaultUncaughtExceptionHandler`，**入口即把默认 handler 复位为旧的**——一处同时覆盖递归防护（自身再崩走系统默认、不循环）与落盘失败兜底；拉起页后 `killProcess`+`System.exit`（不交还系统默认以免系统崩溃框盖掉页面）。`CrashReportActivity` 纯 View 只读展示（不读 AppContainer，容器可能正是崩溃源）。失效边界如实登记：native 崩溃（SIGSEGV，如 sherpa JNI）与系统 kill（ANR/OOM/LMK）不走 Java handler，由 `LogExporter` 的 ApplicationExitInfo/tombstone 补位。开发者选项页加 debug-only「触发测试崩溃」按钮（`BuildConfig.DEBUG` 门控，release 不显示）。测试 `CrashHandlerTest` 8 格；全量 1539 tests / 1 skipped / 0 failures。真机反证两格成立（handler 拦得住主线程崩溃进自建页、拉起 1 次无循环崩、按返回正常退出），读数 `evidence/crash-stack-trace-activity/2026-12-17-real-device-verification.md`。

- **MCP 远程工具服务器（mcp-client，官方 Kotlin SDK 版）**：设置根页新增「MCP」页，可添加/编辑/删除/启停远程 MCP（Model Context Protocol）服务器。协议层用**官方 Kotlin SDK** `io.modelcontextprotocol:kotlin-sdk-client-jvm:0.10.0`（`Client` + `StreamableHttpClientTransport`，Ktor 3.2.3 + SSE 插件），不再自己实现 JSON-RPC/SSE；`Client.connect` 完成 `initialize` + `notifications/initialized`，`listTools` 按 `nextCursor` 翻页，`callTool` 结果映射成 `ToolEnvelope` 回灌。**只开放 Streamable HTTP**（SDK 还支持 stdio/SSE/WebSocket，本仓不接线）；stdio 与旧 HTTP+SSE 不做。工具名做 ASCII 化、64 字符截断+哈希、跨服务器去重；工具注册表改成「静态工具 + 每轮现取的动态快照」，刷新/断连不重建 ChatService，刷新期间旧工具仍可用。服务器地址/名称/启用态存 `mcp_servers`（随设置包走），token 存 `mcp_token_<id>` 派生键（归凭证类别、默认不随包导出），`clearCredentials` 一并清。工具结果截断 24k 字符再进历史；单台失败只影响自己并在设置页如实显示原因。为接 SDK 把 Ktor 升到 3.2.3（SDK 带 coroutines 1.10.2 / serialization 1.9.0 / ktor-server-websockets 传递依赖，已登记 NOTICE）。按维护者要求**不保留测试代码**（2026-12-13）；`SettingsWhitelist.KEY_COUNT` 97→98。
- **联网搜索自定义服务（web-search-custom-provider）**：联网搜索滑条从三档扩为四档（关 / DeepSeek / AnySearch / 自定义）。自定义档是纯搜索服务，与另外两档完全独立：服务基础地址、API Key、鉴权协议（OpenAI 兼容 / Anthropic 兼容）单独保存，不需要模型名。请求固定走 `POST {base}/search`（`{query, max_results}`）与 `POST {base}/fetch`（`{url}`）；OpenAI 协议用 `Authorization: Bearer`，Anthropic 协议用 `x-api-key` + `anthropic-version`。响应接受平铺的 `{results:[…]}` / `{title, content}`，也接受 `{code:0,data:{…}}` 包一层；摘要字段兼容 `snippet` 与 `content`（Tavily 用后者），`/fetch` 返回 404 时自动按 `{urls:[url]}` 回退到 `/extract` 并读 `raw_content`。配置随设置备份往返；此前挂在 DeepSeek / AnySearch 上的自定义端点两键退役（旧包静默跳过）。
- **内置文件选择器（built-in-file-picker）**：vivo 等 ROM 用自家「安全」选择器替换了 SAF，选文件功能整层失效。设置「数据与备份」新增「内置文件选择器」开关（默认关，关态现有 SAF 路径一字不改）；勾选后经 Shizuku 一键授予「所有文件访问权限」（无 Shizuku 时回落系统设置专页），九处选文件入口（备份导出/导入、聊天导出、聊天附件、语音包、DLC、形象、头像）改走内置选择器。选择器交互语义抄 AOSP DocumentsUI（Apache-2.0，仅语义、代码自行实现，登记见 NOTICE.md），形态为独立完整页面：顶栏返回/上一级、roots chips、面包屑、搜索、排序、目录优先列表、写侧文件名 +「保存到这里」。内置通道不拉起任何厂商组件（静态钉反证在测试里）。
- **导入空口令彩蛋（import-password-egg）**：备份导入留空口令时回执「请输入文本」、按钮短暂变「滚木密码？」后自动变回；提示走 Toast、不拦原报错。
- **形象导入按内容识别（merge-mea-pet-mobile-n）**：导入立绘/模型包不再看扩展名。新增 `PetImportInspector`：读 16 字节文件头嗅探（PNG / JPEG / GIF / BMP / WebP / HEIF-AVIF / zip 三种本地头），zip 再扫条目数 `.model3.json` 套数，认不出时再给 `BitmapFactory` 一次机会（OEM 的 HEIF 变体、被 ContentProvider 包一层的图）。VM 侧 `importPetLive2d` / `importPetPng` 合并成唯一入口 `importPetForm(uri)`，UI 只交 Uri。修的是三个日常误判：被微信/QQ 存成 `.bin` 或无扩展名的模型包掉进图片分支（报「这不是能解码的图片」）、恰好叫 `xxx.zip` 的图片进解压器（报「包里没有 .model3.json」，说错话）、`.zip.1` 这类后缀变体救不了。识别结论随结果一起回显（「识别为 Live2D 包（2 套模型）」），识别失败不静默——busy 一定落回来。纯 Kotlin 的头嗅探判据钉在 `PetImportMagicTest`。入口的 MIME 组同时放宽为 `*/*`（1.10.0 那三组在导入前就把文件筛掉了，改名样本在选择器里根本选不到——嗅探永远碰不到它最该救的那两类）；内置选择器侧 `extensionsFor` 对 `*/*` 返回「不按扩展名卡」，两侧同口径，钉在 `PetFormPickerMimesTest`。
- **模型包 zip 炸弹防护（merge-mea-pet-mobile-n）**：`PetFormStore` 解压侧加累计字节闸 `MAX_UNCOMPRESSED_BYTES = 1 GiB`，超限即以「这个包解压后体积过大，已中止导入」中止，防畸形包/zip 炸弹写满存储。正常模型包远小于此。

- **立绘基准校准（pet-hitbox-debt）**：调位态长按持有立绘时，右下按钮行新增 ✎（与组件的 ✎ 同一族），点开是一个只有两个数字输入框的弹窗（水平/垂直偏移，单位=占屏宽/高的百分数，正=右/下）。它补的是「contain 把整张图居中」这个假定对可替换立绘不成立的部分——带不对称透明边距的立绘，其角色身体中心与基准框中心错位，命中区、分区 T 交点、可达带带端会跟着错。存储每形象一份（DataStore 派生键 `pet_calib_<选中形象>`，内置形象用固定伪 id），按前缀随备份往返，删形象时连带清派生键；未配置即 (0,0)。校准只作用于基准矩形（哪儿算点到），不挪画面、不进全局摆位、不吃悬浮窗投影。内置手调基准常量 `live2dBaseRect` 与其测试一并退役（它正是「画面/命中分家」的根因）。

### Changed

- **关于页四处更正（人裁 2026-12-25）**：① 「开源图标」署名补自绘——「界面图标大多来自 Material Design Icons (Pictogrammers)…另有若干枚为 FlexiAtom 自绘」（三语同步；名单真值在 `NOTICE.md` 图标节：`ic_menu_compact` / `ic_regenerate` / `ic_copy` / `ic_menu_affection` / `ic_toolbox` 等）；② 「开源许可」节入口行「MIT 许可证全文」改叫「**Apache-2.0许可证全文**」（资源名 `settings_license_mit_full` → `settings_license_apache_full`；打开的页照旧含两份随包全文——根 LICENSE 是 Apache-2.0、`LICENSES/MIT.txt` 是 MIT，Apache-2.0 排前，intro 三语措辞同调）；③ 模型来源后新增「**作者B站主页（FlexiAtom）**」链接（`https://space.bilibili.com/3546846588832503`）；④ 「Live2D 模型来源 / 代码仓库 / 交流 QQ 群」由一链一行改**横排 + 自动折行**（`FlowRow`，`Arrangement.spacedBy(14.dp)`；人此前已裁、被误回退，本次照裁重落并顺带接入新链接）。验证：全量 1712 tests / 1 skipped / 0 failures + assembleDebug 成功。

- **隐私策略「联系我们」补渠道（1.5 → 1.6）**：正文在仓库 Issues 之外补**邮箱**与**作者 B 站主页**两条联系渠道（三语同步）；政策版本与修订日期随文案一起 bump（`PRIVACY_POLICY_VERSION` 1.5 → 1.6、更新日 2026-12-25，照该文件头部「修订必然 bump」惯例）。邮箱与主页地址按仓内既有形制走 BuildConfig 注入（`app.contactEmail` / `app.authorBilibiliUrl`，缺省兜底 FlexiAtom 现值），`AppInfo.contactEmail` / `AppInfo.authorBilibiliUrl` 为单一真值——关于页 B 站链接行与隐私策略共用同一注入，不各写一份硬编码。`local.properties.example` 同步两键。

- **PNG 立绘在悬浮窗对齐 Live2D 尺寸语义（overlay-form-switch-and-png-path）**：此前悬浮窗里 PNG 立绘恒随窗 `contain`，两指捏立绘写 `overlay_art_h_dp` 只改一个 PNG 不读的字段（切回 Live2D 后那一捏才生效）。人裁 2026-12-21「PNG 没对齐 Live2D 的功能，需要对齐」——按 Live2D 现行语义逐条接线：PNG 吃立绘绝对高，新增 `PortraitFit.overlayRect(w,h,aspect,fixedH)` 把立绘按绝对高画、中心钉表面中心、可越窗（与 Live2D `fixedScale` 同语义，越出部分被 GL 裁，捏合时显边框即裁切线，11-15 指令复用）；两指捏 / 长按 resize 现对 PNG 生效，三指与设置页输入照旧只改窗不动立绘视觉大小。悬浮窗侧 PNG 不再套用户摆位（`applyPlacement=false`）——摆位不管悬浮窗（2026-11-02 裁），此前 PNG 分支在悬浮窗里消费 `PetPlacement` 是自伤。首塑比例记进 `measuredRatio`，之后 `applyOverlaySpec` 重算窗尺寸不再把已按形象塑过形状的窗塌回正方形。主界面 PNG 路径零改动（`fixedH<=0` 即退回 `contain`）。验证：`PortraitFitTest` 新增 `overlayRect` 3 钉（绝对高中心钉 / 越窗均匀 / 无 fixedH 回退 contain）；全量 tests=1676 / failures 0 / errors 0 / skipped 1。

- **聊天附件的「本机看」接成 OCR+VLM 两腿，本地指定在前（attachment-local-view-choice）**：人裁 2026-12-20 两笔——①指定权绑既有「启用本地识图」开关，「同时管识屏和识图」：开着它 = 已指定「我的附件图由本机看」，可兑现（本地 VLM 就绪）即落 LOCAL 压过 provider 目录放行，不再只有目录拦住才轮到本地；指定不活跃（没开或模型未导入）落能力判定（目录放行照旧直发），不拦附件。②「OCR 随本地识图绑定的，需要 OCR 和 VLM 一起」——此前附件本机看只接了 VLM 一条腿（OCR 从未进附件链），现 LOCAL 投法同构识屏侧 `composeMerged`：每颗附件产「本机读字」+「本机看图结果」两节合并注（读字在前），请求不带 `image_url`；某条腿缺席（OCR 未导入）只投另一腿、绝不谎称读过字；两腿皆空照旧投「没能看懂这张图」。新接缝 `vision/LocalTextReader`（data URL → 文字），`OcrReader` 实现之（解码复用 `VisionEncoder`、附件无状态栏 skipTop=0 同框选语义）；`localImageMemo` 按腿存——OCR 成功腿不重跑、失败腿（可能是瞬时）下一轮再试补上，逐轮防重推理语义不变。附件链不读「启用图像通道」子开关（那裁的是识屏主动读屏的隐私面，附件像素本就经用户主动递交）。三语文案与开关注释扩成「截屏的画面与聊天里选的图都在本机看」。钉：换 1 条旧契约（`当前模型可看_照旧直发` → `未指定本机看_目录放行照旧直发`）+ 新增 5 条；全量 tests=1673 / failures 0 / errors 0 / skipped 1。
- **「图像通道」整坨从识屏页搬对话页（image-channel-card-move-to-chat）**：载体裁定后这一坨三条通道全部喂对话——云端两枝判的是聊天模型的识图能力（探测探的即当前聊天模型），本地枝同时管聊天附件看图；OCR 格随本地识图绑定同搬（人裁 2026-12-20②），不留在识屏页。判页归属用仓内现成口径（ASR 2026-12-15 / 语义嵌入：模型导入面与开关该和它服务的设置同页）。识屏页剩 Master / AutoTrigger / Blacklist 三卡（2026-11-06 裁的对象是「别把后面几块做成总开关的子项」，卡少一不违它）。卡内形状一字不动：入口恒在、伞闸、二选一互斥与置灰、灰文案出路全原样——搬家只动装配点两处。验证：assembleDebug + 全量 tests=1672 全绿；测试无一断言该卡所在页（`BlockedRegionScrollTest` 的「图像通道」只是历史 bug 名）。

- **渲染后端替换（live2d-ayagami-migration）**：Live2D 模型渲染不再走官方 Cubism SDK，改由自研 Ayagami（Rust + wgpu 的 Android JNI 桥，`tools/ayagami-android/`）直接解析渲染模型文件（`.moc3` / `.model3.json` / `.physics3.json` / `.motion3.json`）。主界面与悬浮窗共用进程级唯一后端（`PetRenderBackend`），每帧出 RGBA 像素由各自的 GL 上下文上传；motion3 求值器按官方格式重写（修掉此前的姿态抽搐），fadeWeight 1s 柔和淡入对齐原 SDK 混合语义。真机画质收口（`live2d-display-quality-fix`）：离屏按探针实测内容 bbox 满幅化，边长从 512 定为 1664（≥ 内容上屏高度，消掉 1.62× 放大 —— 这才是「看起来糊」的主因；中间实验 512→768→1024 与 straight→premultiplied 两组都提升清晰度指标但观感无变化，全部留档），并把每帧逐像素解包删成预乘直通、GLES blend 改 `ONE / ONE_MINUS_SRC_ALPHA`（与上游直绘同口径）。代价：离屏帧耗时约 56ms（1024² 时约 35ms）。
- **悬浮窗双指缩放失效修复（overlay-pinch-zoom-gone）**：真机确诊两层根因。① 内容框量测成功（union 88×211），但建议窗 320×443 大于当前窗 160×274，被旧架构遗留的「建议框反超即坏数据丢弃」闸截住——该闸立于「缩窗 = 削面积」时代（当时有 68.5% 死区可削），后端拿帧迁移后内容本就满幅、前提消失，却废掉 fixedScale，按人裁撤掉。② 撤闸后仍见「开窗约 8 秒内捏了不动」——`measuredUnits` 要等 8s 探针量测才有值，期间 `artPxPerUnit()=0` 走 fit 无视 `artHDp`。按人裁重构初始化：`measuredUnits` 开窗即置为满幅离屏框（`squareCanvas()`，与主界面同口径，和后端 `fit_transform` 已把内容映满离屏一致），两指缩放第一帧就能用；内容框探针加 `overlay_content_probe_done` 布尔键（随备份走），**仅首次**跑一次把窗口/立绘/比例三件回填 spec，之后完全跳过。窗口/立绘大小归落盘 spec 与用户手势（三指/两指），采样本职已被接管。换用满幅框口径使立绘尺寸一次性缩小约 10%（人裁：算初始化，可接受）。

- **SAF 选择器形状修正（saf-picker-openable）**：有用户反馈同一份 APK 在小米上调到原生 `documentsui`，在 OPPO（ColorOS）上被厂商组件接走。取证（`evidence/built-in-file-picker/2026-12-10-openable-missing-static.md`）：APK 内零厂商 UI 代码，但 androidx `ActivityResultContracts.OpenDocument/CreateDocument` 构造的 intent **不带** `CATEGORY_OPENABLE`，而 AOSP DocumentsUI 按 `OPENABLE` 注册——形状不同形，隐式解析在部分 ROM 上改落厂商 picker。现九处入口改走仓内契约子类（补 `CATEGORY_OPENABLE`，形状与上游 filter 同形），每次 launch 带一条与补前逐字同形的 `ActivityNotFoundException` 回落（带 category 在个别机型反而没有 resolver，公开报告在案）；manifest `<queries>` 顺带补 SAF 两个 action，使 `resolveActivity` 探测不再恒 null。反证钉在 `SafPickerContractsTest`（上游不带 / 我方带，四条）。真机对照（OPPO 机上 resolve-activity 两条）仍待反馈机执行。

- **SAF 定点层（saf-picker-openable 追加，人裁 2026-12-12）**：测试员给出的方法是把请求递交给包名 `com.android.documentsui`（AOSP 原生选择器），他实测反馈「仍然会调用到厂商选择器」；按裁定**仍然取入，作为首选+回落**——SAF 那条从 `setPackage("com.android.documentsui")` 起步，抛 `ActivityNotFoundException` 才退到不点名的 OPENABLE 形状，再抛才退 plain，三层一条不撤。钉测过程中确诊一个反直觉事实：`Intent.setPackage` 填的是 mPackage（**解析约束**），`getComponent()` 恒 null——请求仍是隐式解析，厂商在**同名包内**注册自己的组件即可接走定点（`evidence/saf-picker-openable/2026-12-12-targeted-documentsui.md`）。这条限定 2026-12-07「不得写死厂商包名/组件名」口径：被点的是 AOSP 自己的包名、不是厂商私有包名，厂商包名候选表仍然禁止；定点层排最前但不当兜底。`SafPickerContractsTest` 增至七条（定点读/写侧形状 + 「不点名列 package 与 component 均为 null」对照钉）。

- **DLC 三条装载开关改名为功能开关（dlc-as-plain-import 步 1）**：`dlc_asr_enabled`→`asr_main_enabled`、`dlc_embedding_enabled`→`embedding_enabled`、`dlc_translation_enabled`→`translation_enabled`；语义从「这个 DLC 包装不装载」改成「这个功能用不用」，默认值照现值平移（三条都 true）。用户在用值由新增的 `LegacyDlcSwitchRename` 一次性搬进新名并摘掉旧名——只换名会把老用户拨过的档位静默改掉（新名查无记录即落默认值，而「显式关过」与「从没拨过」在 DataStore 里同是缺席），那正是本次裁定要消除的做法。旧名进 `SettingsWhitelist.RETIRED_KEYS`，旧导出包照收。`dlc_local_screen_enabled` 随步 2 退役（见下条）、`dlc_toolbox_*` 两条随步 6 退役。备份键数不变（98）。钉在 `LegacyDlcSwitchRenameTest`（真 DataStore 三段：显式档位搬家 / 从没拨过的不落新键 / 幂等且新名不被旧值覆盖）与 `RetiredSettingsKeysImportTest`。

- **本地识屏的导入面回到识屏页（dlc-as-plain-import 步 2）**：`dlc_local_screen_enabled` 这条「包装载」开关整条退役——识屏的 OCR 与本地识图两格不再受它决定存在与否，界面在不在只看模型在不在（导入口）与功能开关（用不用）。还原 `a8109868` 搬去 DLC 页前的形状：识屏页「图像通道」下新增 OCR 模型卡（未导入 / 导入中 / 已导入 / 失败重导 / 删除），「本地识图」恢复折叠小节并内置 SmolVLM 模型卡；VM 恢复 `importPpOcrModelZip`/`deletePpOcrModel`/`importSmolVlmModelZip`/`deleteSmolVlmModel` 四个函数。运行时同步去闸：`ScreenRoute.kt` 删 `localVisionEffective`/`localOcrEffective`/`dlcLocalPackLoadedByDefault`，生效判定回到 `localVisionActive`（伞开关 ∧ 子开关）与 `isScreenOcrEnabled()`——`dlcLocalPackLoadedByDefault` 那条「从没拨过就按既有本地开关派生」的保护随装载轴一起没了，代之以一次性迁移：`dlc_local_screen_enabled` 显式关过的，把两个子开关落 false（旧语义里那个"关"只有子开关能表达，不落等于升级后静默开跑本地识字）；显式开或缺席都不动子开关。备份键数 98→97；旧名进 `RETIRED_KEYS`，带它的旧导出包照收且 OCR 子开关落回（钉在 `RetiredSettingsKeysImportTest` 与 `LegacyDlcSwitchRenameTest` 的装载键四格）。文案：两条 `…_need_model` 从「需先在 DLC 页导入本地识屏包」改指本页；「未装载」档 `settings_screen_ocr_not_loaded` 整条删除（它表达的是已判死的装载态）；模型卡状态与本地识图摘要 19 条串三语恢复。摘要 `imageChannelSummaryParts` 只报两开关现值；`localVisionSummaryParts` 同义格（缺模型 ≠ 开关关掉）恢复为 `localSummaryDistinguishesMissingModelFromSwitchOff`。设置根页 DLC 入口那行的读数原是本地识屏的「装载 · 资源」两轴，随该轴退役换成中性描述（「导入 DLC 包」）——入口本身留着，因为这页还挂着嵌入/小工具/ASR/翻译四行，它们要到步 3–7 才各自退役，现在撤入口会让那些开关不可达。


- **端侧语音识别的导入面与开关回到语音页（dlc-as-plain-import 步 3）**：新增 `AsrSettings.kt`——语音页在发声卡之后落一张独立卡（语音识别与发声同页不同向，一说一识）：ASR 模型状态卡（未导入 / 导入中 / 已导入可删 / 失败重导）+「启用端侧语音识别」+「语音仅填写」两行开关，形状对齐同页发声卡与识屏样板。`dlc_asr_enabled` 的装载行随此撤出 DLC 页（该键步 1 已改名 `asr_main_enabled`，语义不变）。显隐口径按要素①改正：麦克风按钮（悬浮窗、主界面语音键、聊天页）此前受「装载开关 ∧ 模型就绪」两重决定，现只看 `AsrModelState.Ready`——功能开关关掉时按钮照在，按了给「语音识别已关闭」回执（悬浮窗气泡、主界面 Toast，三语新串 `asr_switch_off`）；「语音仅填写」那行不再「未导入或开关关掉就整行不渲染」（那道关闭即隐藏的闸长在样板自己内部），改为照渲染、`enabled` 看模型。`AsrModelManager` 补 `deleteModel()`（引擎不常驻，无需像 OCR/VLM 那样先释放引擎）。开关行描述取齐识屏样板：此前写死「已开启：…」，模型就绪但用户把开关拨回去之后那一行仍说「已开启」，与按了只得到回执打脸——现拆成 `settings_asr_main_on`/`_off` 两串、选支拆成 `asrMainNoticeRes` 钉在 `AsrNoticeTest`（三格：未就绪指本页 / 开态说开态 / 关掉不得写已开启）。A0 脚本自查更正：`A3` 判据原先盯 `VoiceSettings.kt`，而实现落在独立文件、由 `SettingsScreen` 的 VOICE 分支挂载，判据改为「实现文件 + 挂载点」；为此新增 `check_alive_each`（每个目标文件都要各自命中，只有一半算没到位——模型卡文件建了、页面没挂这种形状编译照样过，聚合计数会把它读成已到位），`A4` 同用。三语 `settings_dlc_asr_enable` 删。

- **整屏翻译的导入面与开关回到语音页（dlc-as-plain-import 步 4）**：新增 `TranslationSettings.kt`——语音页在 ASR 卡之后落一张独立卡：Hy-MT3 q4f16 五件套模型状态卡（未导入 / 导入中 / 已导入可删 / 失败重导）+「启用整屏翻译」+ 目标语言按钮与 autonym 选择弹窗，形状对齐同页发声卡、语音识别卡与识屏样板。还原 `673e99d8`（「目标语言 autonym」把目标语言从语音页搬到 DLC 页装载行）搬走前的分区——模型卡与目标语言同区不拆散，不再拆成「DLC 装载 + 别处用」；DLC 页撤翻译装载行与该弹窗。`TranslationModelManager` 补 `deleteModel()`（引擎按次构造、用完即 close，不像 OCR/VLM 有常驻引擎要先释放——与 ASR 同型），VM 侧加 `importTranslationModelZip`/`deleteTranslationModel` 独立导入口。开关行给现值文案（`translationMainNoticeRes` 三档：未就绪指本页 / 开态 / 关态，钉在 `AsrNoticeTest`）。运行时回执按 ASR 口径拆成两条：原先「缺模型」与「开关关掉」共用一句「请先导入并装载端侧翻译包」，让「在本页打开开关」这个指引指错地方——现缺模型说缺模型（`overlay_translate_not_ready` 措辞去「装载」）、开关关掉说开关关掉（新串 `translation_switch_off`）。三语 `settings_dlc_translation_enable` 删，新增 11 条（section / main / main_on / main_off / need_model / model_ready(+desc) / model_importing / model_not_imported(+desc) 与 switch_off）；备份键数不变（97，`translation_enabled` 键名随步 1 搬家、此步不动存储）。A0 新增 `A3b 语音页翻译模型卡` 判据。半途如实登记一条：菜单「整屏翻译」那一项目的显隐此刻仍由**小工具声明包**的导入/装载态决定（`CapabilityRegistry.visibleInUi = enabled && imported`），不随 `translation_enabled` 变——那是 toolbox 一家的裁定对象，随步 6「五项能力直接内置、`toolboxVisible` 恒真、`dlc_toolbox_*` 两键退役」消除；本步不提前动注册表。

- **语义嵌入的导入面与开关落对话页（dlc-as-plain-import 步 5，新做）**：`ChatSettings.kt` 新增 `EmbeddingSection`——对话页在棋风卡之后落一张卡：Qwen3-Embedding-0.6B int8 模型状态卡（未导入 / 导入中 / 已导入可删 / 失败重导）+「启用端侧语义嵌入」开关行。提案定 4 的实测缺口如实登记：这一格**不是还原**，对话页此前从来没有过嵌入面（`ChatSettings.kt` 里 knowledge/embedding 相关行 grep 为空）；判它落对话页的依据是它服务的检索发生在对话（`ChatService` 是它唯一功能消费点）。VM 加 `importEmbeddingModelZip`（先释放引擎再换文件，同 OCR/VLM）与 `deleteEmbeddingModel`（原 `unloadDlcEmbeddingPack` 的口径：删模型、释放引擎、**向量不动**——同模型同维度再导入时向量仍然有效），DLC 页撤嵌入装载行、`embeddingSelected` 与多选卸载的嵌入支。开关行文案钉住一个措辞口径（`embeddingMainNoticeRes` 三档，`AsrNoticeTest`）：端侧 dense 腿关掉**不等于「检索关闭」**——字面/标签路常驻、云端语义回退是另一条腿（`CloudSweepPath` 自带 enabled 口径、不受这个开关决定），写「检索已关闭」会让用户以为日记翻不出来；现值写作「端侧向量检索不跑，日记检索落字面与标签路」。运行时的两重防护「开关关 或 模型不在 ⇒ 不跑回填」此前已在、本步不动：`AppContainer.warmUp` 的 `if (!settingsManager.isEmbeddingEnabled()) return@launch`（键名随步 1 已搬家）与 `EmbeddingIndexer.backfillAll` 的 `if (!embedder.ready) return 0`；检索侧 `LocalEmbeddingPath.available = enabled() && embedder.ready` 同一条。三语 `settings_dlc_embedding_enable` 删，新增 10 条；备份键数不变（97，`embedding_enabled` 键名随步 1 搬家、此步不动存储）。A0 的 `A4 对话页嵌入模型卡` 到位——增量侧 8/8 全到位，判死侧还剩 10/15（余下全是容器与打包侧）。

- **小工具五项能力内置、声明包这条注册路径退役（dlc-as-plain-import 步 6）**：按 2026-12-14 裁定「dlc-toolbox 这种靠声明的，恒开启即可」落地。五项能力（OCR 复制 / OCR 朗读 / 整屏翻译 / 清空翻译贴图 / FPS 读数）直接登记进 `CapabilityRegistry`、恒在——它们实测全是复用人已有的引擎，本就没有模型可导入，「导入一个小工具声明包才出现菜单项」这条路整条消失。`dlc_toolbox_imported` / `dlc_toolbox_enabled` 两键退役（不留开关：靠声明的能力不需要装载态；能力跑不跑由各能力自己的前置条件决定，点了给现成回执 `read_aloud_model_not_ready`/`overlay_translate_not_ready`/`asr_need_import`/FPS 的 Shizuku 提示）。旧名进 `RETIRED_KEYS`，带它们的旧导出包照收且静默跳过（钉在 `RetiredSettingsKeysImportTest`——同一份旧包同时带三条改名旧名与 toolbox 两键的形状）；备份键数 97→95。**要素①的最后一处显隐闸同步拆掉**：`FloatingLive2dService` 的 `toolboxVisible = { isDlcToolboxImported() && isDlcToolboxEnabled() }` 与 `OverlayMenuWindow` 那个同名构造参数一并删除，`refreshToolboxVisibility()`（按 `visibleInUi` 决定 `View.VISIBLE/GONE`）改成 `resetToolboxChildren()`——只收起展开态，那一行不再判显隐。注册表只剩内置表：删 `dlcEntries`、`setEnabled`、`markImported`、`registerToolboxCapabilities`、`CapabilityEntry.imported`/`resourcePack`/`visibleInUi`、零消费者的执行面六格与 `PermissionLevel`；新增 `toolboxEntries`（菜单那一折叠合集的来源，恒为五项），`isVisible` 改为「登记即在」。`SlashCommand.ENTRIES` 随之简化成「ALL 里哪条还在表里就出哪条」。`ToolboxCapabilities` 保留（仍提供五项 id 常量与 `labelResOf` 文案解析），它的 `filterKnown`（过滤声明包里的未知 id）随声明路径失去消费者而删。VM 侧撤 `updateDlcToolboxEnabled`/`unloadDlcToolboxPack`/`syncToolboxRegistry`、`SettingsUiState` 的 `dlcToolboxImported`/`dlcToolboxEnabled` 与两条 subscribe；`importDlcPack` 不再接 `toolboxImport` lambda。DLC 页撤最后这一行与它的多选态（`selecting`/`toolboxSelected`/向 FAB 槽登记），本页现在只剩导入失败回执。三语 `settings_dlc_toolbox_enable` 删。`CapabilityRegistryTest` 按新形状重写为四格（内置 28 项全登记且登记即在 / 小工具五项恒在且每一项都能解析出菜单文案 / 三个已删 overlay id 与 slash 不受影响 / slash 预览与注册表逐项一致）。半途如实登记两处：① 旧 `DLC-Toolbox.zip` 现在导入会被容器认下、落「成功」但什么也不做（`importPack` 里 `ID_TOOLBOX` 走默认 lambda）——随步 7 容器退役一并消除；② `tools/dlc/build_toolbox.py` 与打包产物留到步 8 删。A0 自查更正一处：`hits` 的计数原先按 `grep -rc` 统计全部命中行，而注释里追述「某键已删」在迁移后期必然出现（`D1` 的 3 处、`D11` 的 4 处全是 KDoc 追述），不滤的话脚本永远读成半途——现只认代码落点（滤掉 `//`、`/*`、`*`、`<!--` 起手的行），判死侧读数 10/15 → 4/15（余 `D3` 容器、`D4`/`D5` DLC 页、`D14` 打包侧）。

- **DLC 容器与 DLC 页整条退役，导入落到各家功能页（dlc-as-plain-import 步 7）**：要素②「能力靠 `dlc.json` 声明存在」的最后一个运行时落点拆掉——`DlcPackManager`（读声明、按 id 分发各家导入 lambda）与 `SettingsPage.DLC` / `DlcScreen` 一并删除，设置根页的 DLC 入口卡、FAB 槽与五条 DLC 页串（`settings_page_dlc`/`_import_desc`/`_import_failed_fmt`/`_unload_desc`/`_exit_select_desc`）及 `page_intro_dlc` 一起清掉；`ic_dlc_add.xml`、`DlcManifestContractTest` 同删。`SettingsViewModel` 撤 `dlcPackManager` 字段与 `importDlcPack`、`SettingsUiState.dlcImportError`/`dlcPackBusy` 及对应 subscribe，`AppContainer` 撤 `dlcPackManager` lazy。容器此前唯一还在承接的能力——嵌入导入后的向量回填——搬进本页独立口 `importEmbeddingModelZip`（导入成功且开关仍开时，`applicationScope` 里 `embeddingIndexer.backfillAll` 失败记日志「下次启动再补」），不再经过容器的 `onSuccess`。**定 3 的报错口径落地**：五家 `importFromZip` 的缺件分支原先三家共用泛化 `screen_model_missing_fmt`、ASR/翻译硬编码中文，现改各家专用三语串 `settings_{ocr,vision,embedding,asr,translation}_import_wrong_pack_fmt`——「这个 zip 不是〈功能名〉模型包」（人裁 2026-12-15 终版：只指认包型、**不列缺件清单**，列文件名是 DLC「按包内容认能力」的残留）。落点修正（如实登记）：提案原写「VM 侧包一层」，实际落在各家 manager 的**写盘前包型校验**（`missing` 缺件或 `extra` 混别家都拒收，写盘前判、不让残缺/别家文件落盘造「报错却就绪」）。泛化串 `screen_model_missing_fmt` 随之零消费者删除。顺带修一处既有错位：`SlashCommand.KNOWN` 漏登 `AFFECTION`（预览表里有、手打 `/affection` 却不被 `isKnownCommand` 认），补入使其与 ALL/注册表 slash 项逐条对齐。三语合计删 15 条 `*dlc*` 串与 `page_intro_dlc`、删 `screen_model_missing_fmt`、新增 5 条 wrong_pack 串（`page_intro_*` 全组三语各 7 条在 Kotlin 侧零消费者，属新手引导删除后的遗留死串，本步只随删 `page_intro_dlc`）。新增 `ModelImportWrongPackTest` 七格钉口径：五家缺件各走专用串（逐字对齐 res 源文件）、错包喂错入口只指认包型、件齐但混别家的合包被拒收、失败不留 Ready 假象、五条中文串形状与功能名互不相同、三语都在、泛化串已退役、兜底串（`screen_model_import_incomplete`，「件齐但落盘不完整」那一支）不混包型措辞。测试落点如实登记：本仓 `testOptions.unitTests` 有意不开 `isIncludeAndroidResources`（2026-12-13 实测：开了会让 `MeaPetApplication.onCreate` 真跑、弄红 4 条既有测试；本步探针又证 `packageName=org.robolectric.default`、任何 `getString` 都抛 `NotFoundException`），故用 `mock<Context>` + 真 zip 流、`getString` 从 res 源文件查表（照 `TtsModelManagerTest` 与 `BackupImportEggTest` 的既有手法），不翻全局资源开关。A0 读数：判死侧 4/15 → 14/15（仅剩 `D14` 打包侧 `build_toolbox.py`，留步 8），增量侧 8/8、地基六家 `importFromZip` 全在，档位「半途」。全量单测 1520 tests / 1 skipped / 0 failures。

- **打包侧去 manifest、本地识屏包拆两份（dlc-as-plain-import 步 8）**：要素②「能力靠声明存在」的最后一处——打包侧——随之消失。`dlc_common.py` 不再生成 `dlc.json`（删 `build_manifest`/`MANIFEST_VERSION`/`MANIFEST_NAME` 与包 id、必需清单查表），公共库只做「校验素材、平铺打 zip、读回自检」；`write_zip` 去掉 manifest 写入，`verify_zip` 改为「包内条目与预期文件逐条对齐 + 见到 `dlc.json` 即拒收」。`build_local_screen.py` 按拆包裁定拆成 `build_ocr.py`（PP-OCRv4 三件，`ocr-model-v1.zip`）与 `build_vlm.py`（SmolVLM 四件含 tokenizer，`vision-model-v1.zip`）——只要 OCR 的用户不再被迫搬 251MB；旧合包 `DLC-LocalScreen.zip`（3+4 混一包）**必须拒收**——这是要素②真正要防的「一个包供多家」；app 侧写盘前 `extra` 判据拦下，喂识字/识图入口都报「不是本家包」，不许「选两次两家都成」。`build_asr.py`/`build_embedding.py`/`build_translation.py` 同步去 manifest 参数（`TITLE` 随声明一起删），`build_toolbox.py`（79 行，造被判死的纯声明包）删除。五份脚本用假素材实跑验产物（条目与各家 REQUIRED 逐条对齐、无 `dlc.json`、自检闸拒收带 manifest 的包）；真素材实跑出 `ocr-model-v1.zip`（13.7MB）与 `vision-model-v1.zip`（171.7MB）；五份包名按 `tts-model-v1.zip` 惯例改为 `*-model-v1.zip`、输出目录 `~/models/MeaPet-DLC` → `~/models/MeaPet`。A0 判死侧 14/15 → **15/15 全去、档位「完成」**（exit=2），增量侧 8/8、地基六家 `importFromZip` 全在。**真机导入验证未做（如实登记半途）**：按仓库约定 UI 点选验证交用户人工（不截图+点击找入口、不擅自重装用户 app），真包已推 `/sdcard/Download` 备测，但推送时设备掉线（`adb devices` 先前在、push 时 `no devices/emulators found`），故「旧合包被拒收 / 新 OCR 包喂识图入口报定 3 串」两条真机验收待用户接设备后人工执行；JVM 侧的等价口径已由 `ModelImportWrongPackTest` 八格钉住。

- **文档收口：外部资源包两型合一（dlc-as-plain-import 步 9）**：`docs/dlc/package-classification.md` 从「DLC 包 vs 模型包」两型分立的权威改写为决策留痕页——保留历史判据表与错误 A/B（错误 B「把 DLC 做成模型包」作废并写明原因：前提是「可选能力需要独立装载开关」，而要素①已判死「关了就隐藏」，关闭靠功能开关 + 回执表达，不再需要逐包装载开关），新增「为什么合一」的两条构成要素、现行唯一判据（平铺模型 zip、无 `dlc.json`、导入即用、各家 `importFromZip` + 专用 wrong_pack 串）与代码锚点、决策时间线；`docs/README.md` 的 2.3 节索引行同步改为「外部资源包」。A0 判死侧 15/15 全去、档位「完成」，本迁移文档侧收口。


- **按「缺模型的普通功能」返工：入口显隐、报错口径、包名（dlc-as-plain-import 定稿返工）**：前几步把 DLC 拆散后，人裁指出仍是「打散搬页」思维，而非把各功能做成缺模型的普通功能。四条返工落地：① **报错口径终版**——包型不符只说「这个 zip 不是〈功能名〉模型包」，**不列缺件清单**（列文件名是「按包内容认能力」的 DLC 残留）；五条 `settings_*_import_wrong_pack_fmt` 去掉 `%1$s` 占位符，本轮临时加的 `*_wrong_pack_extra_fmt` 一并撤销。② **旧合包拒收**——前版「旧合包选两次两家都成」被推翻（那正是要素②要防的「一个包供多家」）；五家 `importFromZip` 改为**写盘前**用第一遍枚举算 `present`，`missing`（缺件）或 `extra`（混进别家文件）任一非空即拒收、不动旧模型，杜绝「报错了却落盘就绪」；`ModelImportWrongPackTest` 增至八格，`件齐但混进别家文件的合包被拒收` 一格钉死。③ **包名去 DLC**——五份 `build_*.py` 产物按 `tts-model-v1.zip` 惯例改 `*-model-v1.zip`，输出目录 `~/models/MeaPet-DLC` → `~/models/MeaPet`（模型不是 DLC）。④ **入口显隐按功能开关/恒在两分**——ASR 两处麦克风键（主界面 `ChatScreen`、悬浮窗 `OverlayInputWindow`）显隐从绑 `AsrModelState.Ready` 改绑**功能开关** `asrMainEnabled`（开关关＝隐藏＝合法的功能开关；模型没导入时键仍在、按了给 `asr_need_import` 回执）；开关能否拨动仍绑模型（设置页 `enabled = modelReady`，没模型＝纯占地拨不动）；识图小节 `if (screenVisionEnabled)` 折叠改为 `Column(blockedWhen(...))` 恒渲染置灰——「开关关就不渲染」才是真正的 DLC 入口显隐。全量单测 1521 tests / 1 skipped / 0 failures，五份改名脚本假素材实跑验产物无 manifest，A0 仍「完成」。

- **小工具独立成设置页，ASR 归对话、翻译归小工具（dlc-as-plain-import 落点收口，人裁 2026-12-15）**：三条落点裁定一次落地。① **新增 `SettingsPage.TOOLS`「小工具」页**，与供应商、MCP、对话在根页并列（入口排在 MCP 之后），页内三卡：总开关卡 + 整屏翻译卡 + 五项只读一览卡（每行标前置条件：OCR 两项指识屏页的识字模型、整屏翻译指本页模型、清空贴图跟整屏翻译、FPS 读数需 Shizuku 授权）。根页图标归位：扳手 `ic_toolbox` 给正主小工具页，MCP 改 `ic_settings_api`（此前是「借扳手」）。② **新增功能开关 `toolbox_enabled`（默认开）**——步 6 当时「不留开关」裁的是不留**装载开关**，人裁这次要的是「Toolbox 需要允许是否启用功能」，属另一维度，故照裁新建；关掉时悬浮窗菜单的「小工具」折叠组隐藏（`OverlayMenuWindow.setToolboxAvailable` + `observeToolboxAvailability`，与麦克风键绑 `asrMainEnabled` 同口径），小工具页内的翻译卡置灰、界面照渲染（`blockedWhen`，要素①：开关值不得决定界面有没有）。旧 `dlc_toolbox_imported` / `dlc_toolbox_enabled` **不迁移**：旧语义是「装没装过声明包」，拿它当新键初始值等于代人拨开关，旧值继续留在 `RETIRED_KEYS` 静默跳过。备份键数 95→96。③ **`translation-model-v1.zip` 是这一家的子项**——整屏翻译卡（模型卡 + 子开关 + 目标语言）整区从语音页搬进小工具页，推翻步 4「还原 `673e99d8` 搬走前的分区」那条落点裁定。④ **ASR 归对话**——`AsrSection`（模型卡 + 功能开关 + 仅填写）从语音页搬到对话页：它做的是对话的输入（按住说话把话送进对话），推翻步 3「它和发声同在语音页」。⑤ 顺带修一处定稿返工的文案遗漏：`settings_asr_main_off` 三语仍写「麦克风按钮仍在，按了会提示」，与已落地的「绑功能开关、关即隐藏」矛盾，三语改为「麦克风按钮随之隐藏」。A0 读数随新落点更正（A3 判对话页、A3b 判 `ToolboxSettings.kt`，另补 `TOOLBOX_ENABLED` 一格）：判死侧 0/15、增量侧 8/8 → 9/9、地基六家 `importFromZip` 全在，档位「完成」（exit=2）；全量单测 1521 tests / 1 skipped / 0 failures。真机验收项待人工：小工具开关关掉后悬浮菜单组消失、小工具页翻译卡置灰、ASR 卡出现在对话页、根页扳手入口进小工具页。
  > 注：本条 ④ 里 ASR 麦克风「显绑开关、模型没导入键仍在给回执」以及「五项只读一览卡」的形状，随后被人裁再次推翻（见下方「功能入口显隐收口」条）。

- **功能入口显隐收口：没开启的功能不显示（dlc-as-plain-import，人裁 2026-12-15）**：人裁指出两条此前落错了——① 「没导入翻译模型却显示整屏翻译」是错的：**功能不可开启就不该显示入口**；② ASR「模型没导入键仍在、按了给 `asr_need_import` 回执」与此前裁定直接冲突——原话「麦克风隐藏应绑定**是否开启此功能**（这个合法），小节不渲染才是真正的入口显隐问题（是 DLC）」，此前把「开启此功能」读成只看开关、漏了模型就绪这个前提。修正后的分工两级：
  - **功能入口**（ASR 麦克风键两处、悬浮菜单的小工具子项）：显隐绑「此功能是否开启」＝功能开关开 ∧ 依赖模型就绪，缺一即隐藏。ChatScreen `asrAvailable = asrMainEnabled && asrModelState is Ready`；悬浮窗 `observeAsrAvailability` 用 `combine` 合并开关流与模型态；初始同步同样加模型就绪。悬浮菜单新增 `setToolboxItemsAvailable`，按「开关 ∧ 模型」过滤子项，service 在开关/模型态变化时重推可用集合。
  > 补正（人问「还有没有一样的实现错误」后审计）：上一版过滤只查了一项模型依赖，漏了多模型依赖项——OCR 朗读需要识字模型 **与 TTS 语音包**、整屏翻译需要识字模型 **与翻译模型**，缺任一即「没开启」、子项不显示。`refreshToolboxItems` 补齐 `ocrReady`/`ttsReady`/`translateReady` 三判并订阅 `ttsModelManager.state`，设置页五项开关的 `enabled` 同步取同一组合（工作仓提交 `5884b49d`）。其余回执点逐一核对：`asr_need_import`/`asr_switch_off`、`overlay_translate_not_ready`/`translation_switch_off` 现均为竞态兜底（入口已隐藏，按不到）；`read_aloud_model_not_ready` 走系统分享入口（ReadAloudActivity），控制不了显隐，不算同错。
  - **设置页配置区**（`AsrSection`、小工具页）：照渲染、不因开关或模型缺失整块消失——「小节不渲染」才是被判死的 DLC 入口显隐；开关能否拨动绑模型（`enabled = modelReady`，没模型＝纯占地拨不动）。
- **五项小工具各配独立功能开关（人裁 2026-12-15「五项全配独立开关」）**：推翻此前 AskUserQuestion 选的「五项只读说明卡」。新增四键 `toolbox_{ocr_copy,ocr_read_aloud,clear_translation,fps}_enabled`（翻译那项复用 `translation_enabled`）+ 默认值 + 备份白名单入表（KEY_COUNT 96→100）；SettingsManager 加 `toolboxItemFlows`/`isToolboxItemEnabled`/`setToolboxItemEnabled`，ViewModel 加 `toolboxItemEnabled` 镜像 map 与 `updateToolboxItemEnabled`；设置页五项一览卡从只读改为每行开关，依赖模型的项 `enabled = modelReady`。A0 补一格钉四个新键；判死侧 0/15、增量侧 9/9 → 10/10、地基六家全在，档位「完成」（exit=2）；全量单测 1522 tests / 1 skipped / 0 failures。真机验收项待人工：没导入翻译/OCR 模型时对应入口不显示、开关拨不动；ASR 模型没导入时麦克风键隐藏。

### Fixed

- **429 明确拒绝不反复撞 + 语义检索故障类别说准（sweep-http-status-kind）**：人裁「429是不是服务端明确拒绝的，如果是就不应该反复尝试」——429 是服务端明确应答（收到了请求、但你太频繁），不是「我这边没送达」；只有后者才可能是暂时性、值得重试。两处落地：① **主聊天管道** `DefaultRetryPolicy` 把 429 从可重试码摘掉（`HTTP_4XX -> false`，含 429 一律终态），此前自 `52f85bad`（DSH 对齐）起会在 429 上重试 2 次；② **语义检索** `SemanticSearchFault` 带 `status`，`CloudSweepPath` 把端点回的 `ApiException` 状态码带出，错误卡判语按现成 `api_error_*` 映射取句——429 说「请求过于频繁，请稍后再试」而非笼统「出网请求失败」，只改说法、不改重试行为。与 DSH `llm-retry` 把 429 归 `RATE_LIMIT` 可重试码并按 `retry-after` 等待的口径**相反**，属人裁覆盖标杆，差异已显式登记（项目准则要求）。**记事本搜索页**同步：语义路运行时故障（网络断/契约坏/429）在搜索对话框里带因呈现（复用现成 `api_error_*` 判语，429 说「请求过于频繁，请稍后再试」），不再被 VM 的 `.hits` 吞掉；档位缺席与真无命中仍不显示。本主题钉子共 6 笔（429 不重试 / 判语说准且只打一次 / VM 带出 fault / 判语组句三档）；全量 **1606 tests / 1 skipped / 0 failures / 0 errors**（基线 1600 +6）。证据 `evidence/sweep-http-status-kind/2026-12-19-429-no-retry-and-status-accurate.md`。

- **报错呈现不再吞真因（error-passthrough）**：人 2026-12-18 定性「『模型没有返回摘要，历史原样保留』直接把真实问题吞了」，全仓扫同类吞报错点，登记 A 类 8 处 / B 类 1 组 / C 类 5 处（逐条带 file:line）。机理是三层塌缩：`ApiResponse.chatCompletionContent` 用 `runCatchingLog` 把 **JSON 解析失败**与 **200 但正文真空**都归 `null` → 各调用点只看 `isNullOrBlank()` 写一句固定判词 → VM 再兜一层 `error.message ?: 通用文案`，于是 HTTP 错、解析错、空正文、思考型模型只出 `reasoning_content` 就截断四种不同事实，用户看到同一句话。按人裁口径**全治**（基准是 `DefaultResponseClassifier` 的「base 判语 + 有网关原文就 `api_error_detail_fmt` 拼进去」，不是照抄那 10 行）：解析层新增密封结果 `ParsedCompletion(outcome HasContent/ReasoningOnly/EmptyContent/NoChoices, content, gatewayDetail)`，接回被 `6eebca1b` 丢弃、全仓 0 调用点的 `chatCompletionOnlyHasReasoning` 判据；A1 compact / A2 本地识屏 / A3 取诗 / A4 主聊天 `DefaultResultHandler`（硬编码中文串改走 i18n 资源、ReasoningOnly 与真空分开判）按类别给判语并带原文；A5 `VisionProbe` 请求坏了（空正文/无 choices/非 4xx 拒格式）一律 `Failed`，**不得写成 `Unsupported` 能力结论**（那是把「这次请求坏了」当成「该模型不支持视觉」）；A6/A7 是真契约重试，判词本体准确、只在日志补类别与原文；A8 `SemanticPath` 不再 `Log.w` 后 `return emptyList()` 全静默。组句抽成共享 `ApiException.composeMessage`（B 类去重，`Failure.detail` 保持截 200 原语义）。C 类（VM 的 `?:`）不单独改——治好 A 类后抛上去的 message 已是「判语+原文」。
  **压缩上下文形状同时对齐 DSH**（三点裁：思考档完全照 DSH／上限照 DSH 量级／接 `finish_reason`）：新增与 outcome 正交的 `CompletionFinishReason`（STOP/MAX_TOKENS，四协议归一，未知值归 null 不猜）；摘要请求从裸 `chatCompletion(maxTokens=800)` 改走与主聊天同一装配栈 `chatCompletionFor(protocol, effort, compat)`（DSH compaction 从不给摘要请求单独关思考）；上限 `800` → `COMPACT_SUMMARY_HEADROOM_TOKENS = 65_536`，模型卡声明 maxOutput 时取 `min(声明, 65_536)`；fail-closed 三处——compact 撞 cap 一律不提交压缩事务（含半截正文）、主聊天空正文优先报截断判语、`VisionProbe` 半截正文判 Failed 不判 Unsupported。真机确诊原因为「只出思考就截断」（非网关侧问题）；2026-12-19 装机复测 `/compact` 成功：nvidia 摘要请求 `header=200 body=9034` → `Context compacted at 1038 (history kept: 1045, boundary=50c64cc1)`，整份日志无「只出思考」「模型没有返回摘要」「Failed to compact context」。如实登记一处代价：该摘要请求 `elapsed=46080ms`（思考档不单独关 + 上限给到 65_536 量级的实际形状，DSH 同形）。
  **A8 的 UI 侧**（人裁「真正的解决方法是正常消息的报错弹窗」，复用而非造轮子）：`SemanticPath.score` 明确三档语义——档位不可用（用户主动选择、设置页本就有）返回空、翻完真无命中返回空、**运行时失败抛** `SemanticSearchFailure(SemanticSearchFault(NETWORK|CONTRACT|EMBED, outcome?, detail?))`；`KnowledgeRetriever.Outcome.fault` 接住不吞、`NoteSemanticSearch` 返回 `SearchResult(hits, fault)`（路坏不炸关键词降级）；聊天侧经 `ChatService.onKnowledgeSearchFault` 侧通道进现成 `ChatUiState.error` → `ChatScreen` 的 ErrorBubble（不进 messages、带 dismiss、不设 `errorRetryTargetId` 故只有关闭无重试）；不拦发送——本轮照发，错误卡与回复气泡并存；判语三语 `knowledge_search_failed_{network,contract,embed}`。人裁「这个不好真机读，需要靠测试钉」：界面三条形状由 `ChatViewModelKnowledgeFaultCardTest`（4 笔，真 ChatService + 在场却断的语义路）与 `ErrorBubbleRetrySlotTest`（3 笔，Robolectric + Compose，含「给了 `onRetry` 就必须点得出重试」对照组）钉住。全量单测收口时 `tests=1600 failures=0 errors=0 skipped=1`（suites=232；本主题累计新增 49 钉）。未取的一格如实保留：真机上真断线/真契约坏那一次卡片文案实际长什么样（测试钉的是形状与接线，不是网关侧真实失败的样子）；收口审查另发现 `CloudSweepPath` 把非 2xx 的 `ApiException`（401/402/429）也归 `Kind.NETWORK`——真因未吞（`detail` 带状态码判语）但类别偏宽且这一支不烧剩余重试，入池 `sweep-http-status-kind`。证据 `evidence/error-passthrough/`（吞点清单与真机 550 现场、实施测试、compact 对齐 DSH、A8 故障上报、A8 测试钉、12-19 真机复测）。

- **灰区滚动黑洞（blocked-when-scroll-blackhole）**：真机报「图像通道展开后无法下拉，疑似因为灰色不可选被丢」。根因在共用工具 `Modifier.blockedWhen`：它把「不可点」实现成在 Initial 通道吞掉整棵子树的每一个 change（含 MOVE），祖先 `verticalScroll` 的 touchSlop 阶段一看到自己的 change 已消费即取消手势（1.10.4 字节码 `awaitTouchSlopOrCancellation` `437: invokevirtual isConsumed → 443: aconst_null`），灰区成滚动黑洞；全仓 7 处调用点同病（识屏 6 + 小工具页），修的是工具。新形状：`BlockedRegion`（容器只压暗 alpha 0.4 + provide `LocalInputsBlocked`）＋控件自身 `enabled=false`（Compose 在 disabled 时 undelegate 手势节点、既不响应也不消费）；旧 `blockedWhen` 删除，`SettingsSwitchRow`/`CollapsibleSection`/`Slider`/`OutlinedTextField`/`OutlinedButton`/黑名单入口逐一接 Local（消费点 21 处），嵌套灰区经 Local OR 传递保持层层套语义。方向乙（Initial 只吞 down、放行 MOVE）与官方 `Modifier.disabled` 双双被字节码证伪（`ClickableNode` Main 上先无条件 `consume()` 那颗 down 再看 `getEnabled()`、无 `isConsumed` 检查；1.10.4 无 `Modifier.disabled`）。测试：新挂 JVM 侧 Compose UI 测试依赖（Robolectric + `ui-test-junit4`），`BlockedRegionScrollTest` 6 格——旧形状在 JVM 复现「灰区上滚不动」/修后灰区上滚得动/灰区里开关存在且 disabled/灰区外照旧拨得动/嵌套不翻身/自身前置照常 disabled。开 `isIncludeAndroidResources` 后 4 份依赖共享库的测试显式 `@Config(application = Application::class)` 阻止 `MeaPetApplication.warmUp` 抢建 v6 库。全量 **1551 tests / 1 skipped / 0 failures**。读数 `evidence/blocked-when-scroll-blackhole/2026-12-17-jvm-compose-and-bytecode.md`；真机（debug 包 md5 `83c09bcc`，设备 NBHE9XOBN7PJMFYP）两格验收通过：灰区（含图像通道展开后）上滚得动、灰区里仍点不动且照渲染——读数 `evidence/blocked-when-scroll-blackhole/2026-12-17-real-device-verification.md`。

- **调位缩放 b 跳回 a（基准校准触发的磁盘覆写）**：真机报——设位置大小 a → 持有立绘 → 捏合缩放成 b → 点 ✎ 调节立绘基准并保存 → 拖曳立绘，缩放 b 跳回 a。根因：调位态下 `state.petScale/offsetX/offsetY` 是**未落盘的草稿**，而 `SettingsManager` 的三条摆位 Flow 都 `dataStore.data.map{}` 监听整个 DataStore，`setPetCalibX/Y`（及任何写）都会让它重发射**磁盘旧值 a**；`SettingsViewModel` 无条件订阅把草稿覆回 a，拖曳时 `publishPlacement()` 即用 a 渲染。修：摆位三值改走 `subscribePlacement`——`petAdjusting` 时忽略磁盘发射、草稿是权威，退出调位（草稿已 commit 落盘）后恢复订阅。`beginPetAdjust` 的草稿起点是显式同步读、不经过该订阅，门控不丢真值。回归测试 `调位草稿不被摆位flow的磁盘重发射覆回`：手动发射磁盘值，断言草稿不变、退出后订阅恢复；**反向验证**（临时去门控）红在 `expected:<2.0> but was:<1.0>`，精确复现 BUG。全量 1540 tests / 1 skipped / 0 failures。真机按原路径复现不再跳变（包 md5 c9d17127 核对）。

- **按下话筒那几秒根本没在录（asr-press-capture-first-feedback）**：人报「按下话筒（ASR 录音键）没有任何反馈」，并质疑「按下后是否是立即录音的」。真机只读 logcat 证实怀疑成立且更严重——`AsrController.start()` 旧次序是 `VadSegmenter()` → `AsrEngine()` → `warmUp()` → `cap.start()`：81,828,675 B 的 Paraformer **按次装载、排在采音之前**（实测 `loadMs=4132`/`4333`），录音只在装载完的下一毫秒才起、8ms 后人已松手，读数 `采音流结束：共 0 块，实时段 0`；两个调用点作用域都在 Main（`MainActivity` lifecycleScope、`FloatingLive2dService` `Dispatchers.Main.immediate`）⇒ 那 4 秒连视觉刷新都发不出去。**是音频真丢，不只是没反馈**。修法（三件一起做，人裁 2026-12-15）：① `start()` 改返回 `Boolean`——按下即 `AudioCapture.start()` 并**同步**发 `State.Listening`（第一帧就刷 UI），VAD/引擎装载挪进 `Dispatchers.Default` 的会话协程；引擎/VAD 建用释仍在这同一协程内串行（避 native use-after-free，换 dispatcher ≠ 并发）；装载期间到达的 PCM 块留在 Channel 里、装载完按序回喂；`QUEUE_CAPACITY` 从 32 块（=4.096s，**恰差**装载 4.13–4.33s）改为按 `MAX_DURATION_MS` 反推（469 块，覆盖录满 60s），满则计数 + `Log.w`、新增 `pollDropped()` 显式取走队首。② AEC 不再另开一个 `AudioRecord` 探测（旧 `probeAec()` 与真录并发占麦，Android 12+ 并发采集策略下是新风险），改读**本次录音会话**的 `aecStatus`；降级「停念再录」时把决策前已入队的块一次性丢掉，与旧口径等价。`SETTLE_TIMEOUT_MS` 8s→20s——装载现在落在收尾窗口里 + 多段解码，8s 会在慢机上误杀正常收尾。③ 反馈落点＝**输入框占位文案本体、整条替换**（人裁原话「是把『给 梅尔 发个消息』这个整体替换为『正在录音』」）：按住 `chat_input_recording`（正在录音…）、松手 `chat_input_recognizing`（识别中…），三语齐且这两条不带 `%1$s`（带占位符就等于只换了桌宠名）；主界面 `MainActivity.mainAsrState` + `ChatScreen` `placeholder = when (asrPhase)`，悬浮窗 `OverlayInputWindow.setAsrPhase()` → `setHint`（`FloatingLive2dService.onState` 接线，既有「正在听…」气泡保留）。**变色类反馈判死**（人裁「变色，还全被手指挡住了，不可能看见的」——变色处正是手指按住的 48dp 本体），代码不因 ASR 阶段改 tint/alpha/enabled。`AsrController` 新增 `callbackScope` 参数：会话协程里的 `onState`/`onSegment` 经它派发回主线程。测试：新增 `AsrPressCaptureFirstTest` 七格（采音先于装载的顺序钉、会话协程显式离开 Main、Listening 同步发、收尾超时覆盖装载耗时、录音起不来不留半开态、三语两条串不带 `%1$s`、反馈只走占位不走变色——时序格用读源函数体比语句先后的手法，JVM 判得死）；`AudioCaptureContractTest` 把「队列 32」这条旧断言改为「容量 ≥ 录满 60s 所需块数」。全量单测 **1530 tests / 1 skipped / 0 failures / 0 errors**。须真机验收项如实登记：按住约 4s 即松手、装载期缓存块按序回喂后首末句是否完整出字（sherpa native JVM 跑不了）、装载离开 Main 后「正在录音」是否立刻出现；证据 `evidence/asr-press-capture-first-feedback/2026-12-15-capture-order-logcat.md`。

- **连续快速重录丢结果（asr-press-capture-first-feedback 追加修复）**：真机报「录过一次后立即录，存在不录音/识别结果不送出，哪怕上轮字已出也中」。设备未连、按代码差分定位两处，均被前一笔「按下即采音」改动放大。① `stop()` 每次挂的 20s 收尾 watchdog 触发时只看全局 `_active` 就 `job?.cancel()`，而 `job` 已被下一轮覆盖——旧 watchdog 取消的是新一轮会话；超时从 8s→20s 放大了窗口，录得越频繁堆积越多。修：watchdog 捕获本轮 job 身份（`job === thisJob` 才取消），start/stop/finally 三处都先清掉遗留 watchdog，同一时刻最多一个。② `finally` 里尾段 `emitSegment` 在 `_active.set(false)` 之前、中间隔着 81MB 的 `engine.close()`/`vad.close()`——「看到最后一句字」时闸门仍关，立即重录被 `start()` 的 `compareAndSet` 吞。修：尾段文本先攒着，闸门先复位再 emit 文本与 Idle，Idle 排在文本之后避免盖掉下一轮 Listening。`AsrPressCaptureFirstTest` 增一格钉 watchdog 身份比对与三处清理；全量单测 1531 tests / 1 skipped / 0 failures。连续快速重录与字出后立即再录须真机验收（设备未连，未验证）。

- **切形象后悬浮窗立绘变三段（overlay-form-switch-triple）**：用户真机报「切形象后进悬浮窗，立绘显示成腿脚 / 全身 / 上身三段，缩放相同、第一帧就出现并持续」，主界面切形象从无此问题。用排除法定位：对比两处切形象分支——主界面 `Live2dDelegate.consumeMain` 只 `requestLoad + portrait.reset`，悬浮窗 `Live2dOverlayRenderer.consumeOverlay` **多一步 `releaseModel()` → `presenter.release()`**，它 `glDeleteTextures` 把帧上传纹理删掉并把 `textureId` 置 0；这张 1664² RGBA 纹理是每帧覆写的上传容器、与模型无关，删它没有显存收益（主界面反证）。`textureId=0` 后下一帧 `upload()` 的 `glBindTexture(0)` 绑到默认纹理对象、wrap 退回 GL 默认 `GL_REPEAT`（不再是 `onContextCreated` 里设的 `CLAMP_TO_EDGE`）；立绘绝对高小于窗高时 `windowUv` 的 v 跨度 `h/(2·pxPerUnit)` 越出 [0,1]，越界段折回重复采样同一张纹理，正好叠成三段。修法：切形象分支去掉 `releaseModel()`、与主界面对齐；`releaseModel()` 仅保留给服务销毁路径（onPause 前 GL 线程清理）。`OverlayContentFitTest` 补一格钉住「立绘矮于窗时 v 跨度 >1 是常态、必须靠 CLAMP 把越界段钳到已清零的外圈」这个前提。新包装机后按复现路径（切形象 → 进悬浮窗）真机确认恢复为正常一只。

- **触框 T 字覆盖层启动后宽度不实（pet-hitbox-debt）**：开发者选项「显示触摸 T 字」常显时，启动后的命中框比屏幕宽，旋转屏幕或调一次位置/大小后恢复——真机 logcat 证实时序：`onSurfaceChanged 720x1600 @44.911`、模型加载 `content aspect=0.48 @45.458`，中间半秒框按 `contentAspect` 默认的 `1f` 画出（比屏宽），而 `TapZoneOverlayView` **只在 `PetPlacement.tick` 变化时重绘**，`contentAspect` 赋值与 `onSurfaceChanged` 都不发 tick ⇒ 框停在过时宽度。修法：`PetPlacement.bumpGeometry()` 单发重绘信号，`onSurfaceChanged` 与 `Live2dDelegate.run()` 检测到 aspect 变化时各 bump 一次（旋转/调位那两条旧路径本就 bump，保留无害）。框几何仍只读命中函数 `hitRect()`，不引入第二真值。
- **立绘校准 ✎ 弹窗再打开显示旧值（pet-hitbox-debt）**：点 ✎ 打开弹窗时预填的校准值来自 `openCalib()`，而它被 `tapOnInitialPass(::openCalib)` 的 `pointerInput(Unit)` lambda 捕获——该 lambda 不随重组更新，于是读到的参数永远是首次组合时的 stale 值。症状：点「保存」写入新值后再点 ✎，弹窗仍显示旧值，看起来像「保存时机是取消持有态而非确定」。修法：`petCalibX/Y` 用 `rememberUpdatedState` 包一层、`openCalib` 读 `.value`（与同文件 `currentHeldWidget` 同款）。
- **原生库 strip 从未生效（apk-size-trim）**：`app/build.gradle.kts` 未声明 `ndkVersion`，AGP 默认要的 NDK 28.2.13676358 本机不存在，`stripDebugDebugSymbols` 一直打「Packaging it as is」——七个 ABI 目录的 `.so` 带着符号表原样进包。补 `ndkVersion = "29.0.14206865"`（本机实装、与 Ayagami linker 同版）后每个 `.so` 真正过 `llvm-strip --strip-unneeded`。实测收益（以 release 为准）：release v8a 物理字节数 52,203,805 → 48,791,837，**实省 3,411,968**（条目省 3,437,456，主要是 ayagami 的 3,410,128）；debug 物理字节数不变，因为它的大 dex 给 STORED `.so` 的页对齐 padding 留了空间把收益吃掉——「strip 是否让包变小」必须按 release 判。证据 `evidence/apk-size-trim/2026-12-12-ndkversion-strip.md`。
- **悬浮窗立绘旁的垂直亮线（overlay-stray-line）**：真机确诊——悬浮窗把正方形纹理 contain 进非正方窗（实测窗 521×889），上下各留一条透明带；`windowUv` 把带内像素反解到纹理 `[0,1]` 之外，纹理 WRAP 是 `CLAMP_TO_EDGE`，而头顶动画峰值会贴到纹理顶行（实测纹理 row0 列 622..635 不透明、颜色正是那条线的 (247,223,216) 族），clamp 把贴边行的颜色钉满整条带 → 一条不属于立绘、从窗顶垂下来的 1–3px 亮线，随呼吸律动。主界面 `fullUv` 恰 `[0,1]` 永不越界，故只有悬浮窗有此现象（两前端对同一纹理的唯一差异）。修法：悬浮窗上传前把离屏外圈 4px 清零（`zeroTransparentEdge`），clamp 只会拉伸透明，透明带回归「应当是空的」本意；主界面路径逐像素不变。机制由「当帧纹理 dump + 当帧几何 meta + 离线重采样复现」钉死（`evidence/overlay-stray-line/2026-12-11-root-cause-clamp.md`），不变量钉在 `PetTexturePresenterEdgeMarginTest`。
- **`/tmp` 里 sqlite-jdbc native 只增不减（room-compiler native 泄漏）**：系统 `/tmp` 散落一堆 `sqlite-3.41.2.2-<uuid>-libsqlitejdbc.so` + 同名 `.lck`（本机实测累计 68 个）。复现钉死泄漏源是 **KSP 里的 Room 编译器**而非测试运行：依赖链 `room-compiler 2.8.5 → org.xerial:sqlite-jdbc 3.41.2.2`（runtime），xerial 加载 native 时把 `.so` 提取进 `java.io.tmpdir`，清理只挂 `deleteOnExit`，而 Gradle daemon 常驻不退 ⇒ 只增不减；`lsof` 证实 `.so` 映射在 daemon JVM 内存里（PID 核对），不跑任何测试、只 `:app:kspDebugUnitTestKotlin --rerun-tasks` 即 +4 对。修法：`settings.gradle.kts` 建 `build/tmp/sqlite-jdbc` 并 `System.setProperty("org.sqlite.tmpdir", …)`（daemon 求值 settings 与跑 KSP 同进程，属性可达）。两处实测陷阱：① 该属性目录**必须预先存在**，sqlite-jdbc 不自建目录，缺失即 native 加载失败（探针 C 的堆栈落在该目录下建 `.lck`）；② daemon 内 native 只加载一次，改属性必须 `./gradlew --stop` 换新 daemon 才生效。验证：新 daemon 跑 KSP 后新提取件全落 `build/tmp/sqlite-jdbc/`，系统 `/tmp` 归零（旧残留随旧 daemon 退出被 `deleteOnExit` 清走）；收进 build 目录后随 `./gradlew clean` 回收。
- **真样本测试格静默跳过（reference 兜底路径未随项目更名）**：`PetFormWashTest` / `Moc3CaliberTest` 的 `referenceFile()` 兜底写死旧状态根目录名 `~/.Athena/projects/mea-pet-mobile-fork-fo-pr/reference`，真样本实际在 `…/projects/MeaPet-Mobile-Next/reference/`，于是「缺装置」判定成立、3 格真样本断言被 `assumeTrue` 静默 skip（全量 skipped 由 1 变 4），去水印口径的真样本回归实际没跑。修法：兜底改指当前项目目录。验证：定向重跑 `Moc3CaliberTest` 11 tests / skipped 0、`PetFormWashTest` 16 tests / skipped 0，真样本判分（主犯 1 = 210 ArtMesh185、5,468,224 字节逐量对齐脚本）与「派生 moc3 与 `乐魂.fixed.moc3` 逐字节同」全部恢复执行且绿。
- **全量回归负载相关的两处 flaky 钉死（落盘/turn 释放竞态）**：症状同款——全量 `testDebugUnitTest` 红、单独复跑绿（实测 2026-12-13 与 12-14 各撞一次）。① `DataCategoryClearTest`「消息不得从盘上复活」`expected 0 but was 3`：`clearAllChatData → replaceAll → persistAsync` 只是发信号，真落盘在 collector 协程（`JsonConversationStore`，跑 `Dispatchers.IO`，`runTest` 虚拟时钟管不到它），测试紧接着 new store 读盘没有任何等待点，高负载时「空快照」还没写下去。修法：读盘前补 `ConversationManager.flush()`（仓内现成的确定性落盘缝，`MainActivity.onStop` 同款）。② `ChatServiceConcurrentTurnTest`「两轮都结束后无在途 turn」：`drainInbox` 里 `deferred.complete` 排在 `inFlightTurn` 摘除之前——complete 一执行，等待方（sendMessage 协程）随时可能恢复并读 `isTurnActive`，而 dispatcher 在真实 IO 线程上，摘除可能落后。修法：轮尾先摘 turn、释放 guard，最后才 `deferred.complete`，让等待方恢复时 turn 必已摘除。反向验证：stash 掉本仓当日改动后该类单独跑同样绿，确认竞态在既有代码、非新改动引入。

### Removed

- **新手引导整套（merge-mea-pet-mobile-n）**：人裁 2026-12-11 连根删——遮罩式引导 `OnboardingTour`（含按步标题/正文/续播卡/段末卡与「按真实控件抠洞」的推进链）、按页介绍 `PageIntro`、`SettingsManager` 的七个引导读写方法、`SettingsKeys.ONBOARDING_STAGE` / `ONBOARDING_OPEN_COUNT` 两键（并退出备份白名单）、开发者选项里的「重放引导」入口、三语各 121 条引导文案、README 的「新手引导」一节。本裁定取代此前 2026-11-24「引导大改（只保留配置 API 段，其余按页仅介绍）」、2026-11-25「人测后三项修正（恢复真实报错段与旧式聚光逐控件介绍）」、2026-12-05「OnboardingTour 遮罩引导保持不变」三条既有裁决。备份兼容：`SettingsWhitelist` 加 `RETIRED_KEYS`，1.10.0 及更早的导出包带着这两个引导键进新版本时**静默跳过**而非整包拒收（否则用户手上的真实备份导不进来）；未登记的未知键仍然整包拒，宽容只给登记过的退役键（钉在 `RetiredSettingsKeysImportTest`）。

- **Live2D 官方 Cubism SDK**：Java Framework（`app/src/main/java/com/live2d/`）、`Live2dManager` / `Live2dModel` / `Live2dView` / `Live2dTextureManager` 与 assets 下的 37 个 Cubism GLSL shader 全部删除，APK 内无任何 Cubism 残留（核验记录见 `NOTICE.md`）。手动编译不再需要下载专有的 `Live2DCubismCore.aar`；渲染后端的 `.so` 已随仓库提交。设置「关于」页与 README 的技术栈文案同步改为 Ayagami。

- **设置「扩展」页整套（moc3-washmark-per-form 收口）**：人裁 2026-12-13「这个属于没有用的存在，扩展页整个删除处理」。删的三件是 `Moc3ToolSettings.kt`（体检/清除 UI）、`Moc3ToolController.kt`（选文件→分析→就地写回的通用入口控制器，含 `writeBack()`）、`Moc3BackupStore.kt`（`Download/MeaPet-moc3/` 备份保险——它的唯一调用点就是那条就地改写路径，实测 grep）；`SettingsPage.EXTENSION` 枚举项与入口卡片、三语各 50 条 `moc3_*` 文案、zh 的 `settings_page_extension` / `settings_summary_extension` 两键一并删。判据：清除动作已挂形象行（「去水印」派生，2b3d749d），派生路线下源形象永不被改写，孤立 `.moc3` 文件没有"源形象"主体、通用入口没有保留价值。共用件 `Moc3Analyzer` / `Moc3Patcher` / `Moc3FixGate` 归派生线保留，但收口剪掉 `Moc3Analyzer.Report.deepTargets`——它是「深度清除」模式的取数入口，该模式随扩展页退役、全仓零消费点（grep 实测），候选档（`candidates`）仍在判分里、`isClean` 照旧读它。`Download/MeaPet-moc3/` 里既有的用户文件不动（App 不再写它）。

---

## [1.10.0] - 2026-12-07

正式版（`versionCode = 23`）。本版把「打断」做成聊天的一等公民，桌面组件体系成型（菜单出口迁入可摆组件、日历与记事本联动、待办原地弹窗），落地 11 类数据按类清除，并按「不能从官方获取的都算用户数据」口径收紧备份白名单。

### Added

- **打断（cancel-interrupted-transcript）**：生成中点击转圈或按 Esc 打断当前轮次，半截 `interrupted` 气泡即时上屏；干净中断不标 failed、不弹错误卡。Room chat 9→10 新增 `interrupted` 列。
- **组件入口迁移（menu-to-widget-entry）**：日记 / 记事本 / 关系从三点菜单迁出，改为桌宠上可摆的组件入口（WidgetCatalog 三类目，点按开对应页，调位态让位）；入口瓦片沿用三点菜单原图标，补 `/notes` 斜杠命令。
- **日历↔记事本联动（calendar-notes-linkage）**：月格日历在 `remindAt` 落日的日期下显示黄字「待办」，口径抽 `NoteCalendar.todoDays` 与记事本页逐字一致（含已完成 / 系统时区）；今日格底色改圆角方形并换 `onPrimary`。
- **日历待办弹窗（widget-calendar-todo-popup）**：点月格日历任意日期，就地弹出当日待办区——完全照抄记事本待办区，勾选 / 编辑 / 回填 / 「记一条」全保留且都在弹窗内原地完成、不跳页（人裁「不跳转 ≠ 不编辑」）；无待办日期也弹同款空态。
- **组件变体扩展（widget-variant-expansion）**：调位按钮底色随主题；备忘变体——字号与长宽比档位值与文案同表登记、字号脱离摆位缩放、文本框式行数自适应。
- **天气图标三变体（widget-variant-expansion）**：weatherCode 解析，官方 48 码 + wttr 另发 125/146/149 共 51 码收敛为 7 族纯映射；WEATHER 新增 icon / icon+温度 / icon+温度+天气条件三 style。
- **11 类数据按类清除（data-category-clear）**：数据页新增管理节，聊天 / 聊天附件 / 记事本 / 日记 / 知识库 / 壁纸 / 形象 / 设置等可按类清除，带确认闸与进页重算的现存量读数；清除回执长在管理卡内。聊天附件读数与清除按落盘事实——孤儿字节（旧发送路径残留、消息行无引用）按扩展名归类可数可清，清聊天改目录级归零。
- **日记搜索历史（diary-recent-search）**：预输入态显示最近 10 条搜索词气泡，点击回填即搜，支持单删 / 全清。

### Changed

- **推理档位对齐 DSH**：`ChatService.effectiveEffort` 按模型 wire 集合校验（非法档位归 off 不发）、切模型重算；ProtocolAdapter 按 `supportsReasoningEffort` 分流：支持写 `reasoning_effort`、不支持才写各家 `reasoning` 对象；off 时不写任何推理字段。
- **退出即搜索**：日记搜索历史改在离页时统一记录（覆盖点结果 / 顶栏返回 / 系统返回键路径），不再依赖按 IME 搜索键。

### Fixed

- **工具轮历史配对与源码审查报告移植**：工具轮历史缺 assistant `tool_calls` 配对致 HTTP 400——`ChatMessage` 加 `toolCalls` 字段（Room 7→8），投影按 (turnId, callId) 回灌配对、孤立 tool 跳过，启动清存量孤立 tool 并持久化；`toolsUnsupported` 按端点键隔离（区分「序列非法」与「端点不支持」），不再进程级误置位永久无工具。移植源码检查报告修复（MP-S01 附件重试按 turnId 整轮解析 + Room 8→9 迁移 + commitRetry 原子提交；MP-S02 clear 后重启首轮不带旧消息，restore 清孤儿后游标同步平移不吞新提问；MP-S03 流内失败 / 提前断流不写成功历史 + SSE 增量解析）；流式预览边生成边显示；日记搜索系统返回回日记。
- **立绘冷启动定源**：选了非内置立绘后冷启动仍加载内置——定源从 onCreate 主线程挪进 IO 协程，主界面 loadLoop / 悬浮窗建窗 / warmUp 三处 gate 等待定源完成再出首帧；定源抛异常也放行（不再首帧永久等待）。
- **自动定位 busy 卡死**：locateFlow 提前返回路径让 busy 永停 true、按钮锁死「定位中…」——复位移进协程 finally，两条入口汇同一口径。
- **数据管理读写**：清除壁纸后主界面残留旧图（归零连纹理一起释放）；清除过的空日记库不再被补记误认成全新安装（KnowledgeStore 清除锚点，补记起点不早于清除日次日）；清完回记事 / 日记页不再残留旧条目（进页即重读）。
- **推理参数 HTTP 400**：nvidia 等不支持 `reasoning` 对象形的端点改走 `reasoning_effort`（真 key 实测：写 reasoning 对象→400、写 reasoning_effort→200）。

### Data compatibility

- **入包口径全面收紧（2026-12-07 人裁）**：凡不能从官方获取的数据一律视为用户数据、必须进备份包。设置白名单由 38 键扩到 **97 键**——此前 G4 封版排除的 `widgets` / `first_chat_date` / `region` / `pet_name`、开发者选项、同意态、运行进度、设备绑定档位全部入表；新增 LONG（首日时间戳）与 STRING_SET（屏幕识别黑名单）两条类型通道。
- **敏感项单列、默认不勾选**：`api_key` / 联网搜索 key / 两条取诗隐私确认态归入 `CREDENTIALS` 类别，导出默认不再勾选，须用户显式点名（Boolean 确认态与 String key 分类型通道收发）。
- **新增 `local_state` 备份类别**（schema 1）：日记搜索历史与知识库清除锚点此前散在独立 SharedPreferences / 侧档文件、换机即丢；现打包成 `files/local_state` 单条目随包走，导入殿后回灌、自带撤销。
- 交换格式版本不变（chat/memory/knowledge=2，notes=1，credentials=1，format=1）；Room chat 在 1.9.0 基线 7 之上经三次纯加列迁移到 10（`toolCalls` / `turnId` / `interrupted`），覆盖安装路径已挂全。八源导入承诺不变。
- 加键的单向性：新版本导出的设置包拿到旧版上导入会被拒（非白名单键整包拒）；旧包进新代码不受影响，符合既有单向前进口径。

## [1.9.0] - 2026-12-04

正式版（`versionCode = 22`）。本版完成聊天附件输入、动态兜底响应、每日开场白、知情闸注册制与运行日志增强。

### Added

- **聊天附件输入（attachment-input）**：输入框上侧小加号 + 原生文件选择器（`OpenDocument`），图片与文本/文档转文本两类；每个附件是一条独立 `ChatMessage`（DSH 解耦），按 `turnId` 投影合并进本轮请求、不破 strict alternation；本地落盘后随历史回放，多轮追问能回看图；多选删除级联删文件，重试整批重发；图片按 `inputImage` 闸按「这一颗」判（text-only 模型仍收文本附件）。
- **备份新增 `attachments` 类别**（schema 1）：`filesDir/chat_attachments` 整目录打成内嵌 zip（zip-slip 拦截），与 `pet_form` 同形；导入殿后回灌、整目录 stash 可回滚。
- **动态兜底响应系统（dynamic-opening-fallback）**：无实质输入时零 API 调用，本地响应表（Valve 打分 × DA 第一条可用 + 末行兜底）随日期/节日/时段/周末变化，独立 `opening_fallbacks.xml` 三语；同日锁定与洗牌轮转；主界面语音朗读按该开关控制。
- **每日开场白（daily-opening-story）**：注册式多源 + RSS 资讯源 + 启动触发链与底部 overlay + 独立设置页；第 6 条知情闸注册进统一知情页。
- **知情闸注册制（unified-ack-gates）**：`AckGate` 接口 + 首启统一知情页，新出端功能零改启动链；有关键复用、升级风险闸保持独立。

### Changed

- **报错原因可见（error-detail-exposure）**：UNKNOWN 网络异常不再吞成「HTTP 0」，异常 message 拼进 UI 文案（`api_error_exception_fmt` 三语）；修复文案双参被降采样吞掉导致 `MissingFormatArgumentException` 的 bug。
- **运行日志**：每次冷启动把当前 logcat 缓冲固化成一份日志（只落盘不分享），防止崩溃现场被冲掉；导出时打包最近 5 份（文件名同秒加序号防覆盖）。错误卡片新增「导出日志」按钮，与关于页共用同一导出模块。

### Data compatibility

- 交换格式 schema 自 1.8.1 起无变化：chat/memory/knowledge = 2，notes = 1，settings/credentials = 1，备份 format = 1。
- **Room chat 6 → 7**：新增 `attachment` 列（`AttachmentRef` 序列化 JSON），纯加列，旧行该字段为 null；覆盖安装走 `MIGRATION_6_7`。
- **新增 `attachments` 备份类别**（schema 1）：旧包无此条目，导入天然兼容；新版带附件的包旧版读不了，属既有「降级无路径」口径（Android 不允许低版本覆盖安装）。
- 新增设置键 `opening_fallback_pick` 不入备份白名单（运行态，每次启动可重算）；白名单键数仍 38。
- 1.9.0 可覆盖安装 1.8.4 并保留数据；可导入对外承诺的全部历史版本包：llz 1.9.0、我方 1.8.0 / 1.8.1-beta.1 / 1.8.1 / 1.8.2 / 1.8.3 / 1.8.4，源签名识别 + 映射表 + 单向向前转换链承担导入侧兼容（`BackupCompatibilityPromiseTest` 钉死八源）；覆盖安装只做最近一次改动的转换。

## [1.8.4] - 2026-12-02

正式版（`versionCode = 21`）。本版完成记事本落地、记忆系统下线迁日记、统一数据转换、日志 zip 导出；备份新增 `notes` 类别（schema 1），其余格式版本不变。

### Added

- **记事本（notes-todo）**：全新独立待办库（Room `ROOM_NOTES = 1`），**双主体写入**——用户在日历 UI 记、AI 经工具调用记，走同一单入口；**给人看的**是小米风格的四档日历 UI（整月 / 月+列表 / 紧凑月历 / 周条，拖曳切档，预渲染分组只做平移与遮罩），**给 AI 看的**是 prompt 注入；提醒 = 到点把到期 note 注入 system prompt 让 AI 在对话里主动提起（非系统通知）；读侧四路检索并行：关键词 / 时间 / 分类 / 语义（复用端侧 embedding DLC）。
- **统一数据转换模块**：`DataFormatRegistry` 一处登记全部数据格式版本（JSON 交换格式 + Room schema），备份 manifest 的逐条目 schema 与数据自身 `dataVersion` 同源；`ConversionBus` / `ConversionExecutor` / `ConversionProgress` 构成单向向前转换链 + 进度源，升级备份门接总线执行，旧包导入由转换链承担。
- **运行日志 zip 导出**：「关于 → 隐私与数据」新增打包导出运行日志（无密码 zip，含设备 / 版本头信息、native 崩溃 tombstone、logcat），便于反馈问题。

### Changed

- **记忆系统整套废止，旧记忆转日记**：`MemoryService` / `MemoryManager` / 记忆工具与搜索/三档模式下线；旧记忆一次性按日合并进日记（`MemoryToDiaryMigration`，导入旧备份包走 `migrateFrom`）；设置页「记忆系统」开关移除。聊天继续保留记忆上下文的地方由日记与检索承接。
- 备份类别新增 `notes`（`DataFormatRegistry.NOTES = 1`，新功能无历史形状）；`memory` 交换格式仍收 schema 2 用于导入旧包并转日记。
- 日历/记事本页顶栏统一为 MD3 `TopAppBar`（左上返回箭头、右上放大镜，透明背景），与其他界面一致。

### Fixed

- 月历拖曳卡顿：月历改为预渲染分组（年月 / 星期头 / 每周行），字号固定，拖曳只做 graphicsLayer 平移 / 缩放 / 遮罩，绘制阶段读 State 不触发重组；行距按屏幕实测高度计算，档1/档2 不再留白。
- 跨月日期显示对齐「日一二三四五六」（offset 按周日起算）；跨月日期档1–3 透明、档4 随遮罩渐显。
- 三日视图同小时多待办：格子改竖排最多 2 条 + 横三点按钮弹窗列出全部。

### 数据兼容承诺

1.8.4 可覆盖安装 1.8.3 并保留数据。可导入对外承诺的全部历史版本包：llz 1.9.0、我方 1.8.0 / 1.8.1-beta.1 / 1.8.1 / 1.8.2 / 1.8.3，源签名识别 + 映射表 + 单向向前转换链承担导入侧兼容。新增 `notes` 类别仅本版写出；`memory` 仍收 schema 1/2 并转日记；chat / knowledge / settings / credentials 等 schema 自 1.8.1 起无变化。

## [1.8.3] - 2026-12-01

正式版（`versionCode = 20`）；数据格式 schema 与 1.8.2 一致，同签名可从 1.8.2 直接覆盖安装。

### Added

- **多 provider 体系**：供应商页卡片式管理（内置预设 / 自定义端点）、`/provider` 命令入口、Provider ID 永久不可改、模型级 compat 下沉、请求快照最小集、当前选择五字段统一写入闸门；供应商页 compat 字段（最大输出字段名 / 思考格式 / 两个开关）按 DSH 收回归 catalog 层、UI 不暴露。
- **模型与推理**：`/model` 单开列表按供应商分组 + 参数预览档位候选（不再显示供应商/模型，避免长名挤掉档位）；推理档位全链路、默认档降级 + 未知模型探测存储、思考内容与正文分离展示。
- **请求管道**：请求编排模块化 + interceptor waterfall + step 内重试 + attempt 落库；四协议 SSE 多帧（completions / responses / anthropic / google），settle-then-commit；inbox 真排队（连发不丢中间正文）。
- **DSH 底层对齐**：SessionEvent append-only 日志 + replay/resume、session projection seam、core/tools 受保护执行、agent events/scope、compaction 事务括号与孤儿锁检测。
- **初始化与引导**：初始化弹窗改独占全屏页；供应商引导重做（添加服务→选英伟达→创建→开卡→填 Key，末步 5 秒兜底消失）。
- **自动检查更新**：预填本仓库 Gitee releases API（关于页可清空 = 不检查）。

### Changed

- 升级备份门改为二选一都盖章（导出 / 不导出接受风险），取消"暂不再问"——数据一旦转换，再导出已是改后数据无原件意义；老三键→provider 迁移排在备份门放行之后（先导出再动数据）。
- 命令预览统一灰低色 + 左下→右上细斜线；档 2/3 消息区下缘铺到屏幕底（输入框留白移到 contentPadding）。

### Fixed

- 冷启动闪退：ProviderStore 的 DataStore key 声明前移，修协程抢跑读空 key 的 NPE。
- 供应商勾选延迟：改 keyed remember 同步派生 + 移除添加弹窗选中后的模型列表（193 张卡全量组合曾卡 2.6 秒）。
- 内置供应商名重复（name == id 只显示一次）。
- SSE 按空行切完整帧（照 DSH `sse.ts`）；假服务 `[DONE]` 帧补 chunked 编码。

### 数据兼容承诺

1.8.3 可覆盖安装 1.8.2 并保留数据；可导入对外承诺的全部历史版本包：llz 1.9.0、我方 1.8.0 / 1.8.1-beta.1 / 1.8.1 / 1.8.2。源签名识别 + 映射表 + 单向向前转换链承担导入侧兼容。schema 从 1.8.1 起无变化。

## [1.8.2] - 2026-11-28

正式版（`versionCode = 19`）；数据格式 schema 与 1.8.1 一致，兼容承诺见下方。

### Added

- **整屏翻译**（fa-screen-translate）：逐框 OCR → 端侧 Hy-MT3-1.8B（ONNX q4f16，基础 ORT 零新依赖）短段翻译 → 译文贴图回原位；译文框自适应拓宽（网格切分布局，横向优先、不侵占邻居）；目标语言可选；截屏前同步摘除自家浮层，译文不污染 OCR。
- **悬浮窗「按住说话」端侧语音输入**（fa-asr）：录音链路 + Silero VAD 判停 + Paraformer 识别，AEC 主路径、失败降级停念再录；「语音仅填写」选项。
- **工具箱小工具**（fa-ocr-copy / fa-read-aloud）：框选 OCR 复制、框选 OCR 朗读、系统气泡朗读入口、聊天气泡长按朗读；剥括号选项按来源区分，系统气泡与 OCR 朗读不受控。
- **FPS 读数**（fps-overlay-dlc）：小工具「FPS读数」toggle 透明品红数字悬浮窗，可拖曳；经 Shizuku 取前台应用实时帧率（`dumpsys gfxinfo` 两次采样取差），无授权/取不到数明确降级。
- **Shizuku 按需授权**：缺 + 要用 + 已授权 → 补悬浮窗/录音/通知权限；无障碍急救保留独立通道。

### Fixed

- 贴图坐标漏算状态栏（改物理屏尺寸 + `IN_SCREEN|NO_LIMITS|cutout ALWAYS`）。
- 菜单关闭淡出后 `removeView` 闪一帧（钉死 alpha=0 + 两帧 + `removeViewImmediate`，修法注释供 llz 抄）。
- llz 1.9.0 备份导入 api_key 丢失（明文映射走 `setApiKey` 按加密态落盘）。

### 数据兼容承诺

1.8.2 可导入对外承诺的全部历史版本包：llz 1.9.0、我方 1.8.0 / 1.8.1-beta.1 / 1.8.1，以及本版 1.8.2。
源签名识别 + 映射表 + 单向向前转换链承担导入侧兼容（`BackupCompatibilityPromiseTest` 钉死五源）；覆盖安装只做最近一次改动的转换。schema 从 1.8.1 起无变化，本版包为原生直通。

## [1.8.1] - 2026-11-26

> 日期以 `git log -1 v1.8.1` 的 tag 时间戳为准（2026-11-26 +0800）；原条目误写 11-25（那是功能落库日 `82a3c6d2`）。2026-12-25 文档真值核对时更正，其余 v1.8.2~v1.10.0 各项与 tag 逐日吻合。

正式版，作为独立版本管理（`versionCode = 18`）；功能基线等于 `[1.8.1-beta.1]`（17）加下述 beta 后增量。两版同签名，覆盖升级即成。

### Added

- **围棋路数可调**：对局页顶栏一键循环 9 / 13 / 19 路，切换即重开本局，路数落盘；三语言文案同步。19 路 AI 落子主事实测 6ms，主线程无压力。
- **小游戏完善**：五款棋统一棋风（对话页可改，与提示词同属性格）、AI 节奏三档、规则页、提示（五子棋/象棋）、终局摘要与步数统计。
- **记事本三档**：`AUTO / READONLY / OFF`，替代旧的"记忆开关"语义；工具名保留、UI 正名。
- **日记搜索**：独立搜索页，词项切分 + IDF + OR 召回；空日仅完整日期直达（防乱输入穿越命中）。
- **空白日合并存储**：`knowledge_idle_ranges` 轻量区间表（Room 4→5 迁移），UI 合并行 + 行内逐日展开；空日补全仅完整日期触发。
- **工具模式与通用工具循环**：`ToolRegistry` / `ChatToolLoop`，记忆工具接入；turn 唯一槽位串行化、工具消息整轮入历史、重试按整轮清理。
- **新手引导改革**：默认链收窄、各页按页触发、聚光逐控件介绍（含真实报错段），完成标记改 DataStore Flow 且结束时才写、开发者选项可重置。

### Fixed

- **落子后界面下移**：顶栏状态文案固定单行 + 控制按钮独立成行，消除文案换行撑高顶栏、连带棋盘下移（下方按钮行不动）的症状。
- 按页引导每次进入都重新触发：完成标记改 Flow 并在引导结束时写、重置可清。
- 空白日展开卡顿与无反馈：200ms 加载提示 + 逐日行独立 LazyColumn item。
- `compact` 菜单中文统一为"上下文压缩"。

### Notes

- **版本演进**：1.8.0 = 15；1.8.1-beta.1 = 17（16 被从未发布的维护机调试包占用而跳过）；**1.8.1 正式版 = 18**。beta.1 → 正式版是覆盖升级，同签名。
- **数据单向流动**：本版写下的数据（带 `dataVersion` 的交换 JSON、三个 SQLCipher Room 库、知识库 4→5 迁移后的区间表）旧版应用读不了；**17 → 18 是升级方向，18 → 17 没有降级路径**（Android 不允许低版本覆盖安装）。覆盖升级首开会先要求导出一份备份再动迁移，那份备份是唯一退路。beta.1 之后的数据格式改动（Room 4→5、`ChatMessage` 新增 tool 角色及 turn 字段、8 个新设置键）均归属 18，不存在"beta 与正式版数据不一致"需要兼容的问题。
- **设置入包判据（人裁 2026-11-25）**：只有"能从官方这里重新获取"的那类（DLC、语音模型包）不进导出包；其余一律视为用户数据、必须可导出。据此：① 新增与设置/记忆平级的**「凭证 Key」备份类别**（`BackupCategory.CREDENTIALS`），主 `api_key` 与 AnySearch key 单列其中、可独立勾选导出；② G4 设置白名单 26→31 键（beta 后偏好键入包：联网搜索档位/provider、记事本档位、AI 节奏、棋风、围棋路数；三档滑条改造删去独立开关与复用布尔两键后由 32 回落到 31）。运行态（引导进度、设备绑定、开发者选项）继续不入包。
- **聊天页上下文用量横条**（参照 DSH TUI 分段进度条）：输入框下侧加一条分段色块——系统提示词(紫)/对话消息(绿,含摘要)/工具结果(青)/本轮注入(蓝)，左侧图例（宽屏全名、窄屏 sys/msg/tool/inj）、右侧 `总量/窗口 占比` 读数，压缩阈值处一根刻度。占比以模型窗口为分母（非压缩阈值），分段 token 走 TokenEstimate 与预算裁剪同源；发送时由 ChatService 在构造请求那一刻回传，清空/压缩/撤销后置空避免陈旧数字。
- **联网搜索改三档滑条**（人裁 2026-11-26）：一个滑条说清全部——关闭联网 / DeepSeek（复用主 key、需主模型是 DeepSeek、会花钱）/ AnySearch（匿名免 key、无账户绑定故不产生费用；只有 DeepSeek 档花钱）。砍掉「自动」档（它退化成别的档）、独立总开关与复用布尔；AnySearch key 收进可选高级项。设置键删 `web_search_enabled` 与 `web_search_reuse_deepseek_key`，档位存 `web_search_provider`（off/deepseek/anysearch，旧 auto 回落 off）。三语言文案精简为三行、档位说明直给。

## [1.8.1-beta.1] - 2026-11-25

<!-- beta 首包（versionCode 17）。正式 1.8.1（versionCode 18）另起一节，见上。 -->

### Added

- **数据前进承诺（data-forward-conversion-module）**（人裁「失败用户可见行为应是弹窗」）。这个 fork 的数据从此有版本、有统一的去处：
  - **单一转换入口**：聊天 / 记忆 / 知识的交换 JSON 统一补 `dataVersion` 信封（旧裸数组按 legacy 步无损上移），三处 Room 库版本、备份 manifest schema 与 `dlc.json` 版本闸统一登记进 `DataFormatRegistry`；转换只走 `DataConversion.forward` 一条**单向前进链**——太新拒载、缺步即拒、跳号视为登记错误，不在各读取点散写 `if (version < n)` 的兼容分支。
  - **升级首开备份门**：覆盖升级后的首次开启（首装不问——没有旧数据就没有要保的原件），先复用导出界面要求导出一份备份，转换才动手——转换前原件在手，与导入路径「包即原件」同一个保证。只有导出成功才盖章；「暂不」不盖章，下次打开还会问，日切补记也等门放行后才起。
  - **转换失败统一走弹窗**，判据按异常形态穿 cause 链认家族（不做文本匹配）。迁移路：旧数据升链失败时**原文件不动**、按 Refused 处置，启动后弹「旧数据暂未迁移」（等应用更新后可自动迁移，其余数据不受影响），不再误走 `.corrupt`；导入路：备份包里的数据转不过来时如实外抛、cause 原样穿过整体回滚包装，已落地类别逆序撤销后弹「转换失败」，与「口令错这类重试就好」的行内回执分流；首位类别就失败时不产生回滚动作。
- **会话 / 记忆 / 知识（日记）迁入三个独立加密库**（SQLite 底座三刀 + 重开化）。`meapet_chat.db` / `meapet_memory.db` / `meapet_knowledge.db`（SQLCipher，随机库口令 + Keystore 包裹，形态看盘）；升级后旧 JSON 文件**单事务自动迁移**（过新或密钥缺失整趟放弃、原文件原样保留），10 万行级实测迁移 2.9 秒、中断恢复不重复入库；会话归档改水位推进（行不挪窝）；导出改生成式（备份源撤掉最后一个文件透传路）；常驻加密的库级切换扩成四步编排（知识库入列，启用小库在前、还原反向）。检索谓词下推进库：时间窗走 date 索引、素材采集走窗口查询。
- **端侧语义检索主路（嵌入 DLC）＋检索标定收口**（承接「本地知识库（RAG）第一弓」条目里悬着的 ⑥⑦；人 2026-11-20 逐件裁）。
  - **嵌入路**：`knowledge_vec` 旁挂向量表进同库（纯加表，不动旧表旧行）；纯 Kotlin Qwen3 BPE 编码器 + int8 ONNX 嵌入引擎（真机实测 150 字事件 0.54s、语义哨兵 0.595 vs 0.292 分得开）；`LocalEmbeddingPath` dense 腿挂进检索融合并**排云端逐条翻之前当主路**（人裁），云端降为回退；写后异步重嵌——save 即返回，单飞分块回填并剪孤儿向量，DLC 开关关＝包惰性、不空烧。
  - **标定**：检索中阈采纳实测锚点 **0.5812**（端侧 dense 腿首个真命中的 cosine，否掉 0.6 占位——占位让改述召回在 CLARIFY 上空转）；融合改**语义主判分**：语义腿在场时它的分就是分，字面腿降级为语义缺席兜底（792 对真机矩阵实测：加权和把 21/33 真命中拖过中阈，两腿量纲不可通约）；事件检索面**一事件一主题**（55 字三主题一锅烩把语义分稀释漏过中阈，生成提示词加「一条事件只写一件事」）。
  - **素材路⑤改判**（判据在主体不在产出器，人 2026-11-20 裁）：与桌宠主体的交互才收——取诗两档（LLM 摘要 / 随机直取）都经 `PetUtteranceLog` 落痕（7 天滚动、纯素材非真值）；识屏的原始屏文本不进素材（只在识屏那次请求出端一次）；部件操作（拖动 / 捏合 / 菜单）不是主体经历，不采集。聊天与取诗合成一条当日时间线（[主人] / [我] / [取诗]）。
  - **affection 预留面第一块**：天基调 DayTone（Room 加列）与事件活动大类 EventActivity 随生成一次产出，软契约——漏给 / 认不出落 UNKNOWN 不烧重试，检索面不投影。预留必须赶在数据积累之前：运行时补判定会撞「不做运行时对已存内容再切分」的红线。
- **日记页**（列表 / 详情 / 编辑三态一页 + 「现在写日记」）。入口两处：悬浮菜单「日记」与 `/diary` 斜杠命令；activity 级 VM 掌状态，切页不丢选中与草稿。列表按日倒序（空摘要落正文首行）；详情给本地化日期抬头、基调徽标（未标注不显示）与朗读（长文分段链播，播放中按钮翻停止）；编辑走人改埋点；系统返回分层——编辑回详情、详情回列表，不再一步甩回聊天页。
  - **删除语义**（人 2026-11-20 三连裁）：删除当场顶替——原位补预制「今日无事」，记录身份随天位不随内容（同一天永远同一 id，覆写式顶替）；撤销连带撤顶替；原卡**物理删**不留盘——删的是记忆，盘上留一具没有任何入口能碰到的记录不必要，还原能力只剩撤销窗口里的内存快照。
  - **三态按 MD3 档二重写**（人裁档二）：列表行升 ListItem（涟漪盖整行）、基调升可点 AssistChip、编辑态保存 / 取消落底栏、顶栏动作位只放 IconButton、删除收进 ⋮ 下拉；详情顶栏保留编辑图标——自动生成条目可能没有基调标注，chip 单一入口会让编辑不可达。
  - **「现在写日记」**：顶栏入口纯复用日切补记路（确认闸与强等待全套照走，不含今天）；等待窗显示当前状态——「在等 API」也算一格，不再整个请求期停在第 0 天。
- **DLC 页**（新设置页收拢本地模型包）。本地识屏整包在此导入：OCR 与本地 VLM 捆绑一包、busy 转圈自文件挑选那刻即起、长按进入多选删除；嵌入包一行（装载 / 开关 / 卸载），两包不再捆绑卸载。`dlc.json` 的 `version` 必填、读侧 `checkManifestVersion` 拒无版包（数据前进承诺的一部分）。识屏页「导入本地识图模型 / 启用本地识图」两行并成一行「启用本地识图模型」。
- **`/quit` 斜杠命令**（人 2026-11-19 立）——应用内退出逃生通道：ROM 手势防误触让系统退出键不可依赖时，`/quit` 停掉悬浮服务并结束应用。与「缩回悬浮宠」不是一回事——那只是最小化，进程还活着。
- **输入框随内容浮动，封顶 3.5 行**（人 2026-11-05 裁：「输入框需要允许容纳 3.5 行文本，即随文本
  高度浮动，最多 3.5 高，否则太窄」）。两处都改：主界面 `ChatInputBar` 原先 `singleLine=true`，
  长句只能横向滚、读不完；悬浮窗 `OverlayInputWindow` 原先固定 40dp 高 + `setSingleLine(true)`，
  同一句话被压成一行看不见。现在都是**最小整行、随折行长高、封顶 3.5 行文字高**（那半行故意留着，
  露出下一行的头，让人知道还能滚），再多在框内纵向滚动；回车仍是发送，换行只由长句自动折行产生，
  不会往消息正文里塞换行符。

- **助手头像（外观 → 头像）** — 两档互斥（人 2026-11-06 裁）：**文本档**把聊天列表那颗 `M` 换成用户自己的
  **1 个字素**（判据按字素而不是 UTF-16 长度，`👨‍🎓` 那种组合序列算一个；留空回落 `M`）；**图片档**复用现有导入路径
  （相册选图 → `filesDir/avatar`），接一个**强制正方形**的裁剪：取框固定、用户拖图与捏合缩放，预览套圆形遮罩——
  遮罩外那圈在实际显示处本来就被圆容器裁掉，所以**预览所见即最终所见**。成品存 256px 单边封顶的 PNG，
  文件本身是方的，圆由显示侧的容器裁。切回文本档不删已导入的图（换回来还在），图片档换图时旧成品自动清掉。
- **头像进备份** — 新增 `BackupCategory.AVATAR`（图本体）与第 25 个导出键 `avatar`（G4 哨兵 24→25，人已点名）。
  头像一格存两档（空=出厂 / 一个字素 / `image:<路径>`），所以**导出时图片档只留 `image:` 标记、剥掉本机绝对路径**：
  原样进包等于把路径交给拿到包的人，还会让新机器指着不存在的文件；恢复时由 AVATAR 类别落地后回写全路径。
  拆成「档位+文本+路径」三键的写法被这条否掉了——路径属设备绑定值不能进包，那样恢复出来只会指着空路径。
  - 裁剪预览按人 2026-11-06 的三连回执修净：遮罩改成**压暗同一张图**而不是在空处盖黑（图整片铺开 +
    `ClipOp.Difference` 只在圆外画半透明黑）；捏合缩放读的是**状态当前值**而不是组合期捕获的旧值
    （旧写法每颗事件都拿同一份值乘增量，zoom 几乎不动、pan 不累加）；绘制用 `requiredSize` 而不是 `size`
    （后者被父容器 max 夹住，画布退化成预览区大小，而 `FillBounds` 仍铺满——两轴被夹的比例不同就拉伸）。

- **本地知识库（RAG）第一弓：落盘、检索、注入、备份与日记生产者**（提案 `local-knowledge-base`，
  人 2026-11-15 起逐刀放行；七刀提交 13c797d / 5f136c0 / c15a4e3 / 23aff09 / 1bafa83 / 66a55c5 / de0e07e）。
  桌宠现在有一个端侧知识库：日记是第一批住户，检索三腿取材、命中注入上下文。
  - **落盘单位＝天**（人 2026-11-16 裁的折中：「检索侧要事件作为单位，落盘和展示要求天作为单位」）：
    一天一条天记录，记录里带**结构化事件列表**——展示面读散文正文，检索面读事件（薄投影，不落盘）。
    「一天＝一条记录」的 v1 提法被否：「一天不可能只有一个事件」。
  - **注入走检索三腿**（时间窗 + 字面 + 语义回退），分层判据写在注入处：常驻记忆不占检索名额、
    检索命中不进常驻提示——两边都注入就是重复注入。`enable_knowledge` 关=这一轮不查，不删库。
  - **日记生产者**：素材两路（当天聊天历史 + 当天形成的记忆；识屏文本与交互流水专路留给下一刀），
    一次 API 调用产出散文+摘要+事件列表（结构化输出照 CloudSweepPath 契约：锁 schema、解析失败重试、
    网络失败不烧重试）。每事件 150 字为长度基准（⑨，人 2026-11-16 裁「150我认为余量充足，可以认」）。
  - **日切补记**：当天首次打开把「上一次总结到现在」补齐——区间拆按日，有素材的一天生成一篇，
    空日预制「今日无事」（事件面同预制，检索面不空）；右端恒为昨天（「不可能早上记今天的日记」）；
    失败不断进度，下次打开从断点续补。空库＝**只此一次的初始化**（人裁：从最早有素材的那天补起
    不设上限——「开应用一次发上百个请求的情况存在，但这是只此一次的初始化」；
    7 天窗口的旧案被否：「不是死盯昨天」变成了死盯最近 7 天）。
  - **素材出端要过目**（`knowledge_gen_acked`，双钮弹窗）：生成一篇日记会把当天聊天记录、记忆、
    识屏屏幕文本发给用户所配 API——未确认不发请求（闸在生成器里，不在调用侧）；拒绝是合法稳态，
    下次打开再问。同一张弹窗（KnowledgeAckDialog）一并告知检索回退出端（问话+条目摘录），
    确认两格同写——人裁 ⑫「知情不是闸……要加弹窗的话就在第一次使用时一起弹」。
    **同意不出端**：这两格不进 G4 备份白名单，换机重新告知。
  - **备份**：`KNOWLEDGE` 类别进备份五处，导出原文透传、导入整包替换可逆回滚。
  - ⑥⑦⑤ 三刀已在本版内接通：嵌入 DLC 与标定见「端侧语义检索主路（嵌入 DLC）」条；素材专路⑤落地时改判（判据在主体不在产出器），见同条。
- **首开补记强制告知并强制等待**（人 2026-11-21 裁：「首开体验可以接受缓慢和高消耗，但是必须强制告知
  并强制等待」）。告知侧：知情弹窗的遮罩与返回键不再放行（告知不可绕过，「暂不」仍是合法稳态——
  只是这一轮不生成，下次打开还会再问），文案补上「第一次会从最早没记的日子一口气补到现在，日子多时
  要等上一阵」。等待侧：确认后的重跑挂**不可关的进度弹窗**（第 x 天/共 y 天，进度源是补记器新增的
  onProgress 回调：先报总窗再逐天报完成数），写完才放行；日常单天补记保持静默——强制等待是首开
  确认流的一段，不是常态税。
- **`DISCARDED` 状态摘除**（人 2026-11-21 裁「选A删」）：`CardStatus` 收窄为 `DRAFT`/`ACTIVE`。
  前提是本版首发（v1.8.0 出厂树里没有知识库/日记这套机制，不存在携带旧状态的存量数据）——
  兼容位失去了经验前提，格式生而干净不背包袱。删除本就不是状态：日记页删除＝同 id 覆写为
  「今日无事」预制，撤销＝同 id 覆写回快照（9a01968 的语义不变）；`DRAFT` 保留给将来若启用的确认门
  （pack 导入等路径）。

- **多语言（i18n L2–L5）**：应用语言四档（跟随系统 / 中文 / English / 日本語）。基建 per-app locale 双轨（API 33+ 走 `LocaleManager`，以下走 `attachBaseContext`，edf62f8）；33+ `configChanges` 原地生效，切语言不再被踢回主界面、导航状态跨重建存活（60c6b6b）；`AiLanguage` 枚举 + `AppLangResolver` 统一解析（49e7e94）。界面文案三语资源化分批落地：设置页 15 页 + 主题预设名（批A，24765f6）、通用组件（批B1）、引导页（批B2）、widget 与聊天服务（批B3a）、悬浮窗与形象 / 取诗失败（批B3b）、识屏与屏幕页（批B3c）、ViewModel 层（批B3d）、异常与状态承载文案（批E）。语义面随语言生效：人设三语出厂变体——出厂跟随语言、自定义永远原样（18cab10）；回复语言随应用语言，尾块追加指令、TimeContext 三语化（39b5b2e）；记忆协议 / 摘要 / 识图提示词三语化，协议承重件 ASCII 不变（fea5a8b）；天气现象 / 取诗总结 / 识屏探测 / 小组件日期随语言（40076d6）。
- **五款棋**：五子棋 / 围棋 / 象棋 / 国际象棋 / 飞行棋。G0 引擎 + 入口 + 五子棋端到端（e29d01d），G2 其余四款 UI（dbaa56c），G3 对局持久化——`GAME_STATE` 进 DataStore，退出应用回来续战（7a54755）；随后多轮真机人测修（双棋闪退 / 实时画子 / 飞行棋棋盘等，1d180b0 等）。斜杠命令字面随后改英文，见 Changed。
- **主界面小组件与天气**：组件模型与持久化（`WIDGETS` 表、`FIRST_CHAT_DATE`、相处天数纯函数，bdd11e3）；渲染层按三档显示联动画（档1 画、档2 被白区盖、档3 不画，eeee345）；抽屉摆位 + 多组件 + 垃圾桶（af89937）→ 全屏抽屉（d4a408f）→ 长按拿起无缝接力（1a3f1d8）；变体框架 + 表盘 / 日历渲染 + key 贯通 + 货架抽屉（66cd7be，日历 / 表盘裁字两修 7673503 / f48c049）；「地点 / 天气」两项挂 wttr.in 快照仓库——30 分钟 TTL、地区换值即出网（f180285）、接真值单例（7fe66a1）、取文在途不 NPE（efc2f70）；wttr.in j1 客户端——中文现象优先、坏响应一律 null（aea11fd）；地点子页四级级联选区划、街道档含不选、可选自动定位（d9628b1）；相处文字三变体 autoSize 缩字，en/ja 不再溢出（85cc961）。
- **记忆悬浮窗可编辑**：左上「新增」、行尾「修改」与删除同列（75b0057）；人测更正——修改 / 删除纵列同列、新增移右上角（e0f3cb5）；编辑器可编 type 与 importance（d9b8bc1）。记忆从此不再只读。
- **Shizuku 接入（识屏无障碍的自助恢复路）**：识屏页 Shizuku 状态卡四态读数 + 请求授权，只加客户端库不碰设备（17ff626）；无障碍急救动作编排——启动 10 秒宽限仅救 ENABLED_NOT_BOUND、悬浮窗菜单「启动无障碍」手动入口、追加式写串 + 回读校验 + 摘除回填补绑，ABSENT 用户绝不代写（da93044）；撤掉错误的 newProcess 补丁闸——13.5.4 服务端 patch=5 被 MAX_SERVER_PATCH=3 误拦、菜单恒报缺授权，改按主版本 ≥13 把闸（4949da6）；急救扩到 ROM 清串场景——既往在场旗标消歧，掉绑保旗标 / 用户关清旗标，旗标在 + Shizuku 可用则启动代写恢复，真·从未启用绝不代写（f1cff0f，装机三场景闭环）。
- **桌宠名可配置**（750cf9f）：配置入口落人设区（后随外观页重排挪进外观卡，见 Changed），主界面 / 悬浮窗输入占位与关于页副标题随配置变；默认「梅尔」留空即回落；项目名一对「MeaPet」「梅尔桌宠」代码写死，不随语言不随配置（`settings_about_app_title` 资源删除）。

### Changed

- **外观与设置页重排**（人 2026-11-15 两批装机目视后的修正）。外观页一整卡混装切开重排：壁纸与背景（选图 / 模糊 / 气泡与命令预览不透明度）→ 形象（形象 + 画质档）→ 悬浮窗窗口（长宽比、启用自动）→ 桌宠外观（桌宠名 + 助手头像入口）→ 主题收尾；**桌宠名从对话页人设区挪进外观页**（名字属于形象，不属于 prompt）。设置卡标题从卡外主题色大字改为卡内黑灰字，与全应用小节标题统一；**说明一律降为短状态提示**——介绍句九处撤除，「为什么会有这一格」的讲解归新手引导。
- **关于页第三方声明（NOTICE）支持 Markdown 渲染** — 复用聊天侧 Markwon 管线照排标题 / 列表 / 链接，文本仍可复制。
- **外观 → 头像新增「显示头像」开关** — 只切显示不删配置：关掉后聊天里不画那颗圆，头像配置原样保留、重开即回；本机显示偏好，不进备份包。
- **识屏页按人给的树重排**（2026-11-06 缩进表述的那棵树）。① 砍掉页内多余的「识屏」小节标题
  （页面标题已经是「识屏」）；② 「图像通道 / 云端识图 / 导入本地识图模型 / 周期看」改成**可折叠小节**
  （与数据与备份页同一款组件），收起时标题旁给一句**现值摘要**（"OCR 已开 · 识图未开"、
  "转发给 qwen-vl-max"、"每 150±20 秒"），不报许诺——"选了转发但没填模型"就照这么说；
  ③ 措辞照字面改：「周期自动档」→「周期看」、「让它自己主动看一眼」→「启用周期看」、
  「云端视觉（整屏直发）」→「云端识图」、「用单独的识图模型」→「独立识图模型转发」、
  「本地识图（端侧）」→「导入本地识图模型」、「启用图像通道（截取屏幕像素）」→「启用图像通道」，
  新手引导里指这些格子的文案同步；④ 引导指到哪儿就展开到哪儿——小节默认折起，不替用户展开的话
  引导会指在一个收起的标题上（2026-10-30 那条"洞以下看不见"反馈在折叠布局下的复发）。
- **「启用识图」升为伞开关**（人 2026-11-06 裁：它同时管云端与本地两路）。
  以前它只管云端那一路，端侧 SmolVLM 看图另有一格自己同意；现在两路都要它先开：
  **关掉它，画面既不发出去、也不在本机看**。行为差别对"关了识图但留着本地识图"的老配置是收紧，
  方向与隐私面一致（伞关着就不该还有第二条路能看画面）。判定抽成纯函数 `localVisionActive`。
  注：树里没有「启用本地识图」这一格，我**留着**了——它是"要不要在本机多花 10–30 秒看图"的唯一
  opt-in，导入了模型就自动看图等于把成本与隐私决定权交给"装过模型"这件事。要删是一行。

- **识屏页拆成四块四张卡**（人 2026-11-06 对照：对话两块、语音三块，识屏原先整页一张卡）：
  ① 识屏总开关 + 前台检测 ② 图像通道 ③ 周期看 ④ 黑名单。一张卡把后面几块在视觉上做成了
  「识屏总开关」的子项——它们确实是下游，但那是**依赖关系**不是**层级关系**，画成子项就找不回兄弟。
- **总开关关着时其余三块变灰且不可点**（人裁「变灰且不可点」）：`Modifier.blockedWhen` 除了 alpha
  还在 Initial 通道吞掉整棵子树的触摸——只加 alpha 等于灰给用户看、行为上照样能改，那不算数。
  总开关自己永远不灰（灰了就没法开）。
- **云端与本地画面通道二选一**（人裁「互斥单选，选一个自动关对方」）：开云端任一档自动关本地识图，
  开本地识图自动关云端两档；没被选中的那一枝整块变灰不可点并附一句原因（灰而不说原因，
  用户会以为那一枝坏了）。反向不成立：**关掉云端不会顺手把本地打开**——那是用户没做过的一次选择。
  判定抽成 `localVisionAfterCloudOn` / `cloudFlagsAfterLocalOn` 两个纯函数，真值表进测试。

- **主界面三档显示**（提案 `main-screen-display-tiers`，人 2026-11-07 裁「为后续内容铺路」直接推进）。
  主界面不再是「立绘 + 常驻输入框 + 全量聊天列表」一层不变，改为三档互斥：**档1 纯净**只留立绘、
  右上 3 点与纸飞机；**档2 浮现**点纸飞机淡入底部 1/4 **纯色**白衬（跟随主题 surface）+ **最后两条**
  气泡 + 输入框，白与立绘之间的渐变只放在**白区上沿之外的一条过渡带**里（白区本体纯色，气泡不被
  冲淡），超出白区的气泡裁切不画；**档3 全白**点 spread 把白区向上延伸到全屏（过渡带随之顶出屏幕），
  全量聊天搬上白底，立绘与 3 点撤去。纸飞机三档是**同一颗发送按钮**，固定在改革前发送钮的原位
  （单行药丸内右端垂直居中：右 20dp + 底 24dp）不移动、不淡、不重挂载——档1 点它进档2，档2/档3
  点它发送，输入框只是在它左侧长出来（右侧预留 60dp 空位）。spread 左 / red-fork 右并排横排、
  尺寸贴近文字，档2 在过渡带**右侧**、档3 瞬移**右上角**（不淡；人真机验收时更正：两档都在右）；
  red-fork 一键回档1（档3 起白区收回 + 淡出，跳过档2 中间态）。档2↔档3 是白区**高度伸缩**不是
  淡入淡出；档1↔档2 只淡白衬 + 过渡带 + 气泡 + 输入框。进应用默认档1；新手引导期间强制档2
  （聚光洞才对得上号）；调位态让位回纯净档。状态栏字色跟随 surface 明暗自动反色。
  悬浮窗不跟这套联动（人裁），仍是现状常驻。

- **悬浮窗触摸死区削掉，形状与大小拆成两个自由度**（人 2026-11-14 提案「目前的悬浮窗存在不必要的
  窗口面积」，2026-11-15 逐轮定形）。装机实测：窗 311×436 里只有 142×299 有像素，**68.5% 的窗面积
  是全透明**，而 Android 按**窗框**分发触摸（`InputDispatcher` 在投递前就按窗框 + `NOT_TOUCHABLE`
  选定目标窗，`onTouchEvent` 返回 false 不会回溯到下层窗；`touchableRegion` 应用侧没有公开写入口），
  所以"点空白穿透"根本做不到——唯一可行路径是把窗口本身缩到立绘实际占到的范围。
  - **量测**：`OverlayCoverageProbe` 在模型加载后读回 surface 的 alpha，取约 10 帧的并集框与瞬时框极值
    （后者给出待机振幅，实测 9~11px），换算成画布 clip 单位的**内容框**；不写死任何"模型专用分数"，
    导入模型自适应。采样期窗口被 `applyModelAspect` 改尺寸会清空重采（混两套像素坐标的并集框没有意义）。
  - **绘制**：`OverlayContentFit` 新增两种目标——`fit`（内容铺满窗口）与 `fixedScale`（立绘按绝对尺度画、
    内容中心钉在窗中心）。后者才让"窗口"退化成纯矩形：比立绘小就裁、比立绘大就留白。
  - **形状与大小拆开**（人 2026-11-15 裁「用户设定的是长宽比例，大小靠三指捏合设定」）：设置页
    外观 → 悬浮窗只管**长宽比**（两格只取商，预填＝量测回填的立绘外接框，进去就有数、不是空框）
    与**`启用自动`开关**（开＝比例跟随量测；关＝用手填的；取消勾选**不清任何数**，取代早先那个会清数据的
    「恢复自动」按钮）。大小全部交手势：**两指＝立绘大小**（`overlay_art_h_dp`，窗口一律不动——
    我一度让窗口等比跟随立绘，被人否：窗是命中区，两指没资格改它），**三指＝窗口大小**（`overlay_win_h_dp`）。
  - **捏合期间画窗口边框**（人提：不画就是在捏一个看不见的框）：两指与三指都显，`GL_SCISSOR_TEST`
    逐条裁再 clear 描四条 2dp 边（`glClear` 不受 `glViewport` 限制，第一版只换视口导致整窗涂满品红、
    连模型一起洗掉），并按**窗口真值**而非缓冲尺寸描边（快速缩窗时缓冲滞后一两帧，会画到窗外）。
  - 窗口单边下限 100dp → **48dp**：内置模型的内容框只有 71dp 宽，旧下限把缩窗建议顶回原尺寸，
    是"死区削不掉"的真凶。
  - 顺带修掉一条既有隐患：`maxPointers >= 2` 时不再判成轻触（旧代码两指捏完抬手会误触发「单击取诗」）；
    以及 DOWN 未被消费时后续 MOVE 仍会进得来、拖拽锚点未初始化导致**整扇窗甩到手指位置**。
  - 未覆盖：PNG 立绘一路不做（它的 contain 套 `PetPlacement`，窗尺寸一变摆位基准就漂，且贴底对齐做不到
    居中）；换形象后按各自内容框重测只过了代码未装机。两面转工作项 `overlay-form-switch-and-png-path`。

- **斜杠命令预览：滚不动与底色透字**（人 2026-11-15 装机判为两条真问题）。
  - 滚动：表里 12 条命令，弹层只见 5 条且**滚不动**——`/export`、`/context` 与四款棋够不着。
    根因两处叠加：`candidates.take(5)` 让第 6 条以后压根没进 compose（滚到头也没东西），
    且 `verticalScroll` 写在 `heightIn(max=…)` 之前，封顶没限住视口、滚动不生效。
    现在全部条目进 compose，封顶排在滚动之前；「最多可见 5 条」的封顶值不变。
  - 底色：`surface.copy(alpha = 0.96f)` 之下，retry/rewind 两行背后能读清底下那屏聊天气泡的残影。
    新增外观页「命令预览不透明度」滑杆（0.6~1.0，`slash_preview_alpha`），**默认 1.0**——
    缺陷不该让人装完还得先去发现滑杆才算修好；想更透自己往下滑，下限 0.6 再低就读不清命令。
- **五款棋的斜杠命令改英文**（人 2026-11-15 裁「以符合用户习惯」）——`/五子棋 /象棋 /飞行棋 /围棋 /国际象棋`
  改为 `/gomoku /xiangqi /ludo /go /chess`。命令这一层是主流 Agent 的键入面，中英混排会让人猜哪种写法有效。
  说明文案仍是本地化的（`开一局五子棋` / `Start a game of Gomoku`），变的只有命令字面；
  中文写法**不再是命令**，照旧当普通话发给模型，不静默吞。顺带删掉 `GameType.slashName`
  （同一批字面量的第二份拷贝、无任何读取点，改名时不会报错只会静静过期）。

- **启动性能四刀**：S2b′——模型未启用 5.3+ 高级 blend 时跳过 474 个 blend shader 的生成（c5c9b03）；S3——纹理 / 壁纸解码移出 GL 线程，Bitmap 级预热（1cd3079）；S4——壁纸先于模型上屏 + 模型解析后台化（9335638）；Compose `collectAsState(initial)` 改用 onCreate 已读真值，首帧不再把 wallpaperPath 经 `ifBlank{null}` 篡改回 null 触发二次装载，冷启省一次 GL 线程同步解码 43–67ms（a5ea38d，装机 4/4 复测）。
- **合并 llz121517 并行线**（PR #32 fc99334 与 3a9014a「取两家之长」）：语音合成连根换 sherpa-onnx——本线此前的英文端侧管线与「ja 诚实不可用」策略随之退役，`[1.8.0-llz]` 一节各条目随合并生效、取舍见该节；悬浮窗保留实质更新（透明度离屏整幅合成等）；稳定性修复进主线：进后台补写移出主线程、老用户不再被误判为首次启动（`awaitLoaded`）、任务根外启动崩溃、Live2D 纹理预热失效（MIUI 等 ROM `assets.list` 无尾斜杠）、破坏性操作统一「立即执行 + 可撤销」、软键盘改应用自身 inset 避让、设置同步读取不阻塞主线程等。

### Fixed

- **档2 白区被键盘缩小、右上两钮不随动**（装机报，两刀）——整页 `imePadding` 把盒子削矮后屏高取自削矮值，白区（屏高 × 1/3）跟着缩：ime 高度加回基准，键盘弹出时白区大小不变、整块上移；右上两钮原先按整屏减推 top、键盘一弹就留在原位，改按「盒高 − 白区高」贴线随白区走。
- **短会话的归档历史不可达、发新消息才翻出旧消息**——翻页钩子挂着 `canScrollUp` 守卫：活跃段一屏装得下时列表滚不动、钩子永远等不到上滑，唯一触发路径成了发送后自动滚底动画恰好穿过顶部三行。防连环触发本就靠回锚闸 + 翻完摘钩子，守卫只剩副作用，去掉。
- **旧 both-on 状态不再把识屏设置页锁死**（人 2026-11-06 点破：「自动关对方情况不存在，因为会变灰，
  不可点，天然阻止同时的情况」——但那说的是新流程；老配置/老备份恢复里两枝同时为真是合法遗留状态，
  双向都锁＝两枝全灰、谁也关不掉，页面冻死）。锁向改为**不对称**：本地枝"云端被选就锁"，
  云端枝只在"本地独占"时锁——云端永远留一条出路，操作它时自动关掉对方，把遗留状态捋回二选一。
  锁向抽成纯函数 `visionBranchLocks`，真值表里专门有一条断言：**任何组合都不许两枝同时锁**，
  锁定的优先级与运行侧 `resolveScreenRoute`（云端赢）一致。
- **悬浮窗输入框中文顶部被裁**（`overlay-input-cjk-top-clipped`，10-26 登记后一直没查成因）——
  成因不是字体内边距、也不是行高小于 CJK 的 ascent，而是 **`background = null` 把平台默认内边距
  一起摘掉，首行 line box 顶到 y=0**：CJK 走 Noto/DroidSansFallback 那类回退字体，
  **墨迹上沿高于排版用的 `fontMetrics.top`**，高出的那几像素正好没地方去。
  按代码算下来量级只有几个 px（14sp 的 line box ≈ 37px，而框是 80px @320dpi，空隙全在下面），
  所以「框高 1.5 行 + 默认滚到底、只剩半行提示」那个形状撑不住，真被切的是 line box 之上的墨迹——
  **远小于半行**。治法也不是加高，而是**给上沿留量**：上下各 10dp 内边距；浮动高度改造顺带收掉它。
- **识屏那句「服务未连接」不再把系统侧绑不上说成用户没开** — 两层问题一起修：
  ① 设置页开关那行原先只读总开关，服务缺席时照样写「已开启：除黑名单外默认可读」，
  而同一页下一行是「前台检测：未启用」、触发时又报「去系统无障碍里启用」——三句互相打脸，
  用户按第一句理解自己的设备（用户 2026-11-06 报：提示为假，实际已经启用）。
  ② 真机读数坐实了第二种病确实存在：`W ActivityManager: bindService exceeded max service
  connection number per process, callerApp:system intent:{cmp=com.meapet.mobile/.screen.ScreenRecognitionService}`
  ——系统那一格是开着的，而 `system_server` 自己的每进程服务连接数占满，绑定当场被拒，
  我们的 `onServiceConnected` 永远不会来。这与本包无关，也不是设置问题。
  现在服务态拆成三档（未启用 / 已启用但没绑上 / 已连上），由「系统授权串」与「进程内服务在场」
  两个独立事实合成；状态卡、开关说明、悬浮菜单触发失败那句都按档说实话。绑不上那一档给的是
  重启一次、或在无障碍列表里把本服务关掉再打开，而不是把用户支回他已经打开过的那一格。
- **主界面点桌宠毫无反应**（人 2026-11-16 报；清应用数据无效，因为压根不是数据）。根因在
  `MainActivity` 那条挂在根布局上的触摸旁路观察器：`ViewGroup` 只在**本次 DOWN 有子 View 认领**
  时才把后续的 MOVE/UP 继续发进子树，一个都没认领时它后续只调自己的 `onTouchEvent`，整棵子树被跳过。
  点在立绘区时 Compose 侧没有可点内容、`GLSurfaceView` 又不可点击，于是 DOWN 无人认领，
  **UP 永远到不了观察器**，`Live2dDelegate.onTouchEnd` 不执行——分区语音、单击取诗、视角跟随收尾
  一起哑掉。装机实测把这条钉死：`input tap` 落在立绘区时 UP 只到 `Activity.dispatchTouchEvent`
  就断，落在气泡/输入框上时 DOWN+UP 都到观察器；悬浮窗没这个毛病，因为它的 `GLSurfaceView.onTouchEvent`
  直接 `return true` 认领整次手势。治法同口径：根布局 `onTouchEvent` 兜底认领没人要的手势，
  子 View 认领时行为一个字节不变。
- **点击反馈的字幕被三档改革误藏**（人 2026-11-16：「应该在档1 出现的气泡跑到了档2」）。
  字幕（分区语音那句 + 单击取诗那句）走 `emitTapMessage` → `ChatRole.system` 消息，历史上一直
  **寄生在消息列表里当一行 system 横幅**；11-07 的三档显示把「档1 隐藏所有消息气泡」落实时，
  白区整层不组合，顺手把点击反馈也一起藏了——纯净档里立绘开口只有声音没有字，要切到档2 才看得见。
  两者时间差三周、提案里没交代会冲突（`main-screen-display-tiers` 通篇不提取诗/分区语音）。
  现在字幕自成一格（Layer 1.5）：摆位照 1.7.x 列表里的原位（底对齐、离底 88dp、水平居中、
  透明度仍吃用户的气泡透明度设置），档1/档2 都画，档3 立绘整层撤去、字幕没有归属体故随立绘撤；
  列表侧同时把 system 行摘掉，避免档2 同屏两遍。`ChatRole.system` 在 UI 里本就只有这一个来源
  （系统提示词只在组装 API 请求时临时造，不进历史列表），所以不需要按内容再分叉。
  顺带堵上同一处的另一半漏：档3 白区铺满全屏，立绘**只是被盖住、旁路观察器照收不误**，
  点一片纯白会放出一只看不见的宠物说话（人 2026-11-16 裁：档3 的触摸区要抛弃所有接收到的输入）。
  新增 `Live2dDelegate.petOnStage`，与调位/对局页两道闸并成一个 `touchBypassed` 出口，
  由 `effectiveTier` 驱动；实测档3 连点三处零反馈、回档1 立即恢复。

- **会话历史与上下文预算彻底分层**（人 2026-11-16 定性为 BUG：「历史应该分两层，一层是上下文
  预算，一层是历史记录，目前是混淆的」；分 A→F 六刀，提交 8f3cd22 / 28d5606 / 7b0bef9 / bded7a5 /
  本次）。原来一份 `List<ChatMessage>` 同时回答"给用户留多少"和"发给模型多少"，超预算就
  `iterator.remove()` 加落盘——**省 token 的手段因此获得了销毁用户记录的权力**。现在：
  - **历史是追加式的**，唯一能删它的是人的多选删除/撤回；上下文是一条持久化的**游标**，
    只在超阈值时前进，且**落点必须是提问起点**——原先按固定 8 条前进会把一条提问和它的回复
    切开，模型收到一句没有提问的孤儿回答（照 DeepSeek Harness 的不变量"成对绝不拆开"补上）。
  - **预算单位从条数换成 token**（官方 `threshold = min(W×0.8, W−O−headroom)`），
    提供商页新增"模型上下文窗口 W"一格（O 用已有的 MaxToken）。**校验在写入侧**：
    装不下就当场拒写并把理由摆回那一格，而不是静默夹一个数——静默缩水的症状是"它突然
    什么都不记得"，没人会往设置上想。retain 系数取 0.5 而不是官方的 0.16：那是百万 token
    窗口上压缩后的留量，搬到本仓 32k 默认 W 上会把窗口砍到约 4k token。
  - **`/compact` 改成划界而不是替换**：摘要插在"被收拢那段"之后，人从上往下看到三段——
    被压缩的原文（可翻、不发）→ 摘要（发、默认折叠收成一行）→ 仍在上下文里的原文。
    配套删掉"可回退副本"整套（文件 + 三语文案）：原文从来没被删，再备份一份就是第三份真值。
    边界存**摘要 id** 不存下标，所以多选删除让列表平移也不会指错。
  - **按周期切分片**（照 Minecraft Java 的存档管理）：活动片名不变，归档片
    `meapet_conversation_<yyyy-MM>.json`，**片名即索引**（不另建会漂移的清单）。归档线三条
    上界缺一不可：周期线、压缩边界、上下文游标——越过第三条就是把还在发的消息归档，症状是
    用户觉得它突然不记得上周的事而盘上明明还在。会话文件格式升到 v2（裸数组→带 `dataVersion`
    的信封），走**单向升级链**：加载时逐版本升级、升级前把原样字节留档 `.json.v1.bak`、
    之后不再认旧格式；读到比自己新的文件**拒载并提示升级**，因为 `ignoreUnknownKeys` 会静默
    丢掉游标，而游标归零等于一次把全量历史发给模型。备份条目 `chat` 随之 bump 到 2 且只收旧。
  - **"清除对话"按人给的语义落地＝清屏**：推显示锚点（持久化，重启后仍接着上次的位置）
    并结束当前上下文，历史一条不动；清历史只有多选删除那一条路。
  - **上滑翻阅归档历史**：翻出来的内容走 `ChatUiState.olderMessages` 独立一格，**永不回灌上下文**
    ——归档回到模型视野的唯一途径只有日记与笔记，且都不是直接回流。粒度是人后补的一裁
    （「翻阅粒度改成轮次对齐分页」，提交见下条），归档行支持修改与多选删除
    （后端因此要能落到片里），撤回/重生成/重试不给：撤回去"撤回"一条归档历史没有意义，
    而重试会把一个月前没发出去的句子重新发一遍，那不是重试是替用户突然开口。
  - 顺带修掉同一处的三件小事：`/context` 的用量估算原先数全量历史，分层之后那是报一个比实际
    大一圈的假数字而这格的全部价值就是数说得准；token 估算器从 VM 提到 `TokenEstimate`，
    两处各写一份迟早让"屏幕上的数"和"实际切的数"对不上；`ChatViewModelTest` 里那条
    "reloadHistory 丢弃被窗口裁剪的旧消息"钉的正是错误规格，改名并把来路换成归档/删除。
  装机实测：造 v1 文件冷启动 → `Conversation upgraded v1→v2` + 原样字节留档；跨月文件 →
  `Archived 2 older messages into 1 shard(s)`；带边界文件 → 历史 14 条时请求只发 10 条；
  上滑翻页接缝正确（十月 0-9 句接十一月 0 句）；W 填 4200（装不下 4096 预留）→ 当场拒写并把
  理由显示在那一格，盘上仍是上一个合法值。

- **翻阅粒度改成轮次对齐分页**（人 2026-11-16 裁；上一条里"一翻一整月"是它的被替代方案）。
  新格 `chat/HistoryPager`：一页**至少 50 条且含两个提问起点**、单次**上限 500**（三个数照
  DeepSeek Harness 的翻阅口径），**切点只能落在提问起点**。按片翻做不到的正是这条下限——
  一片可能只有三条，于是"一页"退化成"一片"，用户点十几下才够到上周。现在归档片先并成一池
  （`loadOlderPool()`，只读、不进上下文），再从池子最新一端按轮次切页。三个数冲突时的次序
  写死并测死：**拆轮 < 破"至少两轮" < 破条数下限 < 超上限**（528 条三轮那种情形收成 48 条，
  而两个 301 条的长轮宁可整页 602 条超上限，也不交出一轮孤答）。VM 侧把"还没读盘"和
  "真翻完了"拆成两态——旧实现都拿"待翻月份为空"表达，于是翻完最后一片会重扫目录把已翻出的
  月份又摆回来。
  **装机实测抓到一个连带 BUG**：回锚的 `LaunchedEffect` 里 `olderAnchorId = null` 写在
  `scrollToItem()` 之后，而后者是挂起函数——被打断时那一行根本不执行，闸门永久落下，
  症状是"翻到第二页就再也翻不动"（140 条归档停在第九月 020 问）。改成**先落闸再按位**：
  按位失败只是让人停在这页开头，闸门焊死是翻不动。修完装机连翻三页 50 / 50 / 40 收敛到
  `九000问`，`Paged in … left in archive pool` 日志留作日后排查"翻不动"的第一手读数。

### Notes

- `versionCode = 17`（1.8.0 是 15）。**16 被跳过**：它被一个从未发布、只装在维护者测试机上的调试包占用；跳号让装过那个测试包的设备也能正常覆盖升级，而不是被版本对账挡在门外。
- 签名与 1.8.0 同键，可覆盖安装。**数据前进是单向的**：本版写下的数据（带 `dataVersion` 的交换 JSON、三个 Room 库）旧版应用读不了；覆盖升级后的首次开启会先要求导出一份备份再动手迁移（见「数据前进承诺」条）。
- 语音模型包随 sherpa 换代与旧版不兼容（6 文件约 84MB）：升级后按语音设置页引导重新导入，支持从本地导入（见 `[1.8.0-llz]` 的「语音模型包换新」条）。

## [1.8.0] - 2026-11-06

### Added

- **识屏** — 桌宠可以看你正在用的屏幕。三条通道：① 文本通道读无障碍节点文字（不需模型、不截屏）；② 图像通道截屏后在本机跑 PP-OCRv4（独立子开关、需 Android 11+、模型从本地 zip 导入约 15MB，**像素不出设备**）；③ 云端视觉把整屏画面发送到你配置的 API（独立 opt-in、默认关；「检测识图能力」会自动判定聊天模型能否看图，也可改走「单独的识图模型」两模型支，连续失败 3 次自动回退本地）。另有端侧 SmolVLM2 本地识图补一句画面描述（四件套约 262MB，只从本地导入）。**总开关默认关**，黑名单逐应用反向勾选、任何触发路径都不例外；可关键词触发、悬浮菜单触发，或开「周期自动档」让它每隔 x±随机秒自己看一眼（熄屏跳过、在途跳过）。不绕过 `FLAG_SECURE`、不做持续录屏。**边界说准**：截到的画面只留在内存里最近 5 帧的环形缓冲、不写盘也不进对话历史，但读到的文字与本地识图那句描述会作为一条消息**进对话历史并落盘**（清除对话即一并删除）——隐私政策 v1.5 第三节照此写明。
- **新手引导** — 分五段的聚光式引导，跨启动续播：段1 提供商·介绍（含真实报错那一眼）→ 段2 提供商·教设置 + 语音·介绍（含单击取诗与检索线）→ 段3 语音·教设置 + 识屏·介绍 → 段4 识屏·教设置 + 对话/外观（含形象卡与画质档）/数据与备份·介绍 → 段5 聊天页三点菜单（位置大小、compact、查看记忆、清除对话、悬浮窗）。第 2 次起打开先全屏问「要不要继续」；跳转类步骤（点菜单、点设置、点返回、点入口）等用户真的点下去才推进，讲解类点任意处继续；提示卡只在目标控件坐标登记好之后才画，不会先浮出来。文案按「这一步在哪一段」两套分开：介绍段讲概念，教设置段讲该填什么，并按现值说实话（模型没装好、服务没授权都照实说）。任何一步都能跳过，跳过即不再打扰。
- **单击取诗** — 单击悬浮桌宠按概率取一句一言（Hitokoto）；可配搜索通道与关键词，「开发者选项」（关于页连点 5 下版本号解锁）里调概率档。
- **数据与备份** — 新增「数据与备份」子页：常驻加密（落盘数据整体加密，双向迁移逐路续传、可作废）+ 加密导出包（设置 / 对话 / 记忆 / 壁纸 / 形象）与导入恢复。

- **自带形象** — 「外观 → 形象」可以换成你自己的：导入一张 PNG 立绘，或导入一个 Live2D 模型 zip（VTube Studio 那种目录结构直接可用）。两套渲染共用一个来源开关，主界面与悬浮窗同步切换；导入的模型按 Cubism 原生路径加载，moc3 版本受 Core 限制（实测 v4 可用）。可以存多套、随时切回内置，删掉当前那套自动回落，不留空白形象。
  - **画质档**：导入时把纹理等比缩到所选单边上限，档位为 **原画质 / 2048（默认）/ 1024 / 512**。
    「原画质」不降采样，只被这台机器的单张纹理硬上限夹住（超过不是变糊，是直接上传失败）——
    它是"不许高于默认上限"那条旧口径的**唯一例外**，代价自己担：4K 多页模型走原画质按算术要 936–1107 MiB 显存，
    导入结果里会把「张数 × 单边 ≈ 多少 MB」直接写给你看。降档保留，且**换档要重新导入**——每次导入都新增一套形象，不同档位各留一份（列表里会看到同名但 px 不同的两套，这是有意留的）。
  - **加载失败不再静默**：选中的形象在这台机器上加载不动时，退回内置渲染但**不改你选的项**，
    并在「外观 → 形象」用一行红字说清是谁顶了谁、该换档重导——静默回落只会被读成"形象坏了"。
  - **悬浮窗不再裁**（2026-11-15 更新：「裁不裁」改由用户自己用三指决定，见 Unreleased 的悬浮窗条目；本条在自动量测那一路仍然成立）：窗口尺寸改由模型画布比例推导，不再写死一个方框；PNG 立绘按 contain 居中贴底，点击判定与绘制共用同一份矩形，不会出现"看得见却点不到"。
  - **待机动画**：模型没有名为 `Idle` 的动作组时，扫目录找未被引用的 `*.motion3.json` 兜底（优先名字含 idle/待机/待機 的），借用第一组做待机。
  - 导入的形象**进备份**（属于数据）；内置模型不进包——它随应用分发。
- **主界面摆位** — 三点菜单新增「位置大小」：进入后输入框与右上角三点让位，只留右下角一个 ❎，
  **返回键等价于 ❎**（所以没有"取消"，误拖会保留，复位在「外观 → 形象」里）。
  单指拖动挪位置，双指捏合改大小（缩放锚在底边中心，脚不漂）。
  位置与大小都是**全局一份**、所有形象共用，存的是屏幕比例而不是像素，所以换分辨率与换机仍成立，
  并随备份一起走。拖动范围按"身子至少留一成屏在画面里当把手"现算，不是固定比例——
  小形态也能贴到上沿，压到下沿后再缩小会自己让回来。
  分区语音那个 T 的交点恒为命中矩形中心，随形象一起走；「开发者选项 → 显示触摸 T 字」可把命中框与分区线画在屏幕上，所见即命中。

- **一个模型包导成多套形象** — 包里几个 `*.model3.json` 就导几套（公益包、新旧双版本包、多服装包常见此形状）。每套切自己的子树、按自己的张数与边长推档，任何一套失败就整包回滚，不留半套。中文打包常见的 **GBK 条目名**也能正常导入（旧实现按 UTF-8 解名字，会把落地文件名解坏，症状是"缺少 moc3：若藻.moc3"——文件明明在包里）。
- **更新检查地址改为用户自填** — 「关于」页新增一格 releases API 地址，**留空 = 不检查**。出厂不再指向任何人的仓库：此前硬编码指向上游作者的仓库，这个 fork 的检查请求与报障链接都发去了别人那里。
- **关于页可读许可证** — 「关于 → 开源许可」新增两页：**MIT 许可证全文**与**第三方组件声明（NOTICE）**。文本不是往 `assets` 里手抄的副本——构建时由 `copyLegalDocs` 从仓库根的 `LICENSE` / `NOTICE.md` 原样复制进生成的 assets 目录（实测随包件与仓库件 SHA-256 逐字节相同），所以应用里读到的与仓库里的永远是同一份。以前第三方声明只存在于仓库里，装在手机上的人没有任何途径读到自己这台设备上的程序包含哪些第三方组件。

- **开发者选项新增两格** — 「显示触摸 T 字」（把主界面的命中框与分区线画在屏幕上，所见即命中，画的就是判定用的那一份几何）与「重置引导进度（次数与段号归 0）」（从头重放整段引导，不用重装）。

- **`/compact` 压缩上下文** — 在输入框里打 `/compact`（或点三点菜单里那行 `compact`，两者同一条路）：把较早的对话交给模型压成一条「前情摘要」，最近 6 条原样留着，**被替换掉的原文另存一份可回退副本**（文件名会写在提示里，与正式历史同一条写路——常驻加密开着时副本也是密的）。判据是**整条输入正好是 `/compact`**：句子里出现 compact 一词照常发给模型，不当命令吞掉。少于 6 条不压缩（一次压缩自己就要花一条请求）；模型没返回摘要时历史一个字都不动。省的是后续每次请求带出去的上下文长度。摘要虽然存在 assistant 角色上（否则不会被发回模型），
  但 UI 给它**单独的居中圆角气泡**，不套助手那一侧、不挂那颗"M"头像——它是应用替对话写的备忘，不是 Mea 说的话。
- **消息级操作** — 聊天气泡可以撤回、修改、多选。入口两条（不自造第三种手势）：
  **最新一条助手回复下面**两个按键「重新生成」「复制」，**靠左**（跟着气泡靠右的话，
  同一对按键每轮都会换边，用户会以为它们只属于那一句话）；最后一条还是**没得到回复的提问**
  （含发送失败那句）时这两个按键都不出现——「重新生成」在那一格没有对象，提问的复制与重试
  另有去处（长按菜单、气泡里的「重试」）。两枚键的面是**图标**而不是文字（维护者自绘的 SVG：
  循环箭头＝重新生成、两张叠纸＝复制，转成 `ic_regenerate` / `ic_copy`，与 `ic_menu_compact` 同
  不在 MDI 之列），`contentDescription` 保留。**长按**开统一完整菜单
  （复制 / 修改 / 撤回 / 多选），每条消息一致，菜单左上角贴在**手指**上并按屏幕宽高夹住
  （上一版锚在"气泡左下角"，但量到的是那层撑满整行的包裹 Column，横向差值恒为 0，
  症状就是菜单恒在屏幕左沿；助手正文是 `TextView`，它吃掉触摸，所以长按落点要由它
  记下按下坐标再换算回行内，用户 2026-11-06 回执）。
  列表正文的**系统文字选择全部摘掉**：用户气泡的 `SelectionContainer`、助手正文 TextView 的
  `setTextIsSelectable`、识屏展开原文的选择容器——原本长按正文会先唤出系统选择菜单与浮标，
  和操作菜单抢同一块像素；助手正文是 View、会把触摸吃掉，所以长按改由它显式上报给消息行，
  链接点击不受影响。要慢慢选字请用「复制」那个弹窗。撤回一句提问会把它引发的回复一起撤掉（问题没了、回答还留着比不撤更怪）；
  **修改只改文本，不重发也不截断**，且提问与回复都能改（旧口径"修改并重发"会顺手丢掉这条之后的整段对话，
  而改文本的动机是"这句写错了"，不是"再问一遍"）。进入多选后底部输入栏让位。

### Changed

- **助手头像与气泡尖角同侧** — 原先头像底部对齐、尖角却在左上角，尖角指向空白而不是头像（用户 2026-11-05 第 9 格）。头像改为顶部对齐，与 topStart 那颗尖角对上。
- **发送失败不再抹掉用户那句话** — 旧口径是"失败即回滚出历史"，代价是说过的话在重启后凭空消失
  （UI 上因为还留着乐观副本而当时看不出来）。现在改为**留下并标失败**：气泡下方标「未送达」并给重试，
  重试按钮按消息 id 定位（不再"猜最后一条 user"）。而回滚原本想挡的"幽灵消息污染上下文"，
  由组装请求时排除失败消息来挡——两件事不必互为代价。

- **隐私政策升到 v1.5** — 新增第三节「识屏（读取屏幕内容）」：默认关、黑名单外默认可读、三条通道各自的处理与去向（文字与描述会进对话历史并落盘、画面只在内存、云端视觉是唯一让画面离开设备的通道）、不绕过 `FLAG_SECURE` 与不持续录屏、授权可随时收回与如何清除。此前政策正文只写「无统计 SDK、不采集使用数据」，对这一版新增的读屏能力一字未提。
- **署名与仓库地址收回本社区分支** — 隐私策略正文的制定者、关于页与引导读到的开发者名改为 `FlexiAtom`，代码仓库地址改为本分支的发布线。这些值原本由 `local.properties` 注入、缺失时兜底到上游作者和他的仓库——两条线签名证书不同，把本版的数据处理者署成上游、把 Issues 导去上游不能这么发。交流 QQ 群那格**保留原值**：群归本版维护者，上游作者已不在里面。
- **备份导入不再校验体积** — 原先导入侧有三道字节闸：暂存包 128 MiB（选文件前查一次、读完再查一次）、单条目解压后 64 MiB。把形象纳入备份之后，这些数字开始挡用户自己的路：**形象类别是一个条目装整个 `filesDir/pet`**，原画质一套 8192×2 纹理实测 100 MB 上下，两套必然越界——症状就是"我的包导不回我的机器"。三道体积闸全部撤掉，改按资源种类下闸：文本条目（设置/对话/记忆 JSON）保留 64 MiB 的**内存**上限，因为它走 `readBytes` 整读进堆，而包方的 `bytes` 与 zip 头都是自报值（deflate 对全零正文能压到千倍级，不设这道闸一个几百 KB 的包就能撑爆堆）；二进制条目（壁纸、形象 bundle）改为流式写盘、不设字节上限——磁盘才是它们的边界，写不下会从写入本身出声。壁纸与立绘的解码路径本就带 `inJustDecodeBounds` + `inSampleSize`，不会因为包变大而 OOM。回归用例：65 MiB 的 `pet_form` 条目现在整份解得出（旧实现拒绝），同尺寸的文本条目仍被拒。
- **更新检查吃两种平台形状** — 发布线搬到 Gitee 后，原先只认 GitHub 那一种返回的解析必然失败。现在单对象（GitHub `/releases/latest`）与数组（Gitee `/releases`）都吃：数组**按版本号取最大者而不是按位置**（Gitee 实测升序返回，取首项会永远报最老的版本），预发布与草稿都不算正式版；仓库建好但还没发版时 Gitee 回 `200 + []`，这报「尚未发布正式版本」而不是「解析版本信息失败」。Gitee 的返回体里没有 `html_url`，链接给的是实测 200 的发行版列表页——`/releases/tag/{tag}` 与 `/releases/{id}` 实测都被 302 到 `repository/archive`（不存在的 tag 也一样 302），不是能在应用里打开的页面。GitHub 的 API 版本头也不再发给别的平台。输入框下补了两条示例地址。
- **设置页的长解释归位** — 五处常驻长文案按逐条点名砍掉或挪进引导；`SettingsSwitchRow` 的说明行改为可空（以前是必填参数，等于用类型系统逼每个开关配一句解释）。
- **触摸面与视觉面一致** — 主界面下拉菜单与悬浮窗双击菜单的行都撑满卡片宽度，消掉"看着是菜单、点上去不响应"的死区。
- **形象加载失败那行红字改了归因** — 旧文案只建议"换低一档重新导入"，而坏文件换档重导一百次也还是坏的。现在给条件式两条（扛不住这个尺寸 vs 文件本身有问题），异常原文附在末尾。
- **「隐私政策」措辞统一为「隐私策略」**（用户可见文案 5 处）。
- **纹理画质档的 2 的幂地板只在 Live2D 那一路施加** — 立绘的采样器本来就允许 NPOT，取幂对它是纯损失。如实记：这一改今天没有画质收益（立绘恒按单张推档、档位本身都是 2 的幂），它修的是理由而不是像素。
- **识屏的两句告知补全** — ① 总开关**关闭态**那句现在直接写明后果（「打开后，除黑名单里的应用外，前台应用默认可读」）：此前「除黑名单外默认可读」只出现在开启之后那一支，跳过新手引导的人在拨开关之前拿不到任何告知。跳过者不再单独弹告知窗——文案已承担该职能（2026-10-30 裁）。② 无障碍未授权时的指引（设置页与引导各一处）补上 Android 13+「受限设置」那一步：非应用商店安装的包默认被这道闸挡住，不提它，照引导走的人在系统无障碍页里根本找不到本服务。

### Removed

- **移除友盟+ 统计 SDK** — 依赖、`BuildConfig.UMENG_*`、`ACCESS_WIFI_STATE` 权限、预初始化/正式初始化、首启隐私授权弹窗、关于页「统计数据采集」卡片、`PrivacyConsentManager` 与 ProGuard 规则全部删除；隐私政策收敛为「无统计 SDK」单版（v1.4，2026-10-22 修订），首启仅保留「是否启用检查更新」弹窗；CI 不再需要 `-Pumeng.enabled=false`。移除动机：友盟 SDK 走自有网络栈，绕开应用层新增的 8-SPKI 证书黑名单（2026-10 eMudhra 事件），且无 GMS 的国产 ROM 无法假定收到 Play Services 的证书封禁。

### Notes

- **升级要先卸载（这一版特有的破坏性）** — `applicationId` 仍是 `com.meapet.mobile`，但**签名证书换了**：
  本版用新自签证书（`CN=FlexiAtom, OU=MeaPet Community Edition`，证书 SHA-256 指纹
  `14da204fb9e47e08386de39701ef483a9c12b1991511fce4fab0ac261a639d31`），上游作者的证书由原作者持有且
  明确拒绝提供。所以**从上游 1.7.x 直接覆盖安装会因签名不同失败**——正解是：先用「数据与备份」
  导出加密包（建议放到 SD 卡上，卸载不丢），卸载旧包，装 1.8.0，再导入。
  本版内部（1.8.0 与其后的测试包）同键，可直接覆盖。
- `versionCode = 15`（1.7.3 是 14）。
- 本版功能与修复的大部分来自社区接管后的两轮工作；第三方组件的许可与署名以仓库根 `NOTICE.md`
  为准，装在手机上也能在「关于 → 开源许可」里读到同一份（构建时逐字节复制）。

## [1.7.3] - 2026-10-26

### Changed

- **社区版接手** — 上游 [suan-11/mea-pet-public](https://github.com/suan-11/mea-pet-public) 已正式停止维护，本项目由社区接手作为社区版持续维护，以 `main` 为发布线。本版功能代码与 1.7.2 一致，仅版本号、项目定位与发布归属变更。
## [1.8.0-llz] - 2026-11-15（llz121517 并行版）

> 本节是 llz121517 上游并行版的原样发布说明：该线未在本仓库单独出包，其变更已随合并进入本仓库
> （取舍见各条目；版本号并轨与 APK 体积等数字以本仓库出包时实测为准）。以下条目按其原文保留。

### Changed

- **语音合成迁移到 sherpa-onnx** — 自写的 VITS 推理与 G2P 链路整体换为 sherpa-onnx，中日英混排由同一个模型完成，不再按语言切引擎；数字 / 日期 / 电话号码按规则归一化朗读。
- **英文句中的数字按英文数词朗读** — App 归一化层按上下文预转换：紧邻拉丁词的整数转英文基数词（`3`→three、`12`→twelve、`1000`→one thousand …），不再落入 sherpa 中文数字前端 `ruleFsts`（会读成 sān、shí èr）；中文与日文上下文保持原规则，`3.5`、`10:30`、电话号码等复合或超长数字不转换。日文句中的数字读法（`15 時`→じゅうごじ）仍是已知边界，排入 1.9.0。
- **语音模型包换新** — 新模型 6 个文件、约 84MB，与旧版 4 文件模型不兼容：升级后启动时会自动清理旧包并引导重新下载（网络受限可在设置页「从本地导入」）。
- **移除 onnxruntime-android 依赖** — 原生库改由 sherpa AAR 提供，不再有重复 so，仅保留 arm64-v8a / armeabi-v7a 两个 ABI。
- **Release 包剔除未使用的 sherpa C/C++ API 原生库** — sherpa AAR 带 `libsherpa-onnx-c-api.so` / `libsherpa-onnx-cxx-api.so`，但 App 使用的 Kotlin API 只加载 `libsherpa-onnx-jni.so`（jni 已静态链接 C/C++ API，且只有 cxx-api 依赖 c-api），两者在 App 内无任何加载路径；release 打包剔除后 v8a 单 ABI APK **33.7MB**、双 ABI **51.8MB**（1.7.2 为 61.6MB：其中剔除未使用 so 减约 7.3MB、触摸语音转 Opus 再减约 2.5MB）。
- **触摸语音改为 Opus** — 21 个触摸语音从 32kHz 单声道 WAV（2.7MB）转成 48kHz Opus 48kbps（共 225KB，减小 92%），听感无明显损失；assets 仍不压缩存储（`androidResources.noCompress` 显式声明），播放路径不变（`openFd` → MediaPlayer），重新编码用 `tools/encode-voice-assets.ps1`。
- **播放采样率跟随引擎输出** — 不再硬编码 22050Hz，换模型或换采样率不会变速、变调。
- **删除自写 G2P 与拼音资产** — 相关引擎与约 8.9 万行词表全部移除，APK 减小约 1.65MB。
- **破坏性操作统一为「立即执行 + 可撤销」** — 清除对话 / 清除全部记忆 / 恢复默认 System Prompt / 恢复默认壁纸四处原为弹窗确认、两段式点击或无提示直接删除，现统一改为点击即执行 + 底部倒计时撤销条（默认 5 秒，窗口内按快照回滚）；转屏切页不丢撤销机会，被新写入覆盖时窗口立即作废，壁纸到窗口到期才真正删文件。
- **软键盘改用应用自己的 inset 避让** — 窗口不再随键盘 resize / pan（此前主页视口会整体上移），改为按 IME inset 让页面自行收窄：输入栏、消息列表与底部提示条（含撤销条）始终在键盘上方；提示条另补了左右留边与远离屏幕底边、手势区的余量。
- **语音合成改为逐句流式播放** — 首句合成完即出声，后续句子边合成边写 AudioTrack，不再等整段合成完才播（桌面 4 句样本首块约 1.1s，整段合成需 3.8s）；打断 / 新消息到来时回调直接中止原生推理的剩余句子，不再白算完。
- **流式回调改用 Java 适配器 `TtsStreamCallback`** — sherpa JNI 按 `invoke([F)Ljava/lang/Integer;` 查找回调方法，Kotlin 2.x 的 indy lambda 脱糖后只有擦除版 `invoke(Object)`，直接传 lambda 会在真机 CheckJNI SIGABRT（`NoSuchMethodError`）。Java 适配器同时具备专用签名与擦除桥接，`TtsStreamCallbackTest` 反射守护该签名。
- **短片段（≤2 秒）播放前补齐 AudioTrack 缓冲** — 总帧数不足以填满缓冲的片段，AudioFlinger 不消费数据（`playState=PLAYING`、`underrun=0`，但播放头恒 0、marker 永不到）。写线程改为先写入首批数据再 `play()`，并在结束标记前用静音补齐到缓冲容量（marker 仍打在真实音频末尾，补齐静音不可闻），0.6~1.5 秒的短句与试听正常出声。
- **设置同步读取不再阻塞主线程** — `SettingsManager` 的同步 getter 在内存快照尚未预热时，原先会 `runBlocking` 读盘兜底；改为返回空快照、各项落到默认值，首帧真实值由对应 Flow 就绪后自动修正，全程零主线程磁盘阻塞。判定型读取（是否首次启动）不靠默认值猜，改由 `awaitLoaded()` 等预热完成再读。
- **记忆库写放大收敛** — 模型一轮声明的多条记忆操作原先逐条落盘（每条全量重写整库）；现收集后经 `applyChanges` 一次落盘。
- **记忆检索读写分离** — `getRelevant` 改为纯查询（不再每次命中就整库落盘），访问计数由调用方在注入后经 `markAccessed` 单独记账，一次落盘。
- **会话落盘 writer 只写「最近记录的快照」** — 合并写队列原先带着入队那一刻的快照去写：从取到旧快照到真正拿到锁之间若有更新的同步写入，旧快照会把磁盘倒退回去。现在写入时在锁内取最新记录的快照，队列与补写之间不再互相覆盖。
- **进后台补写移出主线程** — `onStop` 的 `flush()` 原先用 `runBlocking` 在主线程等写盘；改为在应用级 IO 作用域执行，主线程不再阻塞，确定性补写保留。
- **窗口背景跟随主题** — Compose 侧主题解析后同步窗口背景色（此前只在 `onCreate` 设一次），切换主题或 Activity 重建、GL 画面短暂不可见时不再露出旧主题底色。
- **LaTeX 字体表解析移出首帧** — `MarkdownText` 原先在首次组合时同步触发 jlatexmath 的 `TeXFormula` 类初始化（解析十来份字体/符号 XML，真机 debug 包实测 1s+），直接把首帧卡住；改为组合期只做毫秒级的 assets 加载器挂载，重量级预热由 `MainActivity` 投递到后台线程（`warmUpLatex`）。真机冷启动首帧 4.1s → 2.2s。
- **更新检查的 JSON 解析移出主线程** — `UpdateChecker.check()` 里的 `parseRelease` 改到 `Dispatchers.Default`，启动时静默检测不再占用主线程。
- **助手气泡去掉左侧圆形 M 头像** — 该头像只是装饰，去掉后助手消息与用户消息左右对称，气泡左缘统一对齐 12dp 边距。

### Fixed

- **进后台可能丢失最新会话历史** — 会话落盘是 conflate 合并写队列，进程被系统回收时排队快照可能来不及写盘；`onStop` 时补写一次（IO 线程，不阻塞主线程），确保最新对话不丢。
- **老用户被误判为首次启动** — 快照预热完成前同步 getter 落到默认值，而 `isFirstLaunch()` 默认 `true`：老用户会被当首启，写入 `first_launch=false` 并重弹隐私 / 更新窗，且状态已写坏无法自愈。新增 `SettingsManager.awaitLoaded()`，启动期的判定型读取先等预热完成（不回退到主线程阻塞读盘）。
- **任务根外启动崩溃** — `MainActivity.onCreate` 的 `isTaskRoot` 防护在退出路径上未调用 `super.onCreate()`，系统抛 `SuperNotCalledException` 直接崩溃；改为先走 `super.onCreate()` 再判断退出。
- **悬浮窗冷启动可能用默认主题配色** — 悬浮窗配色读设置内存快照，进程为悬浮窗冷启动时快照可能尚未预热，而这些窗口长期存活、不会自愈；建窗前先等预热完成。
- **Live2D 纹理预热失效** — `Live2dPal` 用「目录名是否以 `/` 结尾」判断目录，MIUI 等 ROM 的 `assets.list()` 不给尾斜杠，于是把纹理目录当文件 `open()` 抛 `FileNotFoundException`：子目录里的贴图/动作全部没预热，GL 线程只能现场读 assets（真机实测模型加载多花约 2s）。改为「能否列出子项」判定目录，并抽出 `collectAssetFiles` 加单测覆盖两种 ROM 行为。
- **悬浮窗透明度改为整幅合成** — 原先在 Cubism 每个 drawable 上逐层乘 alpha，同一像素有多层半透明叠加的部位（嘴部内腔、腮红、阴影等）alpha 会累积（两层各 a 叠出 `1-(1-a)²`），调低透明度时这些地方比其它部位更实；改为模型先按不透明画进离屏 FBO、再对整张结果乘一次 alpha 合成（离屏不可用时回退逐层乘 alpha），整只模型透明度均匀。全不透明时不分配离屏目标，零额外开销。

### Notes

- **中文声调准确度为模型语料上限** — 该模型以日语语料微调，少数多音字声调仍不完美；听感与旧版一致，已确认接受，不作为本版回归项。
- **历史 SIGILL 坑已包含修复** — 1.7.1 记录的 ORT 1.23.2 KleidiAI SME 崩溃（[onnxruntime#26921](https://github.com/microsoft/onnxruntime/issues/26921)）在 sherpa 内嵌的 1.28.2 中已含修复。
- **设置页 Debug 构建新增「试听文本」入口** — 任意文本直接合成，便于真机验证数字 / 日期 / 日语 / 中英混排；release 构建不显示该入口。
- 版本号升至 1.8.0（versionCode 14）；applicationId 与签名不变，可覆盖安装，但**升级后必须重新准备语音模型**（见上）。
- **流式播放的句间停顿** — 真机合成速度约为实时的 1.1 倍（RTF≈1.1），句子之间可能有轻微停顿，属流式播放的预期代价；多句并行未启用。
- **构建配置精简** — R8 增加 `-allowaccessmodification`（配合 optimize 规则做跨包类合并/内联）；移除 1.8.0 已无对应资产的旧 G2P 压缩豁免（`aaptOptions.noCompress` 的 `bin/dic/txt`），debug APK 同步从 80.9MB 降到 73.2MB。
- 真机验收记录（已通过、已归档）见 [`docs/archive/checklists/2026-11-15-tts-device-test-1.8.0.md`](docs/archive/checklists/2026-11-15-tts-device-test-1.8.0.md)。

### Documentation

- **文档整理** — `docs/` 新增总索引 [`docs/README.md`](docs/README.md)（文档地图、权威性说明、维护规则）；修正失效链接与过期说明（`TODO.md` 移除 1.8.0 已作废项并补「发布收尾」、TTS 迁移报告与真机清单状态对齐、客户端模块 README 路径纠正）；1.8.0 的实施计划归档到 [`docs/archive/plans/`](docs/archive/plans/)；**删除过时文档**：2026-08/09 的 48 项代码审查报告、逐条判定表、旧批次清单（描述 1.7.2 之前的代码，结论已并入 `TODO.md`）。
- **`NOTICE.md` 补 TTS 第三方组件** — sherpa-onnx / ONNX Runtime，以及模型与 G2P 数据（JMdict、open_jtalk 词典、CMUdict、pypinyin、ruleFsts）和随 APK 分发的派生产物。

---

## [1.7.2] - 2026-09-11

### Fixed

- **悬浮窗输入框长期霸占焦点：其他应用拉不起键盘、返回键被吞** — 该窗口是全项目唯一不带 `FLAG_NOT_FOCUSABLE` 的，长期占据 display 的焦点窗口（`FLAG_NOT_TOUCH_MODAL` 只放行窗外触摸，**不影响焦点归属**），下层应用的 `showSoftInput` 因「请求者不是当前焦点窗口」被静默拒绝，返回键也派发给无人处理的悬浮窗而丢失。现改为默认不带焦点，仅在用户要输入时动态取得、注意力移开立即归还。
- **发送后回复到达时抢焦点** — `setSending(false)` 原先只要窗口可见就再次请求焦点并弹键盘，用户发完消息切走后，回复到达会把键盘弹到别的应用上面。现改为发送即归还焦点，回复到达不再自动弹键盘（要继续输入点一下输入框）。
- **清空对话不再误关更新提示与记忆弹窗** — `clearConversation` 原以整体重建状态实现，会误关正在展示的弹窗；改为只重置对话相关字段。
- **会话持久化不再静默丢数据** — 落盘 collector 由外部作用域驱动，作用域取消后提交会无人消费而丢失；现保留任务引用、写入前检测存活，已取消时记日志告警。
- **消息裁剪不再打乱顺序** — 滑动窗口超限原先整体重排、把 system 消息挪到最前；改为从头部就地裁剪，保留原始交错顺序。
- **字体缩放后公式字号错乱** — Markdown 渲染缓存键漏了参与构造的字号参数，缩放后命中旧实例；补全缓存键消除。
- **吞掉的取消异常** — 模型 id 解析用裸 `catch(Exception)` 吞掉取消异常，与项目约定不符；改为取消时重抛，普通异常记日志。
- **系统气泡「挤旧」反而延长寿命** — 原按剩余时长扣减并重新倒计时，等于重置已流逝的时间；改为按绝对到期时刻运算，扣减只会让到期提前。
- **API 网关错误详情不可见** — 接口报错只显示状态码文案、日志无原始响应体，难以定位；现解析网关 `error.message` 拼入提示，响应体写入日志。
- **主界面偶发永久黑屏** — 返回主界面等悬浮窗停止的轮询无超时上限，异常路径永不恢复；改为订阅状态流并加 2 秒超时，超时照常恢复渲染。
- **日志导出无超时** — `logcat` 子进程挂起时导出无限阻塞；加超时与强制销毁兜底。
- **TTS 合成护栏失效** — 原帧数上限在 200 字截断下永远触发不到；改为按注意力矩阵内存封顶，正常语音不受影响。
- **发送失败残留「幽灵消息」、重试重复/错发/崩溃** — 失败消息原先从不回滚，会污染上下文；且 UI 与历史各建一条 id，会话恢复时同一句话并列成两条，重试还可能重发旧消息、撞重复 key 崩溃。现失败即回滚、发送与入史共用同一 id、合并按时间戳取新；重试目标由界面按 id 指定、分界丢失不再误删回复，列表消费点加重复 id 兜底。
- **宽表格被挤到逐字换行** — 气泡宽度固定 280dp、表格按列均分且无横滚；现放宽气泡宽度、按表格块分段，超宽表格单独横向滚动。

### Documentation

- **修正消息管理类的自相矛盾注释** — 类注释自称「不关心消息角色」，实现却处处按角色裁剪/重组/查询；改为如实说明。

### Performance

- **Markdown 解析结果缓存** — 仅颜色/透明度变化时不再重复解析 Markdown。
- **重试过滤降为线性** — 定位分界后单趟过滤，替代逐条 `indexOf`。

### Changed

- **助手 Markdown 表格观感增强** — 表格与正文不再难分：表头行加浅底色、数据行极淡斑马，单元格留 3dp 内边距（文字不再贴格线）。宽表格改在气泡内左右固定留白的可视窗内横向滚动，首/末列与气泡内缘始终保留可见空隙，不再像被气泡边缘截断；表下方新增主题色胶囊缩略条，长度与位置跟随横向进度，并在表格拖过头（overscroll）时随形变同步拉长、松手弹回。

### Notes

- 本版为质量加固版，无新功能。修复来自 48 项代码审查的复核跟进与多条真机反馈（宽表格排版、重试重复）。
- 随修复补充失败回滚、宽表格切段、气泡寿命等回归单测，全部通过。
- 悬浮窗输入条的「能弹键盘」（须可聚焦）与「不挡着别人」（不能占焦点）在窗口层面互斥，故把可聚焦改为按用户意图切换：flag 组合抽成纯逻辑 `OverlayInputFocus` 并加单测，窗口类只负责落到 `updateViewLayout`；取得/归还均有 D 级日志，真机复现时可看出是哪条归还信号没到。
- 版本号升至 1.7.2（versionCode 13）；无破坏性变更，可覆盖安装。

---

## [1.7.1] - 2026-08-31

### Added

- **Temperature 参数说明气泡** — 「提供商」子页 Temperature 滑杆标签旁新增问号图标，点击弹出 RichTooltip：讲解参数作用、桌宠场景建议取值（闲聊 0.8~1.2、严格听指令降到 0.3 以下），及「设为 0 不保证输出一致 / 部分提供商上限 1.0 / 推理模型忽略此参数」三条注意事项；气泡带「知道了」按钮，返回键先关气泡再翻页。新增通用组件 `ParamLabelWithHelp`（`SettingsCommon.kt`，参数标签 + 说明气泡），其余参数滑杆可直接复用；新图标 `ic_help_outline`（MDI help-circle-outline，Apache 2.0，516 字节），经 `tools/svg2vd.py` 生成，清单同步至 `tools/icons.txt`。
- **友盟统计 SDK 构建门控** — `umeng.enabled=false`（local.properties，或命令行 `-Pumeng.enabled=false`）时 SDK 不打包进 APK（依赖退化为 compileOnly，仅保留编译期符号）；统计接入代码（预初始化/正式初始化）、首启隐私弹窗与关于页授权管理经 `BuildConfig.UMENG_ENABLED` 全部失效，关于页统计数据采集卡片显示「该构建未包含统计 SDK，不会采集任何数据」，隐私政策正文同步适配为无 SDK 文案。默认 `true`，行为与既往构建一致。

### Changed

- **API 地址不再自动补 `/v1`** — 移除 baseUrl 末尾自动拼接 `/v1` 的规范化逻辑，用户填写的地址（含版本路径）原样保留后拼请求路径（如智谱清言 `https://open.bigmodel.cn/api/paas/v4`）；为版本号继续演进的端点留余地。
- **ONNX Runtime 升 1.24.3 且原生库随 APK 打包** — 1.23.2 在部分骁龙 Soc 上 CPU provider 的 KleidiAI SME MatMul 路径触发 SIGILL 崩溃（[onnxruntime#26921](https://github.com/microsoft/onnxruntime/issues/26921)），升 1.24.3 修复。`libonnxruntime.so` 由「运行时按需下载」改为随 APK 打包（`abiFilters` 仅保留 arm64-v8a / armeabi-v7a，APK 增大约 44MB）；4 个 ONNX 模型仍按需下载 / 本地 zip 导入，TTS 资源包不再携带 so（导入旧资源包时多余 so 自动跳过）。老版本下载到 `filesDir/tts_model/lib/` 的残留原生库启动后异步清理。
- **隐私政策修订至 1.2（2026-08-31 更新）** — 按构建是否包含统计 SDK 拆分为**两版独立全文**（含 SDK 版说明友盟采集范围、授权管理与数据安全；无 SDK 版声明不采集任何数据），两份政策在同一文件分开维护、共享同一套版本号/日期；修正预初始化描述（该阶段仅完成 SDK 初始化准备，不采集、不上报数据，正式采集仅在用户同意后进行）。版本号与生效/更新日期由 `local.properties` 改为**代码硬编码**（`PrivacyPolicyContent.kt` 的 `PRIVACY_POLICY_*` 常量）——修订政策必改代码文案，版本号随代码一并提交，避免配置漏改导致老用户不重新确认。
- **关于页应用简介副标题更换** — 由「借助 Claude Code CLI，由 DeepSeek V4 Flash 强力赋能辅助开发」改为「Say my name when a tree susurrates / Once and again telling a story lost in time」。

### Fixed
- **[#15](https://github.com/llz121517/mea-pet-mobile/issues/15)** TTS 功能在部分骁龙 Soc 上触发 SIGILL 崩溃的问题
- **TTS 偶发无声（段调度竞态）** — `TtsAudioPlayer` 的 `play`/`stop` 原非原子：两个 speak 并发（主界面 + 悬浮窗、或连发消息）时，新段的 `stopInternal` 会把正在写入的旧段 track `pause/flush` 造成短写（剩余音频被丢弃）；代际交错时 `obtainTrack` 的兜底 release 还可能误杀他段新 track；旧消息的合成协程也会因 `cancel()` 挡不住 ONNX native 推理而在完成后盖过新消息（最新回复无声）。现以 `playLock` 把"停旧段 → 取新号 → 启新线程"串行化；`TtsManager` 增加 speak 序号校验，过期协程在合成完成后自行丢弃本段。
- **短写导致的状态卡死与不可观测** — `AudioTrack.write()` 返回值此前被忽略：阻塞写被并发 `pause/flush` 提前解除时会短写返回，剩余样本被丢弃、末尾 marker 永不到达 → `isPlaying` 卡 true。现按全写/短写/错误码三分支记录日志，短写与错误码路径立即复位播放状态；短写事件自此在日志中直接可见（W 级「短写！」），无声问题不再与正常播放不可区分。
- **native 崩溃日志导出 protobuf 字节损坏** — `LogExporter` 原用字符流写出 tombstone protobuf，≥0x80 的字节被替换为 U+FFFD，导出日志解出的 pid/tid 全是垃圾值。改为二进制流直写，并新增 `tools/decode_tombstone.py` 解码工具与 `LogExporterTest` 回归单测（检测 U+FFFD 损坏特征）。
- **语音设置界面显示修正** — 移除未使用的 viewModel 导入；修正语音模型就绪状态描述文案；模型下载大小信息由 92MB 更新为 72MB（原生库已随 APK 打包，不再计入下载）。

### Notes

- Temperature 参数说明气泡来自社区贡献者 [@furina315](https://github.com/furina315)（PR #16）。

---

## [1.7.0] - 2026-08-29

### Added

- **助手消息 Markdown 渲染** — 接入 Markwon 4.6.2（core / ext-latex / ext-strikethrough / ext-tables / linkify / inline-parser），助手气泡支持代码块、表格、删除线、自动链接；用户气泡与系统提示保持纯文本。
- **LaTeX 公式渲染** — 基于 jlatexmath，注册 `MarkwonInlineParserPlugin` 并开启行内公式；将 `\[...\]`、`\(...\)`、含数学符号的 `$...$` 统一归一化为 `$$...$$`，首次渲染前显式 init 并预热符号表。
- **聊天气泡文字选择复制** — 用户气泡用 `SelectionContainer`、助手气泡 `TextView setTextIsSelectable(true)` 并保留 `LinkMovementMethod`；长按弹出系统复制 / 全选菜单，选择与链接点击并存。不改动根布局触摸透传，Live2D 点击互动不受影响。
- **流式输出自动补全未闭合代码围栏** — 流式渲染时临时补齐代码块围栏，避免半截代码块渲染错乱。
- **设置界面二级导航** — 设置页重构为「入口列表 + 提供商 / 对话 / 外观 / 语音 / 关于」五个子页，每个入口显示当前状态摘要（模型名、主题、发声开关、版本号），层级更清晰。
- **ErrorBubble 错误卡片** — 对话流末尾的错误卡片取代原错误 Snackbar：`errorContainer` 底色、右上角关闭、右下角重试，跟随气泡透明度设置。错误为瞬态 UI 状态，不进 `ChatMessage` 也不写会话历史。
- **应用信息并入关于页** — 新增 `AppInfoSection`；「更新」子页新增手动「检查更新」（按钮、进度、结果文案与发布页链接），启动静默检测仍保留。
- **MDI 矢量图标** — Material Design Icons（Apache 2.0）批量转为 `VectorDrawable`，附 `tools/svg2vd.py`（Iconify → VectorDrawable）与 `tools/contrast_check.py`（校验 12 套预设 WCAG 对比度）两个工具脚本；关于页附署名。
- **隐私政策版本号机制** — 新增 `app.privacyVersion` / `app.privacyEffectiveDate` / `app.privacyUpdateDate` 配置（`local.properties` → `BuildConfig` → `AppInfo`），用户已看过的隐私政策版本号（字符串，如 1.1）记录于 DataStore（`privacy_version_shown`）。启动时若记录值不等于当前版本号则重新弹出隐私政策，副标题提示「隐私政策更新」，确保政策更新后老用户重新确认；版本号、生效时间与修订时间展示于隐私政策头部。
- **启动时「是否启用检查更新」弹窗** — 首次启动时弹出 `AutoUpdateOptInDialog`（复用 `first_launch` 标记，仅首次启动一次，与隐私版本号解耦，政策更新不再重复询问），用户选择「开启 / 不开启」启动自动检查更新，结果写入 `enable_auto_update_check`；不开启时仍可在「关于」页手动检测。

### Changed

- **浅色模式配色对比度修复（12 套预设全部达标 WCAG）** — 原 `lightScheme` 用 `primary = seed` 搭 `onPrimary = seed.darken(0.6f)`，用户气泡对比度仅 1.89~3.90:1，全部低于 WCAG 正文 4.5:1（单色预设几乎不可读）。改为 `primary/secondary/tertiary` 先 `darken(0.35f)` 再配 `lighten(0.95f)` 的近白前景，12 套全部达标（5.51~12.19:1）。仅改浅色方案，深色方案数值不变。
- **设置代码结构拆分** — `SettingsScreen.kt` 由 1494 行单文件拆为 `ui/screen/settings/` 下八个文件；`SettingsGroup` 改为 `SettingsCard`（组标题可选）；`Page` 枚举由 `CHAT/SETTINGS/PRIVACY` 简化为 `CHAT/SETTINGS`，隐私政策页由顶层下移为设置子页（从政策页返回回到「关于」而非设置根页）。
- **输入栏改用 `BasicTextField`** — 去掉 M3 `TextField` 装饰盒按状态分档的容器色，避免半透明容器上露底。
- **清理死代码** — 移除 `AboutDialog`（162 行）、`PrivacyPolicyScreen.kt`、`ChatEvent.CheckForUpdate` 等、`ChatUiState` 的 about 字段、`LIVE2D_MODEL_SOURCE_URL` 及主界面「更多」菜单的「关于」项；`ChatScreen.kt` 由 646 行降至 474 行。
- **关于页外部链接间距微调** — 「Live2D 模型来源 / GitHub 仓库 / 交流 QQ 群」三条链接的间距由 2dp 调为 3dp，视觉更舒展，点击不易误触。
- **全局图标统一为 Material Design Icons** — 主页顶部菜单（设置 / 清除对话 / 查看记忆 / 悬浮窗 / 喇叭）、悬浮窗菜单（关闭 / 唤起输入 / 锁定 / 透明度）与两侧输入栏的发送、关闭、拖动抓手，全部由 `material-icons`、手画矢量或字符（✕ / ≡ / 系统 `ic_menu_send`）统一替换为 MDI 矢量图标（`tools/svg2vd.py` 生成），线条风格与设置页一致并随主题染色。
- **悬浮窗发送按钮与主页对齐** — 尺寸 / 圆形主色底 / 空输入置灰禁用态与主页 `ChatInputBar` 一致；配色经 `OverlayPalette` 复刻主界面 `Color.kt` 派生规则，修正原先 `primary`/`onPrimary` 与主界面不一致的偏差。
- **触摸气泡色相修正** — 主题 `tertiary` 原由 `hueShift()`（交换 G/B 通道）派生，会把紫甩成绿、蓝甩成黄绿，触摸人物的小气泡底色与主题色相错位；改为 seed 的更去饱和变体（`desaturate(0.6f)`），保留同色相仅更柔和，浅色 / 深色同改。`tools/contrast_check.py` 同步更新并验证 12 套预设全部达标。
- **预设方案补齐 surfaceContainer 系列** — 原先只设了 `background/surface/surfaceVariant`，M3 弹窗 / 菜单容器默认取的 `surfaceContainerHigh` 等未配置，回退成 `lightColorScheme()` 的默认紫调。现由各自的 `tintedBg` 逐档派生（浅色逐档压暗、深色逐档抬亮），弹窗与菜单底色跟随当前预设。
- **触摸气泡底色加深** — `tertiaryContainer` 浅色 `lighten(0.82→0.77f)`、深色 `darken(0.6→0.55f)`，触摸提示条更醒目，对比度仍全部达标。
- **隐私弹窗触发条件改为版本号驱动** — 由「是否已做出选择」改为：首次启动（`first_launch`）必弹；非首次则「已记录版本号 ≠ 当前构建版本号」时弹，与是否同意无关；`PrivacyConsentManager` 移除 `hasUserChosen` / `KEY_USER_CHOSEN`。弹窗判定移入 `LaunchedEffect` 异步执行，避免首帧同步读 DataStore 拖慢启动。

### Fixed

- **输入栏底部亮带（浅色模式）** — Compose 把投影与填充放在同一 `RenderNode`，填充 0.85 透明度时投影渗入内部压暗大部分区域，未被覆盖的一条反而是唯一正确的颜色；将 `shadowElevation` 从 16dp 改为 0dp 解决。

### Notes

- 本版本功能主要来自社区贡献者 [@furina315](https://github.com/furina315)（PR #11、PR #12）。
- 相对 1.6.0 无破坏性变更，applicationId 不变，可覆盖安装。
- 新增渲染依赖 Markwon 4.6.2（core / ext-latex / ext-strikethrough / ext-tables / linkify / inline-parser）。
- 新增 Material Design Icons 矢量图标（Apache 2.0），来源与署名见关于页。

---

## 更早版本历史

[1.6.0] 及更早的发布记录已归档到 [`docs/archive/changelog/CHANGELOG-1.6-and-earlier.md`](docs/archive/changelog/CHANGELOG-1.6-and-earlier.md)。
