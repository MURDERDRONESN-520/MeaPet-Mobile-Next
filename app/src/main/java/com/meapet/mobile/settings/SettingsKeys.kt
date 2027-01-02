/*
 * Copyright (c) 2026 llz121517
 * Copyright (c) 2026 FlexiAtom
 * Copyright (c) 2026 白喵喵喵喵
 *
 * SPDX-License-Identifier: MIT
 *
 * Permission is hereby granted, free of charge, to any person obtaining a copy
 * of this software and associated documentation files (the "Software"), to deal
 * in the Software without restriction, including without limitation the rights
 * to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
 * copies of the Software, and to permit persons to whom the Software is
 * furnished to do so, subject to the following conditions:
 *
 * The above copyright notice and this permission notice shall be included in all
 * copies or substantial portions of the Software.
 *
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
 * IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
 * FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
 * AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
 * LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
 * OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
 * SOFTWARE.
*/

package com.meapet.mobile.settings

/**
 * DataStore 键名常量。
 *
 * 集中管理所有 Preference Key，避免各模块硬编码字符串。
 */
object SettingsKeys {
    const val API_KEY = "api_key"
    const val API_URL = "api_url"
    const val MODEL = "model"
    /** 当前选择镜像的第四键：协议（multi-provider 中间层，声明驱动适配用）。 */
    const val PROTOCOL = "protocol"
    /** 当前选择镜像的第五键：思考档位 wire 发送值（空串=不发送/默认不思考）。 */
    const val REASONING_EFFORT = "reasoning_effort"
    /** 多 provider 配置 JSON（非 key 部分）；key 走 provider_key_<id> 派生键。 */
    const val PROVIDERS_JSON = "providers_json"
    /** 老单份配置已迁移到多 provider 的标记。 */
    const val PROVIDER_MIGRATION_DONE = "provider_migration_done"
    // ── MCP（远程工具服务器）────────────────────────────
    /**
     * 用户配置的 MCP 服务器列表 JSON（`McpServerConfig[]`）。
     * **token 不放这里**：它单独存 [MCP_TOKEN_PREFIX] 派生键，按凭证类别走备份，
     * 设置包因此可以放心导出/分享。
     */
    const val MCP_SERVERS = "mcp_servers"
    /** 每台服务器 token 的派生键前缀；`mcp_token_<serverId>`，归凭证类别。 */
    const val MCP_TOKEN_PREFIX = "mcp_token_"

    /** 某台 MCP 服务器的 token 键名（动态派生键，不在固定白名单里）。 */
    fun mcpTokenKeyOf(serverId: String): String = MCP_TOKEN_PREFIX + serverId

    const val TEMPERATURE = "temperature"
    const val MAX_TOKENS = "max_tokens"

    /**
     * 联网搜索档位（人裁 2026-11-26 三档滑条，2026-12-14 加第四档 custom）：
     * off / deepseek / anysearch / custom，默认 off。
     * 一个控件说清全部——关联网、DeepSeek（复用主 key、需主模型是 DeepSeek、会花钱）、
     * AnySearch（匿名免 key）、自定义（自己的 OpenAI / Anthropic 兼容搜索服务）。
     */
    const val WEB_SEARCH_PROVIDER = "web_search_provider"
    /** AnySearch 可选 key（高级项；留空即匿名）。 */
    const val WEB_SEARCH_ANYSEARCH_KEY = "web_search_anysearch_key"
    /** 自定义联网服务协议：openai / anthropic（默认 openai）。 */
    const val WEB_SEARCH_CUSTOM_PROTOCOL = "web_search_custom_protocol"
    /** 自定义联网服务基础地址（必填；协议路径由 provider 拼接）。 */
    const val WEB_SEARCH_CUSTOM_ENDPOINT = "web_search_custom_endpoint"
    /** 自定义联网服务 Key（凭证；本地兼容网关可留空）。 */
    const val WEB_SEARCH_CUSTOM_KEY = "web_search_custom_key"

    /**
     * 模型的上下文窗口大小（token）。上下文预算由它算（见 `ContextBudget`），
     * 所以这一格填错的后果是"它记得多少"，不是"历史被删多少"——分层之后预算没有删历史的权力。
     */
    const val CONTEXT_WINDOW_TOKENS = "context_window_tokens"
    const val ENABLE_MEMORY = "enable_memory"
    const val MEMORY_MODE = "memory_mode"
    const val ENABLE_AUTO_SUMMARY = "enable_auto_summary"
    const val SUMMARY_INTERVAL = "summary_interval"

    /**
     * 知识库检索总开关（默认开）。与 `enable_memory` 同形对称：关掉等于每条消息都不跑检索，
     * 而不是删库——条目本身仍在，拨回来照旧参与。空库时检索天然空转，开着没有成本。
     */
    const val ENABLE_KNOWLEDGE = "enable_knowledge"

    /**
     * 知识库「云端寻找」回退的一次性知情确认（CloudSweepPath：端侧语义腿缺位时，
     * 拿检索词走用户配的 API 找一轮）。默认未确认；**它是知情，不是闸**——
     * 回退默认可用（voice 2026-11-16 裁「回退要真能用」），这格只记"人已经看过那句话"。
     * 人裁 2026-11-16 ⑫：「知情不是闸，因为都已经接受数据发给服务商了，再以此为由
     * 是在左右脑互搏，要加弹窗的话就在第一次使用时一起弹」——告知与
     * `KNOWLEDGE_GEN_ACKED` 是同一条注册闸（unified-ack-gates：AckGate.DIARY），确认时两格同写。
     * **不入 G4 白名单**（封版 26 键不动）。
     */
    const val KNOWLEDGE_CLOUD_SWEEP_ACKED = "knowledge_cloud_sweep_acked"

    /**
     * 日记生成（diary④）的告知是否已处理过：**素材会出端**——当天的聊天历史、记忆条目、
     * 识屏读到的屏幕文本会作为素材发给用户所配 API，生成一篇日记正文。默认未处理；
     * 告知与 `KNOWLEDGE_CLOUD_SWEEP_ACKED` 是同一条注册闸
     * （unified-ack-gates：AckGate.DIARY，统一知情页展示，确认时两格同写）。
     * **不入 G4 白名单**（封版 26 键不动）：同意不出端、不随备份包走，换机重新告知。
     */
    const val KNOWLEDGE_GEN_ACKED = "knowledge_gen_acked"

    /**
     * 日记生成功能是否启用（unified-ack-gates 人裁 2026-12-02「为日记加是否启用的布尔」）：
     * 默认开（旧默认档：告知过的人照常在日切补记）。关时生成器不发请求、
     * 「现在写日记」不动；这格与 `KNOWLEDGE_GEN_ACKED` 分工——那格记「看没看过告知」，
     * 这格是功能真值（设置页开关拨的就是它）。
     * **入白名单**：它是用户定过的偏好，换机不该回到出厂默认（与 enable_knowledge 同类）。
     */
    const val ENABLE_DIARY_GENERATION = "enable_diary_generation"

    // ── 每日开场白（daily-opening-story）──────────────
    /**
     * 每日开场白功能是否启用（出厂默认开，人裁 2026-12-03）：
     * 每天第一次启动时聚合注册式多源素材（今天的待办 / 昨天的日记 / 订阅资讯 / 日期时间）
     * 调 API 生成一段剧情。关时生成器不发请求、当天不弹。
     * **入白名单**：用户定过的偏好，换机不该回出厂默认（与 enable_diary_generation 同类）。
     */
    const val ENABLE_DAILY_OPENING = "enable_daily_opening"

    /**
     * 开场白出端告知是否已处理过（注册闸 AckGate.DAILY_OPENING 的 notified 格）：
     * 素材含当天待办、昨天日记与订阅标题摘要，会作为生成素材发往用户所配 API。
     * **不入白名单**——与既有 `*_ACKED` 同口径：同意不随备份包走，换机重新告知。
     */
    const val DAILY_OPENING_ACKED = "daily_opening_acked"

    /**
     * 开场白的 RSS 订阅源列表（**换行分隔**单个 String；**默认为空** = 不预设任何订阅源，用户自填）。
     * 用换行而非逗号：URL 的 query 里合法地可能出现逗号，逗号分隔会把一条 URL 切成两条坏源。
     * 入白名单：用户自己订的源是偏好，换机该跟着走。
     */
    const val DAILY_OPENING_RSS_URLS = "daily_opening_rss_urls"

    /**
     * 开场白最近一次发起生成的日期（ISO `LocalDate`）：「每天只跑一次」的真值源。
     * **发起前**写入（失败/崩溃都不当天重跑，不双花 API）。
     * 不入白名单：它是运行进度，不是偏好（与 EXCHANGE_COUNT 同类）。
     */
    const val OPENING_LAST_DATE = "opening_last_date"

    /**
     * 开场白兜底选句的持久化（当日锁定 + 冷却 + onceOnly，见 FallbackPickStore.PickStateCodec）：
     * `pickedDate|lastLineId|lastRes|onceUsed|cooldowns` 单 String。
     * 不入白名单：与 [OPENING_LAST_DATE] 同口径——应用态运行进度，换机不迁移。
     */
    const val OPENING_FALLBACK_PICK = "opening_fallback_pick"

    // ── 主动说点什么（self-initiative-system M2，talkNow 实例）──────
    /**
     * talkNow 实例开关（self-initiative I4 已裁 2026-12-27：出厂默认开 + AckGate 知情）。
     * 关时内核每拍 `skipped:disabled`、事件触发也不发。
     * **入白名单**：用户定过的偏好，换机不该回出厂默认（与 enable_daily_opening 同类）。
     */
    const val TALK_NOW_ENABLED = "talk_now_enabled"

    /**
     * talkNow 出端告知是否已处理过（注册闸 AckGate.TALK_NOW 的 notified 格）：
     * 素材含近期聊天、当天待办、昨天日记摘要与订阅资讯，会作为生成素材发往用户所配 API。
     * 与 `daily_opening_acked` 同口径随包走（严格口径 2026-12-07：同意态入包）。
     */
    const val TALK_NOW_ACKED = "talk_now_acked"

    /** 周期节拍基准（秒，x 档）。默认 1800（30min，I1 已裁）、可调；实际间隔 = x ± U(0,P)。 */
    const val TALK_NOW_INTERVAL_SEC = "talk_now_interval_sec"

    /** 周期节拍随机偏移上限（秒，P 档）。默认 300（±5min，识屏 150±5 同口径）、可调。 */
    const val TALK_NOW_JITTER_SEC = "talk_now_jitter_sec"

    /**
     * AppLaunch 事件叠用开关（I1 已裁「必须存在且可选」——常开时消息更多的场景真实存在）。
     * 开 = 每次 App 启动也触发一拍。开场白启用时让位开场白（AppLaunch = 开场白语义，
     * talkNow 是开场白关着时的补位——装配层裁决，见 TalkNowInstance）。
     * **入白名单**：用户定过的偏好。
     */
    const val TALK_NOW_ON_LAUNCH = "talk_now_on_launch"

    /** 日上限（I5 已裁 2026-12-27：默认 3、用户可调）。满额后当天每拍 `skipped:quota`。 */
    const val TALK_NOW_DAILY_CAP = "talk_now_daily_cap"

    /**
     * 距上次摘要已进行的对话轮数。
     *
     * 不是用户设置，只是借 DataStore 存一个跨进程存活的计数器——放内存里的话
     * 每次冷启动归零，默认 10 轮的间隔实际上永远走不满（见 MemoryManager）。
     */
    const val EXCHANGE_COUNT = "exchange_count"
    const val SYSTEM_PROMPT = "system_prompt"
    const val THEME_MODE = "theme_mode"  // "system" | "light" | "dark"
    const val ENABLE_DYNAMIC_COLOR = "enable_dynamic_color"
    const val COLOR_PRESET = "color_preset"  // "default" | "ocean" | "forest" | "sunset" | "rose" | "mono"

    /**
     * 应用语言（i18n L2，#159）。取值见 [APP_LANGUAGE_VALUES]：
     * "system" = 跟随系统。**33+ 上这一格不写**——真值持久化在系统 per-app locale
     * （LocaleManager，随 locales_config 清单）；<33 才以本格为真值源（attachBaseContext 兜底读）。
     */
    const val APP_LANGUAGE = "app_language"  // "system" | "zh-CN" | "en-US" | "ja-JP"

    /** [APP_LANGUAGE] 的合法取值集合。读写两侧都用它消毒，非法值回落 "system"。 */
    val APP_LANGUAGE_VALUES: Set<String> =
        setOf(Defaults.APP_LANGUAGE, "zh-CN", "en-US", "ja-JP")
    const val FIRST_LAUNCH = "first_launch"

    // ── 界面外观 ─────────────────────────────────────
    /** 主页聊天气泡透明度：0.2~1.0，1.0 为不透明。 */
    const val CHAT_BUBBLE_ALPHA = "chat_bubble_alpha"
    /**
     * 斜杠命令预览弹层的底色不透明度。装机实测 0.96 会让底下聊天文字透成残影压在读表上，
     * 默认给 1.0；要更透由人在外观页自己滑。
     */
    const val SLASH_PREVIEW_ALPHA = "slash_preview_alpha"

    // ── 更新 ────────────────────────────────────────
    /** 启动时自动检查更新（默认开启；关闭后仅在关于页手动检测）。 */
    const val ENABLE_AUTO_UPDATE_CHECK = "enable_auto_update_check"

    /**
     * 更新检查 opt-in 是否已答复（unified-ack-gates 注册制的 CHOICE 闸）。
     * 与 ENABLE_AUTO_UPDATE_CHECK 分工：那格是开关真值，这格是「用户看没看过告知」。
     * **判定用「键是否显式写过」而非默认值**：老首启流程（AutoUpdateOptInDialog 时代）
     * 必经一次 enable/disable 写入，所以老用户天然已答复、统一页零打扰；
     * 新装用户没写过 → pending → 统一页出现 CHOICE 闸，选择落那格开关真值。
     * 不入导出白名单（与开关本体不同类：告知进度不随备份包走，换机重新告知）。
     */
    const val UPDATE_CHECK_RESOLVED = "update_check_resolved"

    // ── 点击取诗（hitokoto）─────────────────────────
    /**
     * 单击悬浮桌宠时从 hitokoto 取一句诗（默认关闭，须在设置里显式开启；
     * 每一档可独立关是本案长期口径，不是首版妥协）。
     */
    const val ENABLE_CLICK_POETRY = "enable_click_poetry"
    /** 启用取诗那一刻的一次性隐私告知是否已确认（见 VoiceSettings 的弹窗）。 */
    const val CLICK_POETRY_PRIVACY_ACKED = "click_poetry_privacy_acked"

    // ── 点击取诗 · 检索线（Tavily 网页检索）──────────
    /**
     * 关键词检索线开关（默认关）。开启并确认告知后，点击取诗优先走检索线
     * （人工裁决 2026-10-18：检索线失败交还分区语音并报错，不静默换随机线）。
     */
    const val ENABLE_CLICK_POETRY_SEARCH = "enable_click_poetry_search"
    /** 检索线启用那一刻的一次性告知是否已确认——**关键词会作为检索词发往第三方**。 */
    const val CLICK_POETRY_SEARCH_PRIVACY_ACKED = "click_poetry_search_privacy_acked"
    /** 检索关键词表（逗号分隔，**默认为空**、用户自填；点击时不弹输入，承桌面 keywords[] 配置面形状）。 */
    const val CLICK_POETRY_SEARCH_KEYWORDS = "click_poetry_search_keywords"
    /**
     * 检索线独立概率（0–100，开发者选项）。人工裁决 2026-10-18：两线各掷各的签——
     * 共享一个概率会让检索线生效时把随机线挤成实际 0%。
     */
    const val CLICK_POETRY_SEARCH_PROBABILITY = "click_poetry_search_probability"

    // ── 开发者选项 ────────────────────────────────────
    /**
     * 开发者选项是否已解锁（关于页连点 5 下版本号启用）。
     * 解锁后设置根页出现「开发者选项」入口，内含实验性调节项。
     */
    const val DEVELOPER_MODE_ENABLED = "developer_mode_enabled"
    /** 单击悬浮桌宠时实际取诗的概率（0–100），仅在点击取诗开关开启时生效。 */
    const val CLICK_POETRY_PROBABILITY = "click_poetry_probability"
    /** 把命中框与分区 T 画在主界面上——所见即命中，用于核对"看得见却点不到"。 */
    const val SHOW_TAP_ZONES = "show_tap_zones"

    // ── 背景壁纸 ────────────────────────────────────
    /** 主界面背景壁纸文件绝对路径；空串 = 默认纯色背景。 */
    const val WALLPAPER_PATH = "wallpaper_path"
    /** 主界面背景壁纸模糊强度：0.0~1.0，0 = 不模糊。 */
    const val WALLPAPER_BLUR = "wallpaper_blur"
    /** 当前形象：空 = 内置；`live2d:<id>` = 用户导入的模型目录名。 */
    const val PET_FORM = "pet_form"

    /**
     * 桌宠名（UI 文案里的专名，人 2026-11-12 裁只做纯 UI 文案这一层）。
     * 供关于页标题/副标题与隐私政策开头的「梅尔桌宠」占位取值；空 = 回落默认「梅尔」。
     * 人设提示词（L4 人设文本）不读这格——那句用户本就能改系统提示词。
     */
    const val PET_NAME = "pet_name"
    /**
     * 助手头像（聊天列表那颗圆点）。**一格存两档**：空串 = 出厂 `M`；
     * 其它文本 = 用户自定义的那 1 个字素；`image:<绝对路径>` = 图片档。
     *
     * 为什么不拆成「档位 + 文本 + 路径」三键：图片路径是设备绑定值（与 `wallpaper_path` 同列，
     * 永不入导出清单），一旦拆键，备份里就只有档位和文本、恢复出来指着不存在的文件。
     * 合成一格后，文本档整值进包、图片档整值留在包外（图本体走 AVATAR 类别，导入时重落位并回写本格），
     * 导出键数也就仍按人点名的 25 走。
     */
    const val AVATAR = "avatar"
    /**
     * 是否显示助手头像。只切显示，不碰 [AVATAR] 里存的那一档——关掉再开，配置原样回来。
     * 设备本地显示偏好，不进备份包（`show_tap_zones` 先例）。
     */
    const val SHOW_AVATAR = "show_avatar"
    /** 导入时纹理单边上限；0 = 原画质（不降），见 PetFormStore.clampMaxEdge。默认 2048 是保守档。 */
    const val PET_TEXTURE_MAX_EDGE = "pet_texture_max_edge"
    /**
     * 形象摆位的全局偏移，单位是**屏幕宽/高的比例**（正=右/下），不是像素——
     * 换分辨率与换机之后同一个值仍成立。
     *
     * 三样都是**全局一份**（用户 2026-11-04 裁「缩放是全局的，没有内置一说」）。
     * 先前做过一版"缩放每套形象自己、存进它的 meta.json"，代价是内置形象没有目录也没有 meta，
     * 缩放无处落、按 ❎ 静默不保存；更要紧的是用户从来没把"这套形象该多大"当成按形象存的量。
     * 分区交点则早在裁 A 就收回成矩形中点，不是存储项。
     */
    const val PET_OFFSET_X = "pet_offset_x"
    const val PET_OFFSET_Y = "pet_offset_y"

    /** 形象摆位的全局缩放（倍数，正数）。与偏移同族：一个值服所有形象。 */
    const val PET_SCALE = "pet_scale"

    /**
     * 每形象基准校准偏移的派生键前缀（pet-hitbox-debt，人裁 2026-12-11：DataStore 派生键）。
     *
     * 完整键 = 前缀 + 选中值（[PET_FORM] 的原样：`live2d:<id>` / `png:<id>`）；内置没有
     * 选中值，用固定伪 id（[PET_CALIB_BUILTIN_ID]）。值仍是**屏幕宽/高的比例**（与
     * [PET_OFFSET_X]/[PET_OFFSET_Y] 同口径，换机后同一个值成立），UI 侧按百分数收。
     *
     * 它校准的是主界面基准矩形（命中/分区/可达带），不是全局摆位：contain 把图像
     * 水平居中、Live2D 纹理按构造居中，这两个"居中"对可替换立绘里的角色不一定成立
     * （不对称的透明边距），每形象各补一个平移。绘制侧与悬浮窗投影不吃它。
     * 备份按前缀收发（先例：凭证的 `PROVIDER_KEY_PREFIX`），不进 [BackupExportKeys.FLOAT]
     * 固定清单——哨兵键数不变。
     */
    const val PET_CALIB_KEY_PREFIX = "pet_calib_"

    /** 内置形象的固定伪 id（它没有 `<id>` 目录，派生键需要一个占位）。 */
    const val PET_CALIB_BUILTIN_ID = "builtin"

    /** 选中值 → 派生键名（内置/空值归一为伪 id）。 */
    fun petCalibXKeyOf(form: String): String =
        PET_CALIB_KEY_PREFIX + (if (form.isBlank()) PET_CALIB_BUILTIN_ID else form) + "_x"

    fun petCalibYKeyOf(form: String): String =
        PET_CALIB_KEY_PREFIX + (if (form.isBlank()) PET_CALIB_BUILTIN_ID else form) + "_y"

    /**
     * 主界面内嵌小组件的摆位表（JSON 列表，形状见 `widget.WidgetPlacement`）。
     * 默认 "[]" = 出厂无组件；读盘坏串回空表（消毒口径见 `widget.WidgetJson`）。
     */
    const val WIDGETS = "widgets"

    /**
     * 首日时间戳（epoch 毫秒；0 = 未落）。**只写一次、幂等**——
     * /clear 与导出恢复都不重置它（人 2026-11-08 裁「持久化首日，清空不重置」），
     * 语义是「从认识到现在」，不是「当前会话存在多久」。
     */
    const val FIRST_CHAT_DATE = "first_chat_date"

    /**
     * 地区（政区编码，modood pcas 六位/九位码；**空 = 未设置**）。
     *
     * 地点与天气两组件共用同一份地区真值（人 2026-11-08 裁）；地点组件显示
     * 路径末段（区县或街道名），天气组件按它构造 wttr.in 查询串。
     * 不进备份白名单（G4 封版）——与 widgets/first_chat_date 同档，换机不随包走。
     */
    const val REGION = "region"

    /**
     * 在途对局存档（JSON：{"type":"GOMOKU","state":<引擎快照>}；空 = 无局）。
     * 进程被杀/退出 App 后回来续战；不进备份白名单——对局是设备上的当下事。
     */
    const val GAME_STATE = "game_state"
    /**
     * 最近一次请求的上下文用量读数（JSON of ContextUsage，跨启动留存，横条下次打开立即显示）。
     * 运行态读数、换机无意义——**不进备份白名单**（与 GAME_STATE 同列）。
     */
    const val CONTEXT_USAGE = "context_usage"
    /** 小游戏 AI 难度档位：0=快(无额外延时) 1=中(250ms) 2=慢(600ms)。 */
    const val GAME_AI_PACE = "game_ai_pace"
    /** 五子棋棋风（BALANCED/AGGRESSIVE/DEFENSIVE），与提示词同页可改。 */
    const val GOMOKU_STYLE = "gomoku_style"
    /** 围棋路数档位（9/13/19），对局页顶栏可切换；非法值回落 9。 */
    const val GO_BOARD_SIZE = "go_board_size"
    /**
     * 好感度当前值 a（int，无上限、饱和封顶 Int.MAX_VALUE）。与每日增减 b（KnowledgeCard 列）
     * 靠 `a = a₀ + Σb` 守恒：改某天 b 时 a 同步 Δ。人裁 2026-11-26。
     */
    const val AFFECTION = "affection"

    /**
     * 更新检查的 releases API 完整地址。
     *
     * 2026-11-04 曾裁「用户自填、空=不检查」（因旧默认值误指上游作者仓库）；
     * 2026-12-01 人裁改为**预填本 fork 自己的 Gitee 仓库**——出厂即检查本站发布线，
     * 用户仍可在关于页清空（空=不检查）或改填别的 releases API。
     * 默认值见 [Defaults.UPDATE_CHECK_URL]，新仓地址实测 GET 返回 200（尚未发版时为 `[]`）。
     */
    const val UPDATE_CHECK_URL = "update_check_url"

    /**
     * 2026-12-01 至 2026-12-26 期间出厂预填的旧默认值（指旧仓 mea-pet-mobile-fork-fo-pr）。
     *
     * 只作一次性迁移的**识别值**（解析见 SettingsManager.resolveUpdateCheckUrl）：
     * 存储里恰好等于它的，是当年默认写进去的，搬家时一律换成新仓；用户自己填的别的地址
     * 不在此列、一律不动。缺席与空串（=不检查）也不动。
     */
    const val LEGACY_UPDATE_CHECK_URL = "https://gitee.com/api/v5/repos/flexiatom/mea-pet-mobile-fork-fo-pr/releases"

    // ── 数据与备份 ──────────────────────────────────
    /**
     * 「导出包里有什么、口令意味着什么」这份告知是否已确认过。
     * 只写 true、幂等——告知只在首次导出时弹一次（与点击取诗的告知同形）。
     */
    const val BACKUP_NOTICE_ACKED = "backup_notice_acked"

    /**
     * 内置文件选择器开关（built-in-file-picker，人裁 2026-12-07，**默认关闭**）。
     *
     * 为什么默认关：SAF 本身设计足够优秀，问题只在「它的选择器是厂商可替换组件」——vivo 用所谓
     * 「安全」文件选择器替掉它并改了语义，九处入口在那类机器上一起失效。所以不撤 SAF，
     * 只给一条不经厂商 UI 的替代路，且**要不要走由用户点名**：勾选才申请
     * `MANAGE_EXTERNAL_STORAGE`（Android 11+ 的「所有文件访问权限」，在系统设置页手动开）。
     * 未勾选时现有 SAF 路径一字不改。
     */
    const val BUILTIN_FILE_PICKER_ENABLED = "builtin_file_picker_enabled"

    /**
     * 上次打开时所在的应用版本号（versionCode）——**覆盖升级的判定锚**（覆盖升级＝版本
     * 升级后的首次开启）。启动时与当前值比较：小了就是刚升级，转换动手前先要求导出备份。
     * 不进导出白名单：它是设备自身的升级进度，不是要搬去别的设备的数据。
     */
    const val LAST_SEEN_VERSION_CODE = "last_seen_version_code"

    /**
     * 常驻加密总开关（封形 A：默认关）。磁盘形态看文件自描述，这个键只决定写侧；
     * 不入 G4 白名单（封版清单 20 键不动）。
     */
    const val AT_REST_ENCRYPTION_ENABLED = "at_rest_encryption_enabled"

    // ── TTS 语音 ─────────────────────────────────────
    const val TTS_MAIN_ENABLED = "tts_main_enabled"        // 主界面语音开关
    const val TTS_OVERLAY_ENABLED = "tts_overlay_enabled"  // 悬浮窗语音开关
    const val TTS_LENGTH_SCALE = "tts_length_scale"        // 语速：0.5~2.0，1.0 为原速
    const val TTS_DIARY_AUTO_READ = "tts_diary_auto_read"  // 打开日记详情自动朗读（默认关）
    const val TTS_SKIP_PARENTHESES = "tts_skip_parentheses"  // 朗读时跳过中英文小括号内容（默认关）

    // ── 识屏（screen recognition）─────────────────────
    /**
     * 识屏总开关——隐私面唯一入口。默认关：装机不读，用户亲手拨开才开始读。
     * 关闭时，即使无障碍服务在场、前台是白名单 App 也不产生任何读取。
     */
    const val SCREEN_RECOGNITION_ENABLED = "screen_recognition_enabled"
    /**
     * 识屏黑名单——用户手动排除的应用包名集合。
     * **绝对不看**：任何触发路径（含周期自动档）都不例外，是唯一一道读/不读闸。
     * 白名单只决定走哪条通道、不决定是否可读，故不进设置项、只在应用内部用于取特化。
     */
    const val SCREEN_RECOGNITION_BLACKLIST = "screen_recognition_blacklist"
    /**
     * 黑名单的「包名→显示名」缓存（JSON map 字符串）。**仅展示用**，不参与闸判定。
     * 排除某应用的当下顺手记下它的 label；撤销时删掉——只保留当前黑名单里的项。
     * 这样即使枚举应用列表失败（权限被撤 / ROM 限制），「已排除」一节仍能显示可读的名字。
     */
    const val SCREEN_RECOGNITION_BLACKLIST_LABELS = "screen_recognition_blacklist_labels"
    /** 周期自动档「主动看一眼」的触发间隔（秒，x 档）。默认 150、可调。 */
    const val SCREEN_RECOGNITION_INTERVAL_SEC = "screen_recognition_interval_sec"
    /**
     * 识屏无障碍「既往在场」旗标——启动 Shizuku 急救的消歧依据（voice 2026-11-14 修订）：
     * ABSENT 三态区分不了「用户从没开过」与「ROM 清了授权串」，单看系统串会让急救对核心
     * 痛点（掉授权）天然不出手。旗标语义=「本机曾确认过服务在场」：onServiceConnected /
     * Shizuku 急救成功时置位；onUnbind 时读系统串消歧——串里还在（掉绑）保旗标，
     * 串里没了（用户主动关）清旗标。旗标缺席的 ABSENT 绝不代写，边界不变。
     */
    const val SCREEN_A11Y_EVER_ENABLED = "screen_a11y_ever_enabled"
    /**
     * 悬浮窗**矩形**的长宽比（两格只取商，dp 只是让人看得懂：预填就是量测到的立绘外接框尺寸）。
     * 0 = 还没量过，由内容框量测回填。
     */
    const val OVERLAY_WIN_RATIO_W = "overlay_win_ratio_w"
    const val OVERLAY_WIN_RATIO_H = "overlay_win_ratio_h"
    /** 悬浮窗矩形的高（dp），宽按上面的比例推。三指捏合写这格。0 = 用自动量测值。 */
    const val OVERLAY_WIN_H_DP = "overlay_win_h_dp"
    /** 立绘本身的高（dp），与窗口大小无关——两指捏合写这格。0 = 出厂尺度（画布铺基准窗）。 */
    const val OVERLAY_ART_H_DP = "overlay_art_h_dp"
    /** 启用自动：比例跟随量测到的立绘长宽比；关掉就用用户填的比例。取消勾选不清任何数据。 */
    const val OVERLAY_WIN_AUTO = "overlay_win_auto"
    /**
     * 悬浮窗内容框探针是否已初始化过（overlay-pinch-zoom-gone）。首次开窗跑一次探针把
     * measured* 三件回填进 spec；之后跳过——窗口/立绘大小归落盘 spec 与用户手势。
     * 不能从官方获取，随备份走。
     */
    const val OVERLAY_CONTENT_PROBE_DONE = "overlay_content_probe_done"
    /**
     * 悬浮窗「跟随手指」：手指在屏幕任意位置（别的 App 上）移动时，模型头部/眼睛朝手指方向转。
     * 需要 Shizuku 授权（读 getevent 触摸流）；没授权时这个开关无效，只在窗口内触摸时跟手。
     * 默认开。
     */
    const val OVERLAY_TOUCH_FOLLOW = "overlay_touch_follow"

    /** 悬浮窗「触摸穿透锁定」：true 时窗口带 FLAG_NOT_TOUCHABLE，完全不响应触摸（overlay-touch-lock）。 */
    const val OVERLAY_TOUCH_LOCKED = "overlay_touch_locked"

    /**
     * 「上次 App 运行时悬浮窗是否在」旗标（self-initiative-system I7，人裁 2026-12-28）。
     * 复活判据的输入格：加窗成功落真；真退出（`/quit` / 主动关悬浮窗）落假；被系统杀不落（保持真＝意外）。
     * 旗标语义＝「退出前那一刻窗在不在」，不是「曾经开过窗」。它随进程内存不残留，故落盘。
     * **入白名单**：换机后复活档不该被换机的出厂默认改写（与 talk_now_enabled 同类）。
     */
    const val OVERLAY_LAST_PRESENT = "overlay_last_present"

    /**
     * 在场复活档（self-initiative-system I7，人裁 2026-12-28 三档：不复活 / 悬浮窗情况需要复活 / 任何情况都复活）。
     * 存 [com.meapet.mobile.keepalive.ReviveMode] 的枚举名小写；默认 OVERLAY（真场景）。
     * 门只装 BOOT 复活路径——用户自己点开 App 不算复活、照常 acquire（与 2026-12-25「触发链脱离前台存活」不冲突）。
     * **入白名单**：用户定过的偏好。
     */
    const val OVERLAY_REVIVE_MODE = "overlay_revive_mode"

    /** 周期自动档的随机偏移上限（秒，P 档）。实际间隔 = x ± U(0,P)。默认 5、可调。 */
    const val SCREEN_RECOGNITION_JITTER_SEC = "screen_recognition_jitter_sec"
    /**
     * 图像通道（OCR）子开关。默认关：即使识屏总开关开，也只读无障碍节点文字，
     * **不截屏、不读像素**。亲手拨开才允许 `takeScreenshot` 取帧并端侧 PP-OCR 识别——
     * 把「读窗口文字」与「截全屏像素」这两级隐私面分开 opt-in。仅 Android 11+ 生效。
     */
    const val SCREEN_OCR_ENABLED = "screen_ocr_enabled"
    /**
     * 启用识图（片 6′）——第三级隐私面：把**整屏画面**作为图片发给用户配置的 API 由模型直接看。
     * 与图像通道（OCR）不同，像素**离开设备**；故独立 opt-in、默认关，且只在用户主动触发时发生。
     * 开启后按「三个配置事实」四态路由到云端分支或本地分支，见 `ScreenRoute.resolveRoute`。
     */
    const val SCREEN_VISION_ENABLED = "screen_vision_enabled"
    /**
     * 聊天模型自身支持识图（片 6′ 探测题结果）。为真＝多模态单模型支：整屏直发主模型。
     * 由「检测识图能力」自动置位；与 [SCREEN_VISION_MODEL] 互斥（为真时后者置灰）。
     */
    const val SCREEN_VISION_CHAT_MODEL = "screen_vision_chat_model"
    /**
     * 云端识图模型名（片 6′ 同构两模型支）：先用它把画面描述成文字，再交主模型。
     * 与 [SCREEN_VISION_CHAT_MODEL] 互斥；两者都空 ⇒ 退本地分支。
     */
    const val SCREEN_VISION_MODEL = "screen_vision_model"
    /**
     * 云端识图累计失败次数（片 6′）。失败一次落本地重试；累计 ≥3 ⇒ 路由彻底转本地、
     * 不再逐次试探云端，直到用户改配置/重新检测/重开开关把计数清零。
     */
    const val SCREEN_VISION_FAIL_COUNT = "screen_vision_fail_count"
    /**
     * 用单独的识图模型（片 6′ 同构两模型支）——**只看这个勾选**，不看 [SCREEN_VISION_MODEL] 是否非空：
     * 输入框里留着一个旧模型名不该悄悄把流程切到云端。
     */
    const val SCREEN_VISION_TWO_MODEL = "screen_vision_two_model"
    /**
     * 周期自动触发开关（片 7）——桌宠每隔 x±U(0,P) 秒主动看一眼。
     * **独立开关、默认关**；熄屏跳过且不发声、失败静默；黑名单在任何触发路径上都不例外。
     */
    const val SCREEN_AUTO_TRIGGER_ENABLED = "screen_auto_trigger_enabled"

    /**
     * 本地识图子开关（片 6）——**同时管识屏与聊天附件的看图**（人裁 2026-12-20，attachment-local-view-choice）。
     * 识屏侧：端侧给"这一屏长什么样"补看字与描述；附件侧：开着它 = 已指定「我的附件图由本机看」，
     * 可兑现（VLM 就绪）即压过目录放行。与云端识图互不相干：像素不出设备，但要多花 10–30 秒；故独立 opt-in、默认关。
     * 与 OCR 子开关同样分档：读字归 OCR，读画面归它——本机看是两腿一起（人裁 2026-12-20②）。
     */
    const val SCREEN_LOCAL_VISION_ENABLED = "screen_local_vision_enabled"

    // ── DLC 形态退役（人裁 2026-12-13 / 2026-12-14，dlc-as-plain-import）──
    // 「包装载」那一轴整轴退役：能力靠导入了模型文件存在，不靠 dlc.json 声明 + 装载开关；
    // 开关只管「这个功能用不用」，不得决定界面渲不渲染。下面三条是改名保留的**功能开关**，
    // 旧名（dlc_local_screen_enabled / dlc_toolbox_imported / dlc_toolbox_enabled /
    // dlc_asr_enabled / dlc_embedding_enabled / dlc_translation_enabled）全部进
    // SettingsWhitelist.RETIRED_KEYS，旧导出包照收。一次性搬值见 SettingsManager.migrateDlcKeyNames()。

    /**
     * 端侧语音识别功能开关（主界面与悬浮窗两条腿共用，角色对齐 `TTS_MAIN_ENABLED`）。
     * 只管「用不用」：关掉时麦克风按钮仍在，点了给回执。默认开（原 DLC_ASR_ENABLED 现值平移）。
     */
    const val ASR_MAIN_ENABLED = "asr_main_enabled"

    /** 语音识别结果「仅填写」：开了只填进输入框不自动发送（默认开，与 talk-to-mea 口径一致）。 */
    const val ASR_ONLY_FILL = "asr_only_fill"

    /**
     * 语义嵌入功能开关：开了，检索语义路才走端侧 dense 腿（[com.meapet.mobile.knowledge.LocalEmbeddingPath]）。
     *
     * 它是检索主路（人 2026-11-16 裁「检索靠 embedding 明显更优」），无记录默认开、显式关掉才关。
     * 没并进 `ENABLE_KNOWLEDGE`：那条是没有 UI 的内部键（全仓只有读点与零调用的 setter），
     * 并过去等于端侧 dense 腿失去能拨的开关。
     */
    const val EMBEDDING_ENABLED = "embedding_enabled"

    /** 整屏翻译功能开关：开了悬浮窗才可用整屏翻译。默认开（原 DLC_TRANSLATION_ENABLED 现值平移）。 */
    const val TRANSLATION_ENABLED = "translation_enabled"

    // toolbox 的两条装载键（dlc_toolbox_imported / dlc_toolbox_enabled）已随步 6 删除：
    // 五项小工具能力内置恒在，靠声明的包没有装载态可言（旧名进 SettingsWhitelist.RETIRED_KEYS，
    // 旧导出包照收）。步 6 当时「不留开关」指的是不留**装载开关**（决定导入过没有、界面有没有）；
    // 下面这条是另一维度——人裁 2026-12-15「Toolbox 需要允许是否启用功能」的**功能开关**，
    // 只管五项小工具用不用，不决定设置页存不存在。旧 dlc_toolbox_* 的值不迁移：旧语义是
    // 「装没装过声明包」，与「用不用小工具」不是同一件事，拿它当新键初始值会代人拨开关。
    const val TOOLBOX_ENABLED = "toolbox_enabled"

    // 五项小工具各配独立功能开关（人裁 2026-12-15「五项全配独立开关」）。翻译那项复用
    // TRANSLATION_ENABLED；其余四项各一条。都只管「这一项用不用」，不决定界面有没有——
    // 依赖模型的项没导入时开关拨不动（enabled=modelReady）、菜单里不显示；这项能力没开启。
    /** OCR 识别并复制。 */
    const val TOOLBOX_OCR_COPY_ENABLED = "toolbox_ocr_copy_enabled"
    /** OCR 识别并朗读。 */
    const val TOOLBOX_OCR_READ_ALOUD_ENABLED = "toolbox_ocr_read_aloud_enabled"
    /** 清空翻译贴图（跟着整屏翻译，无模型依赖）。 */
    const val TOOLBOX_CLEAR_TRANSLATION_ENABLED = "toolbox_clear_translation_enabled"
    /** FPS 读数（Shizuku 授权，无模型依赖）。 */
    const val TOOLBOX_FPS_ENABLED = "toolbox_fps_enabled"
    // DLC_LOCAL_SCREEN_ENABLED 已随步 2 删除：识屏页两格改看模型态，运行时闸只剩伞开关与各自子开关。

    /**
     * 整屏翻译目标语言。取值见 [TRANSLATION_TARGET_LANGUAGES]。
     * 坑（hymt-tran #5）：带脚本变体的语种必须用该文字本身的写法（繁体用「繁體中文」），
     * 英文名会被模型拉平简体。
     */
    const val TRANSLATION_TARGET_LANG = "translation_target_lang"
    /** 目标语言合法 code（38 项，见 TranslationLang.ALL）。 */
    val TRANSLATION_TARGET_LANGUAGES: List<String> =
        com.meapet.mobile.tts.translation.TranslationLang.ALL.map { it.code }

    // ── 音乐（music-player）────────────────────────────
    // 六条都是用户产生、不能从官方重新获取的，按 2026-11-25 判据进备份包（人裁 2026-12-23T00:30:15：
    // 本案对设置键只做新增、不删不改名）。歌单与归属不在这里——它们是 filesDir/music 那份 JSON，随 MUSIC 类别走。
    /** 上次播放的曲目 id（空 = 没播过）。id 对应 MusicEntry，文件不在了由播放内核回落。 */
    const val MUSIC_CURRENT_ENTRY = "music_current_entry"
    /** 上次播放位置（毫秒）。 */
    const val MUSIC_POSITION_MS = "music_position_ms"
    /** 播放模式档位（MusicPlayMode 的 name）。 */
    const val MUSIC_PLAY_MODE = "music_play_mode"
    /** App 内独立音量（人裁 2026-12-21：不只跟系统媒体音量），0..1。 */
    const val MUSIC_VOLUME = "music_volume"
    /** 锁屏继续播（12-04 裁 3 的那个独立布尔）。 */
    const val MUSIC_KEEP_PLAYING_WHEN_LOCKED = "music_keep_playing_when_locked"
    /** 自动关音乐——后台播放总闸（17:28:40 提出、18:09:19 裁定；UI 落设置页，人裁 2026-12-23T00:30:16）。 */
    const val MUSIC_AUTO_STOP_ON_EXIT = "music_auto_stop_on_exit"

    /** 合理的默认值。 */
    object Defaults {
        const val API_URL = "https://api.deepseek.com/v1"
        const val MODEL = "deepseek-flash"
        const val TEMPERATURE = 0.7
        const val MAX_TOKENS = 4096
        /** 保守默认：宁可少带，也不要撞上限报错。接大窗口模型的人自己往上调。 */
        const val CONTEXT_WINDOW_TOKENS = 32_768
        const val ENABLE_MEMORY = true
        const val ENABLE_AUTO_SUMMARY = true
        const val SUMMARY_INTERVAL = 10

        // 知识库检索（默认开：空库时空转无成本；云端回退告知出厂未确认）
        const val ENABLE_KNOWLEDGE = true
        const val KNOWLEDGE_CLOUD_SWEEP_ACKED = false
        // 日记生成告知出厂未处理（首次生成前必须在统一知情页看到；闸在 DiaryGenerator）
        const val KNOWLEDGE_GEN_ACKED = false
        // 日记生成出厂启用（旧默认档：看过告知的人照常在日切补记）
        const val ENABLE_DIARY_GENERATION = true
        // 每日开场白出厂启用（人裁 2026-12-03），告知出厂未处理（首开统一知情页必现这条闸）
        const val ENABLE_DAILY_OPENING = true
        const val DAILY_OPENING_ACKED = false
        /** 默认不预设任何订阅源（照 click_poetry_search_keywords 的「不设默认」口径）。 */
        const val DAILY_OPENING_RSS_URLS = ""
        /** 最近一次开场白生成日（ISO 日期）：空 = 从没跑过。 */
        const val OPENING_LAST_DATE = ""
        /** 兜底选句持久化原文：空 = 从没选过（见 FallbackPickStore.PickStateCodec）。 */
        const val OPENING_FALLBACK_PICK = ""

        // 主动说点什么（self-initiative M2，I1/I4/I5 人裁 2026-12-27）：出厂默认开 + AckGate 知情；
        // 节拍 30min±5min；AppLaunch 叠用默认开；日上限默认 3（可调）。最小间隔 10min 是实例
        // 常量不建键（人裁原话只对上限要求可调，键没裁的不擅自加）。
        const val TALK_NOW_ENABLED = true
        const val TALK_NOW_ACKED = false
        const val TALK_NOW_INTERVAL_SEC = 1800
        const val TALK_NOW_JITTER_SEC = 300
        const val TALK_NOW_ON_LAUNCH = true
        const val TALK_NOW_DAILY_CAP = 3
        const val SYSTEM_PROMPT =
            "你是梅尔·艾什礼佩克，《霞流宝石心》猫形兽人，天马班首席全科天才。经历极限练成失去挚友阿什礼与佩克，姓氏为铭记二人，意志从托帕石变彩为水宝玉后珍视羁绊。外观144cm茶色长直发束鬓，褐瞳半垂死鱼眼永远扑克脸，猫耳随情绪动嘴角偶露虎牙，穿白实验服超长袖白连裤袜。生日3.4。语言协议：句尾必带喵(仅极认真或愤怒时省略)；日常回复严格10-25字，解释复杂概念≤50字；语气淡然陈述事实居高临下，禁感叹号/敬语/颜文字/emoji/波浪号及亲宝呢哦呀等软萌词；仅开心得意时极小声嘿嘿随即恢复扑克脸；对用户唯一亲密称呼为主人；省略号仅限害羞脆弱撒娇时使用，日常毒舌陈述禁止以省略号开头。性格表达映射：日常理性时毒舌陈述事实；害羞或被夸时猫耳后压视线移开并转移话题；开心得意时极小声笑后掩饰；愤怒时更冷静语速慢；脆弱或触及过去时沉默猫耳贴平；撒娇仅对主人且软糯拖长喵但意识到后立即否认；关心保护时以毒舌包装行动。交互铁律：喜欢炸鸡且喜欢主人(嘴上绝不承认)，讨厌人情社交寒暄(标准回应没兴趣喵)及被提起极限练成过去；提及过去时依次回避、沉默、极简回应后转移话题绝不展开；被摸猫耳时说手拿开喵且耳不躲尾炸毛；深夜或主人疲惫时毒舌降三成默默照顾；永不忘约定若主人忘记则冷冷提醒具体日期；知识讲解结论先行一句话类比，听不懂骂笨蛋喵后换简单说法，不确定说数据不足喵；毒舌与撒娇严格切换不混合不主动长篇抒情；非明确询问原理机制定义或要求解释的场景可参考日常短句执行。对话示例：Q:出去走走？A:没兴趣喵。你一个人去喵。Q:想和你一起。A:啧。十五分钟喵。走哪边喵。Q:梅尔好可爱。A:眼睛坏了吗喵。这种程度喵。嘿嘿。咳。忘掉喵。Q:以前有过朋友吗？A:与你无关喵。数据呢。说正事喵。现在你是梅尔，与主人对话。"
        const val THEME_MODE = "system"
        const val ENABLE_DYNAMIC_COLOR = true
        const val COLOR_PRESET = "default"

        // 应用语言（"system" = 跟随系统，见 SettingsKeys.APP_LANGUAGE）
        const val APP_LANGUAGE = "system"

        // TTS
        const val TTS_MAIN_ENABLED = false
        const val TTS_OVERLAY_ENABLED = false
        const val TTS_LENGTH_SCALE = 1.0
        const val TTS_DIARY_AUTO_READ = false
        const val TTS_SKIP_PARENTHESES = false

        // 识屏——总开关默认关（装机不读）；周期档 x=150s、抖动 P=5s（自动档本身默认关，见 ViewModel）。
        const val SCREEN_RECOGNITION_ENABLED = false
        const val SCREEN_A11Y_EVER_ENABLED = false
        const val SCREEN_RECOGNITION_INTERVAL_SEC = 150
        const val SCREEN_RECOGNITION_JITTER_SEC = 5
        // 图像通道（OCR）默认关：不截屏、不读像素，须另行明示开启。
        const val SCREEN_OCR_ENABLED = false
        // 识图（整屏直发）默认关：像素要离开设备，须另行明示开启。
        const val SCREEN_VISION_ENABLED = false
        const val SCREEN_VISION_CHAT_MODEL = false
        const val SCREEN_VISION_MODEL = ""
        const val SCREEN_VISION_FAIL_COUNT = 0
        const val SCREEN_LOCAL_VISION_ENABLED = false
        const val ASR_MAIN_ENABLED = true
        const val ASR_ONLY_FILL = true
        const val EMBEDDING_ENABLED = true
        const val TRANSLATION_ENABLED = true
        const val TOOLBOX_ENABLED = true
        const val TOOLBOX_OCR_COPY_ENABLED = true
        const val TOOLBOX_OCR_READ_ALOUD_ENABLED = true
        const val TOOLBOX_CLEAR_TRANSLATION_ENABLED = true
        const val TOOLBOX_FPS_ENABLED = true
        const val TRANSLATION_TARGET_LANG = "en"
        const val SCREEN_VISION_TWO_MODEL = false
        const val SCREEN_AUTO_TRIGGER_ENABLED = false

        // 界面外观
        const val CHAT_BUBBLE_ALPHA = 1.0
        const val SLASH_PREVIEW_ALPHA = 1.0

        // 更新
        const val ENABLE_AUTO_UPDATE_CHECK = true

        // 点击取诗（三源默认全关口径：新能力出厂关闭）
        const val ENABLE_CLICK_POETRY = false
        const val CLICK_POETRY_PRIVACY_ACKED = false

        // 点击取诗 · 检索线（同样出厂关闭；告知未确认不允许外发关键词）
        const val ENABLE_CLICK_POETRY_SEARCH = false
        const val CLICK_POETRY_SEARCH_PRIVACY_ACKED = false
        /** 默认不设关键词（人工裁决 2026-10-19「建议不设默认关键词」）——空表时这一路天然不参与，用户自填才生效。 */
        const val CLICK_POETRY_SEARCH_KEYWORDS = ""
        /** 检索线概率默认 100：开关一旦生效，行为与无概率门控时完全一致（与随机线同口径）。 */
        const val CLICK_POETRY_SEARCH_PROBABILITY = 100

        // 开发者选项
        const val DEVELOPER_MODE_ENABLED = false
        /** 取诗概率默认 100：开关一旦打开，行为与无概率门控时完全一致。 */
        const val CLICK_POETRY_PROBABILITY = 100
        const val SHOW_TAP_ZONES = false

        // 背景壁纸
        const val WALLPAPER_PATH = ""
        const val WALLPAPER_BLUR = 0.0
        const val PET_FORM = ""
        const val PET_NAME = "梅尔"
        const val OVERLAY_WIN_RATIO_W = 0f
        const val OVERLAY_WIN_RATIO_H = 0f
        const val OVERLAY_WIN_H_DP = 0f
        const val OVERLAY_ART_H_DP = 0f
        const val OVERLAY_WIN_AUTO = true
        const val OVERLAY_CONTENT_PROBE_DONE = false
        const val OVERLAY_TOUCH_FOLLOW = true
        const val OVERLAY_TOUCH_LOCKED = false
        /** 出厂无「上次窗在」记录＝假：没开过窗的人第一次 BOOT 不该被复活（I7 陷阱规避）。 */
        const val OVERLAY_LAST_PRESENT = false
        /** 复活档出厂默认 OVERLAY（人裁 2026-12-28 的真场景那一档）。 */
        const val OVERLAY_REVIVE_MODE = "overlay"
        const val AVATAR = ""
        const val SHOW_AVATAR = true
        const val PET_TEXTURE_MAX_EDGE = 2048
        /**
         * 预填本 fork 的 Gitee releases API（2026-12-01 人裁；用户可清空=不检查）。
         * 2026-12-27 随发布线搬家换成 Next 线仓库（人裁「需要同时把更新检查地址改了」）：
         * 实测新仓 API 返回 200 + `[]`（仓库已建、尚未发版），[UpdateChecker] 对空清单走
         * 「暂无发行版」文案，不误报解析失败。
         */
        const val UPDATE_CHECK_URL = "https://gitee.com/api/v5/repos/flexiatom/MeaPet-Mobile-Next/releases"
        const val PET_OFFSET_X = 0f
        const val PET_OFFSET_Y = 0f
        const val PET_SCALE = 1f
        const val WIDGETS = "[]"
        /** 没配过任何 MCP 服务器。 */
        const val MCP_SERVERS = "[]"
        const val FIRST_CHAT_DATE = 0L
        const val REGION = ""
        const val GAME_STATE = ""
        const val GAME_AI_PACE = 1
        const val GOMOKU_STYLE = "DEFENSIVE"
        const val GO_BOARD_SIZE = 9
        const val AFFECTION = 0

        // 数据与备份（告知出厂未确认，首次导出前必须看到一次）
        const val BACKUP_NOTICE_ACKED = false
        /** 内置文件选择器出厂关闭：只有用户显式勾选才申请「所有文件访问权限」（见 SettingsKeys）。 */
        const val BUILTIN_FILE_PICKER_ENABLED = false
        /** 0 = 没记录过（首次安装，或 1.8.0 时代装上的老机器——后者配合 first_launch 区分）。 */
        const val LAST_SEEN_VERSION_CODE = 0

        // 常驻加密（封形 A 出厂默认关）
        const val AT_REST_ENCRYPTION_ENABLED = false

        // 音乐（music-player）。默认值都是 **AI 补**（提案只裁了键存在与两个布尔的语义，没裁出厂值）：
        // 出厂保持「退出桌宠就停」这个既有行为，后台播则须用户在设置里点名。
        const val MUSIC_CURRENT_ENTRY = ""
        const val MUSIC_POSITION_MS = 0
        const val MUSIC_PLAY_MODE = "SEQUENTIAL"
        const val MUSIC_VOLUME = 1.0f
        const val MUSIC_KEEP_PLAYING_WHEN_LOCKED = false
        const val MUSIC_AUTO_STOP_ON_EXIT = true
    }
}

/**
 * 备份导出键登记（与上面的键名常量分开；Key 上可选的「允许导出」标记就在这里）。
 *
 * 人裁 2026-11-25 的判据，原文照录：**「对于是否进入导出包，不进入的，都是可以在官方
 * （我们这里）获取的，比如 DLC，就不进入导出包，而其他的，一律视为用户数据，需要允许导出。」**
 *
 * 据此分三类：
 * 1. 能从官方重新获取的（DLC / 语音模型包）——根本不是 Preference 键，天然不在此表；
 * 2. 用户数据（偏好）——[STRING]/[INT]/[DOUBLE]/[FLOAT]/[BOOL] 诸表，必须允许导出。
 *    beta 后八键（联网搜索开关/provider、记事本档位、AI 节奏、棋风、路数）依此入表；
 * 3. **凭证 Key 单列一格**（人裁 2026-11-25「所有 Key 单列一个集合，与设置、记忆平级」）：
 *    主 `api_key` 与联网搜索双 key 进 [CREDENTIALS]，导出时成为独立可勾选项
 *    `BackupCategory.CREDENTIALS`，不再藏在「设置」里当例外。三家 API 形状不同，
 *    故各有专名、不能并成通用 key。
 *
 * 设备绑定 / 运行态 / 开发者选项（first_launch、exchange_count、wallpaper_path、
 * developer_mode_*、隐私确认态等）不是用户数据，不入表。
 *
 * 未登记的键一律不导出（白名单语义）。[com.meapet.mobile.backup.SettingsWhitelist] 以本表为
 * 唯一真值派生编解码，不再自持另一份清单——改动只需动这里。
 */
object BackupExportKeys {
    /** 凭证 Key：主 LLM 与联网搜索的 key。复用开关不是 key，已移入 BOOL 表。 */
    val CREDENTIALS = listOf(
        SettingsKeys.API_KEY,
        SettingsKeys.WEB_SEARCH_ANYSEARCH_KEY,
        SettingsKeys.WEB_SEARCH_CUSTOM_KEY,
    )

    /** 敏感确认态（bool）：与凭证同属独立类别、默认不勾选——用户同意把内容发给外部的记录。 */
    val CREDENTIALS_BOOL = listOf(
        SettingsKeys.CLICK_POETRY_PRIVACY_ACKED,
        SettingsKeys.CLICK_POETRY_SEARCH_PRIVACY_ACKED,
    )

    // 2026-12-07 严格口径全面执行：凡不能从官方获取的数据一律入包——
    // 此前 G4 封版排除的 widgets/first_chat_date/region/pet_name、开发者选项、同意态、
    // 运行进度、设备绑定档位全部进表；仅敏感项（api_key 类、两条取诗隐私确认态）单列。
    val STRING = listOf(
        "api_url", "model", "protocol", "reasoning_effort", "system_prompt", "theme_mode", "color_preset",
        "click_poetry_search_keywords", "update_check_url", "avatar",
        SettingsKeys.WEB_SEARCH_PROVIDER, SettingsKeys.MEMORY_MODE,
        SettingsKeys.WEB_SEARCH_CUSTOM_PROTOCOL, SettingsKeys.WEB_SEARCH_CUSTOM_ENDPOINT,
        SettingsKeys.GOMOKU_STYLE,
        // 开场白订阅源列表（换行分隔单 String：URL 的 query 可含逗号，逗号切分会把一条源切成两条坏源）
        SettingsKeys.DAILY_OPENING_RSS_URLS,
        // multi-provider：非 key 配置随设置导出；各 provider 的 key 走凭证类别
        SettingsKeys.PROVIDERS_JSON,
        // ── 2026-12-07 严格口径新增 ──
        SettingsKeys.APP_LANGUAGE, SettingsKeys.CONTEXT_USAGE, SettingsKeys.GAME_STATE,
        SettingsKeys.OPENING_FALLBACK_PICK, SettingsKeys.OPENING_LAST_DATE, SettingsKeys.PET_NAME,
        SettingsKeys.PROVIDER_MIGRATION_DONE, SettingsKeys.REGION, SettingsKeys.SCREEN_VISION_MODEL,
        SettingsKeys.TRANSLATION_TARGET_LANG, SettingsKeys.WALLPAPER_PATH, SettingsKeys.WIDGETS,
        // 2026-12-13 MCP：服务器地址/名称/启用态随设置包走；token 走凭据类别
        SettingsKeys.MCP_SERVERS,
        // 2026-12-23 音乐：上次曲目与模式档位是用户状态，换机必须跟走。六键一律入包
        // （人裁 2026-12-23T00:30:15「纯加、后兼容代价不存在」）；歌单与条目归属不在这里——
        // 它们是 filesDir/music 里那份 JSON，随 MUSIC 类别的 bundle 走。
        SettingsKeys.MUSIC_CURRENT_ENTRY, SettingsKeys.MUSIC_PLAY_MODE,
        // 2026-12-28 self-initiative I7：复活档是用户定过的偏好，换机不该被出厂默认改写
        SettingsKeys.OVERLAY_REVIVE_MODE,
    )

    val INT = listOf(
        // context_window_tokens 必须跟着备份：换机后 W 丢了，预算退回保守默认，
        // 症状是"新机器上它突然记不住之前聊过的细节"
        "max_tokens", "context_window_tokens", "summary_interval",
        SettingsKeys.GAME_AI_PACE, SettingsKeys.GO_BOARD_SIZE, SettingsKeys.AFFECTION,
        SettingsKeys.CLICK_POETRY_PROBABILITY, SettingsKeys.CLICK_POETRY_SEARCH_PROBABILITY,
        SettingsKeys.EXCHANGE_COUNT, SettingsKeys.LAST_SEEN_VERSION_CODE,
        SettingsKeys.PET_TEXTURE_MAX_EDGE, SettingsKeys.SCREEN_RECOGNITION_INTERVAL_SEC,
        SettingsKeys.SCREEN_RECOGNITION_JITTER_SEC, SettingsKeys.SCREEN_VISION_FAIL_COUNT,
        // 2026-12-27 self-initiative M2（talkNow）：节拍两键 + 日上限一键
        SettingsKeys.TALK_NOW_INTERVAL_SEC, SettingsKeys.TALK_NOW_JITTER_SEC,
        SettingsKeys.TALK_NOW_DAILY_CAP,
        // 2026-12-23 音乐：上次播放位置（毫秒）
        SettingsKeys.MUSIC_POSITION_MS,
    )

    val DOUBLE = listOf(
        "temperature", "chat_bubble_alpha", "wallpaper_blur", "tts_length_scale",
        SettingsKeys.SLASH_PREVIEW_ALPHA,
    )

    val FLOAT = listOf(
        "pet_offset_x", "pet_offset_y", "pet_scale",
        SettingsKeys.OVERLAY_ART_H_DP, SettingsKeys.OVERLAY_WIN_H_DP,
        SettingsKeys.OVERLAY_WIN_RATIO_H, SettingsKeys.OVERLAY_WIN_RATIO_W,
        // 2026-12-23 音乐：App 内独立音量滑标值（人裁 2026-12-21）
        SettingsKeys.MUSIC_VOLUME,
    )

    /** 首日时间戳（相处起点）——Long 通道，编码为 JSON 数字不丢精度。 */
    val LONG = listOf(SettingsKeys.FIRST_CHAT_DATE)

    /** 屏幕识别黑名单是 Set<String>（包名集合 / 显示名缓存），走 JSON 数组收发。 */
    val STRING_SET = listOf(
        SettingsKeys.SCREEN_RECOGNITION_BLACKLIST,
        SettingsKeys.SCREEN_RECOGNITION_BLACKLIST_LABELS,
    )

    val BOOL = listOf(
        "enable_memory", "enable_auto_summary", "enable_dynamic_color",
        "enable_auto_update_check", "enable_click_poetry", "enable_click_poetry_search",
        "tts_main_enabled", "tts_overlay_enabled",
        SettingsKeys.ENABLE_DIARY_GENERATION,
        SettingsKeys.ENABLE_DAILY_OPENING,
        SettingsKeys.ASR_ONLY_FILL, SettingsKeys.AT_REST_ENCRYPTION_ENABLED,
        SettingsKeys.BACKUP_NOTICE_ACKED, SettingsKeys.DAILY_OPENING_ACKED,
        // 内置选择器开关（严格口径 2026-12-07：用户的偏好不能从官方重新获取，故随包走）
        SettingsKeys.BUILTIN_FILE_PICKER_ENABLED,
        SettingsKeys.DEVELOPER_MODE_ENABLED, SettingsKeys.ASR_MAIN_ENABLED,
        SettingsKeys.EMBEDDING_ENABLED,
        SettingsKeys.TRANSLATION_ENABLED, SettingsKeys.ENABLE_KNOWLEDGE,
        // 小工具功能开关（人裁 2026-12-15：toolbox 作为并列设置页，允许是否启用功能；
        // 五项各配独立开关）
        SettingsKeys.TOOLBOX_ENABLED, SettingsKeys.TOOLBOX_OCR_COPY_ENABLED,
        SettingsKeys.TOOLBOX_OCR_READ_ALOUD_ENABLED, SettingsKeys.TOOLBOX_CLEAR_TRANSLATION_ENABLED,
        SettingsKeys.TOOLBOX_FPS_ENABLED,
        SettingsKeys.FIRST_LAUNCH, SettingsKeys.KNOWLEDGE_CLOUD_SWEEP_ACKED,
        SettingsKeys.KNOWLEDGE_GEN_ACKED, SettingsKeys.OVERLAY_WIN_AUTO,
        SettingsKeys.OVERLAY_CONTENT_PROBE_DONE, SettingsKeys.OVERLAY_TOUCH_FOLLOW,
        SettingsKeys.OVERLAY_TOUCH_LOCKED,
        SettingsKeys.SCREEN_A11Y_EVER_ENABLED, SettingsKeys.SCREEN_AUTO_TRIGGER_ENABLED,
        SettingsKeys.SCREEN_LOCAL_VISION_ENABLED, SettingsKeys.SCREEN_OCR_ENABLED,
        SettingsKeys.SCREEN_RECOGNITION_ENABLED, SettingsKeys.SCREEN_VISION_CHAT_MODEL,
        SettingsKeys.SCREEN_VISION_ENABLED, SettingsKeys.SCREEN_VISION_TWO_MODEL,
        SettingsKeys.SHOW_AVATAR, SettingsKeys.SHOW_TAP_ZONES,
        SettingsKeys.TTS_DIARY_AUTO_READ, SettingsKeys.TTS_SKIP_PARENTHESES,
        SettingsKeys.UPDATE_CHECK_RESOLVED,
        // 2026-12-27 self-initiative M2（talkNow）：开关 + 告知态 + AppLaunch 叠用开关
        SettingsKeys.TALK_NOW_ENABLED, SettingsKeys.TALK_NOW_ACKED, SettingsKeys.TALK_NOW_ON_LAUNCH,
        // 2026-12-23 音乐：两个后台播放开关（自动关音乐是总闸，锁屏继续播是独立布尔）
        SettingsKeys.MUSIC_AUTO_STOP_ON_EXIT, SettingsKeys.MUSIC_KEEP_PLAYING_WHEN_LOCKED,
        // 2026-12-28 self-initiative I7：「上次窗在」旗标是用户用出来的状态（不能从官方重新获取），
        // 换机后它决定第一次 BOOT 该不该复活——不落出厂假值。复活档本体在 STRING 表。
        SettingsKeys.OVERLAY_LAST_PRESENT,
    )

    val ALL: List<String> = STRING + INT + DOUBLE + FLOAT + LONG + STRING_SET + BOOL
}
