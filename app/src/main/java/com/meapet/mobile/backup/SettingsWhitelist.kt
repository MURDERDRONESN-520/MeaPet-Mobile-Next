/*
 * Copyright 2026 FlexiAtom
 *
 * SPDX-License-Identifier: Apache-2.0
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
*/

package com.meapet.mobile.backup

import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.doublePreferencesKey
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import com.meapet.mobile.settings.BackupExportKeys
import com.meapet.mobile.settings.SettingsKeys
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.double
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long

/**
 * 设置类导出的**字段级白名单**。
 *
 * **可导出键的唯一真值在 [BackupExportKeys]**（SettingsKeys.kt 文件末尾的独立节），本对象
 * 只把它映射成带类型的 Preference.Key 并做编解码。要增删导出键，改那里、同步 KEY_COUNT 即可。
 *
 * 入包判据（2026-11-25 人裁，2026-12-07 严格口径全面执行）：**凡不能从官方获取的都算用户数据，
 * 用户数据必须进备份包**。2026-12-07 据此把此前 G4 封版排除的 widgets/first_chat_date/region/pet_name、
 * 开发者选项、同意态、运行进度、设备绑定档位全部收进表；仅敏感项单列：
 * - `api_key` / 联网搜索 key → `BackupCategory.CREDENTIALS`（独立类别，用户勾选才导出）
 * - 两条取诗隐私确认态 → `BackupCategory.SENSITIVE`（独立类别，**默认不勾选**）
 *
 * 类型通道六种：STRING / INT / DOUBLE / FLOAT / LONG（首日时间戳）/ STRING_SET（屏幕识别黑名单）。
 * LONG 走 JSON 数字不丢精度；STRING_SET 走 JSON 数组。
 *
 * 加键的代价如实记着：`decodeTo` 对非白名单键**整包拒绝**，所以这个版本导出的包
 * 拿到旧版本上导入会失败。方向反过来（旧包进新代码）本来没事——编码侧允许缺键；
 * 但**删键**不是"缺键"而是"旧包多出一个已不认识的键"，所以删键须进 [RETIRED_KEYS]，
 * 否则 1.10.0 及更早的包在新版本上会被整包拒收。
 */
object SettingsWhitelist {

    // 键清单不在本文件维护——唯一真值是 SettingsKeys 文件末尾的 BackupExportKeys（人裁 2026-11-25
    // 的入包判据与三类划分都写在那里）。这里只做「名字 → 带类型的 Preference.Key」的机械映射。
    private sealed interface Kind {
        data object Str : Kind
        data object Int : Kind
        data object Dbl : Kind
        data object Flt : Kind
        data object Lng : Kind
        data object StrSet : Kind
        data object Bool : Kind
    }

    private val TYPED: List<Pair<Preferences.Key<*>, Kind>> =
        BackupExportKeys.STRING.map { stringPreferencesKey(it) to Kind.Str } +
            BackupExportKeys.INT.map { intPreferencesKey(it) to Kind.Int } +
            BackupExportKeys.DOUBLE.map { doublePreferencesKey(it) to Kind.Dbl } +
            BackupExportKeys.FLOAT.map { floatPreferencesKey(it) to Kind.Flt } +
            BackupExportKeys.LONG.map { longPreferencesKey(it) to Kind.Lng } +
            BackupExportKeys.STRING_SET.map { stringSetPreferencesKey(it) to Kind.StrSet } +
            BackupExportKeys.BOOL.map { booleanPreferencesKey(it) to Kind.Bool }

    private val ALL: List<Preferences.Key<*>> = TYPED.map { it.first }

    /**
     * 防漂移哨兵。2026-12-07 严格口径全面执行后由 38 升至 97（新增 59 键：原 G4 封版排除的用户数据
     * 全部收进表）。清单在 BackupExportKeys；此处只锁数量。凭证 key 与敏感确认态单列独立类别，不计入。
     * 同日再加 1 键（内置选择器开关：用户偏好不能从官方重新获取，随包走）→ 98。
     * 2026-12-11 再加 1 键（OVERLAY_CONTENT_PROBE_DONE：探针初始化标记，换机后不重跑采样）→ 99。
     * 2026-12-11 新手引导整套删除（merge-mea-pet-mobile-n），两个引导进度键退出表 → 97。
     * 2026-12-13 再加 1 键（MCP 服务器列表）→ 98；MCP token 走凭据前缀，不计入。
     * 2026-12-15 toolbox 两键随内置裁定退出表（dlc-as-plain-import 步 6）→ 95。
     * 2026-12-15 再加 1 键（TOOLBOX_ENABLED：小工具功能开关，人裁它作并列设置页、允许是否启用）→ 96。
     * 2026-12-15 再加 4 键（五项小工具各配独立开关，翻译那项复用 TRANSLATION_ENABLED）→ 100。
     * 2026-12-14 联网搜索自定义档两键（协议 / 端点）入包，原 DeepSeek、AnySearch
     * 各自的自定义端点两键退役 → 对面分支同样算到 100（98+2，未含上面的 dlc 键增减）。
     * 2026-12-19 合并 abd601c8（自定义搜索第四档）后：两条独立演进叠加，实际键数 102。
     * 2026-12-19 再加 1 键（OVERLAY_TOUCH_FOLLOW：悬浮窗跟随手指开关）→ 103。
     * 2026-12-23 音乐（music-player）六键入表：上次曲目 / 位置 / 模式档位 / App 内音量 /
     * 自动关音乐总闸 / 锁屏继续播 → 109。按人裁 2026-12-23T00:30:15「纯加、后兼容代价不存在」：
     * 本案只新增、不删不改名，故不触发 RETIRED_KEYS，也不为「新包拿到旧版本上导入失败」那一向写兼容代码。
     * 2026-12-26 再加 1 键（OVERLAY_TOUCH_LOCKED：悬浮窗触摸穿透锁定开关）→ 110。
     * 2026-12-27 self-initiative M2 再加 6 键（talkNow 实例：开关 / 告知态 / 节拍 x / 节拍 P /
     * AppLaunch 叠用 / 日上限）→ 116。按人裁 2026-12-23 同例：纯加、不触发 RETIRED_KEYS。
     * 2026-12-28 self-initiative I7 再加 2 键（复活档 STRING + 上次窗在旗标 BOOL）→ 118。同例纯加。
     */
    const val KEY_COUNT = 118

    /**
     * 已退役键：旧版本导出过、本版不再收（键名已随功能删除，故这里只能写字符串）。
     *
     * 导入侧**静默跳过**：不写回 DataStore，也不整包拒收。没有它们运行如常——
     * 引导已连根删，那份进度无处可去；但拒收会让 1.10.0 及更早的真实备份包在新版本上导不进来。
     */
    /**
     * DLC 装载轴退役（人裁 2026-12-13 / 2026-12-14，dlc-as-plain-import）：三条改名键的旧名先登记。
     * 用户在用值已由 `SettingsManager.migrateDlcKeyNames()` 搬进新名；旧导出包里还带着旧名，
     * 不登记就整包拒收。`dlc_local_screen_enabled` 随步 2（装载轴整条退役、无对应新名）登记；
     * `dlc_toolbox_*` 两条随步 6（能力内置、不留开关）登记——旧包里的它们静默跳过即可：
     * 小工具五项内置恒在，旧值 True 不劣化、False 也只是把「靠声明的装载态」留在旧版本里。
     */
    private val RETIRED_KEYS = setOf(
        "onboarding_stage", "onboarding_open_count",
        "dlc_asr_enabled", "dlc_embedding_enabled", "dlc_translation_enabled",
        "dlc_local_screen_enabled", "dlc_toolbox_imported", "dlc_toolbox_enabled",
        // 2026-12-14 自定义端点独立成第四档前，曾按 provider 存过两份端点；已并入 CUSTOM 档。
        "web_search_deepseek_endpoint", "web_search_anysearch_endpoint",
    )

    /** 图片档的标记前缀：导出侧只留它、不带路径。 */
    const val IMAGE_PREFIX = "image:"

    private val json = Json { prettyPrint = false }

    fun keys(): List<Preferences.Key<*>> = ALL

    /**
     * 快照 → JsonObject（缺键不落，导入侧按各自默认处理）。
     * JsonPrimitive 的公开入口是**顶层工厂**（String/Number/Boolean 等重载，
     * javap 1.8.0 实证），类的直接构造是 protected——所以必须按 Kind 显式分派，
     * 不能 `JsonPrimitive(anyValue)`。
     */
    fun encodeFrom(prefs: Preferences): String {
        val properties = mutableMapOf<String, kotlinx.serialization.json.JsonElement>()
        for ((key, kind) in TYPED) {
            val raw = prefs[key] ?: continue
            // 头像一格存两档，图片档的值是**本机绝对路径**（设备绑定，与 wallpaper_path 同列）。
            // 整值进包会把路径交给拿到包的人，还会让新机器指着不存在的文件；所以进包的只有
            // 「这是图片档」那半句，图本体走 AVATAR 类别，落地后由 applier 回写全值。
            var value: Any = raw
            if (key.name == SettingsKeys.AVATAR && raw is String) {
                value = if (raw.startsWith(IMAGE_PREFIX)) IMAGE_PREFIX else raw
            }
            // system_prompt 是「一格存出厂/自定义两档」：出厂变体整值进包等于把整套人设
            // 文本硬塞进包里，且目标机的语言变体才是它该落的那格（i18n L4-B）——所以
            // 出厂变体一律不入包（缺键 = 出厂跟随语言，导入侧按目标机语言自取变体），
            // 只有用户自定义值才整值进包。
            if (key.name == SettingsKeys.SYSTEM_PROMPT &&
                raw is String && com.meapet.mobile.i18n.PersonaTexts.isFactoryVariant(raw)
            ) {
                continue
            }
            properties[key.name] = when (kind) {
                Kind.Str -> JsonPrimitive(value as String)
                Kind.Int -> JsonPrimitive(value as Int)
                Kind.Dbl -> JsonPrimitive(value as Double)
                Kind.Flt -> JsonPrimitive(value as Number)
                Kind.Lng -> JsonPrimitive(value as Long)
                Kind.StrSet -> JsonArray((value as Set<*>).map { JsonPrimitive(it as String) })
                Kind.Bool -> JsonPrimitive(value as Boolean)
            }
        }
        // 每形象校准偏移 pet_calib_<选中值> 是动态派生键（pet-hitbox-debt），不进固定清单
        // （KEY_COUNT 不动），按前缀收进设置包——先例：凭证侧的 PROVIDER_KEY_PREFIX。
        // 用户产生且不能从官方重新获取，按 2026-12-07 口径必须随包走。
        // 走文本再回 Float（与 Kind.Flt 同口径）：primitive.double 会把 0.1f 展成
        // 0.10000000149011612，来回一趟未必落回原值。
        for ((key, value) in prefs.asMap()) {
            if (key.name.startsWith(SettingsKeys.PET_CALIB_KEY_PREFIX) && value is Float) {
                properties[key.name] = JsonPrimitive(value.toString())
            }
        }
        return json.encodeToString(JsonObject.serializer(), JsonObject(properties))
    }

    /** JsonObject 文本 → Preferences 补丁（只认白名单；类型不符即整包拒绝，导入是受信自产件不做宽容）。 */
    @Suppress("UNCHECKED_CAST")
    fun decodeTo(text: String): Preferences {
        val obj = json.decodeFromString(JsonObject.serializer(), text)
        val out = emptyPreferences().toMutablePreferences()
        for ((name, element) in obj) {
            // 退役键静默跳过（见 RETIRED_KEYS）：旧包带得动，新代码不认，但也不因此拒收整包。
            if (name in RETIRED_KEYS) continue
            // 派生键与固定清单同包收发（pet-calib，见 encodeFrom）；类型仍严格——不是数字即整包拒。
            if (name.startsWith(SettingsKeys.PET_CALIB_KEY_PREFIX)) {
                out[floatPreferencesKey(name)] = element.jsonPrimitive.content.toFloat()
                continue
            }
            val typed = TYPED.firstOrNull { it.first.name == name }
                ?: throw ManifestRejectException("设置包含非白名单键: $name")
            val key = typed.first as Preferences.Key<Any>
            val value: Any = when (typed.second) {
                // STRING_SET 的 element 是 JsonArray——先取 jsonPrimitive 会抛，必须分支内取。
                Kind.StrSet -> element.jsonArray.map { it.jsonPrimitive.content }.toSet()
                else -> {
                    val primitive = element.jsonPrimitive
                    when (typed.second) {
                        Kind.Str -> primitive.content
                        Kind.Int -> primitive.int
                        Kind.Dbl -> primitive.double
                        // Float 走文本再回 Float，不走 primitive.double：后者是 Double，
                        // 0.1f 这类值会先被展成 0.10000000149011612 再收窄，来回一趟未必落回原值。
                        Kind.Flt -> primitive.content.toFloat()
                        Kind.Lng -> primitive.long
                        Kind.Bool -> primitive.boolean
                        Kind.StrSet -> error("unreachable")
                    }
                }
            }
            out[key] = value
        }
        return out.toPreferences()
    }

    /**
     * 写回用：把一对 键→值 落到 MutablePreferences；value 为 null 表示"这个键本来不存在"，
     * 回滚时就该把它删掉（不是写个空值进去）。
     *
     * `MutablePreferences.set` 是 `<T> set(Key<T>, T)`，通配符键调不动，只能按封版清单
     * 的类型做一次 unchecked cast——类型不符的值在 decodeTo 里已经被 `primitive.int`
     * 一类的读取器挡掉了，这里不再重复校验。
     */
    @Suppress("UNCHECKED_CAST")
    fun writeOne(target: MutablePreferences, key: Preferences.Key<*>, value: Any?) {
        if (value == null) target -= key else target[key as Preferences.Key<Any>] = value
    }

    /** 写回用：整份补丁逐键落。 */
    fun writeInto(target: MutablePreferences, source: Preferences) {
        source.asMap().forEach { (key, value) -> writeOne(target, key, value) }
    }

    // ── 凭证类别（人裁 2026-11-25：所有 Key 单列集合，与设置/记忆平级） ──
    // 三格都是字符串，且与设置白名单彻底隔离——api_key 曾长期被排除在设置包外，
    // 现在改由用户显式勾选「凭证」类别决定去留，不再藏在设置里当敏感例外。

    /** 多 provider 的 key 派生键前缀（动态键，不进固定清单，按前缀归类到凭证类别）。 */
    private const val PROVIDER_KEY_PREFIX = com.meapet.mobile.settings.ProviderStore.KEY_PREFIX

    /** MCP 服务器 token 的派生键前缀（同上，归凭证类别）。 */
    private const val MCP_TOKEN_PREFIX = SettingsKeys.MCP_TOKEN_PREFIX

    /** 只导出 CREDENTIALS 各格；形与设置包相同（JsonObject），但来源与勾选独立。 */
    fun encodeCredentials(prefs: Preferences): String {
        val properties = mutableMapOf<String, JsonPrimitive>()
        for (name in BackupExportKeys.CREDENTIALS) {
            val raw = prefs[stringPreferencesKey(name)] ?: continue
            properties[name] = JsonPrimitive(raw)
        }
        // 敏感确认态是 Boolean，与 key 同属凭证/敏感类别、同默认不选，但类型通道不同。
        for (name in BackupExportKeys.CREDENTIALS_BOOL) {
            val raw = prefs[booleanPreferencesKey(name)] ?: continue
            properties[name] = JsonPrimitive(raw)
        }
        // 多 provider 的每个 key：provider_key_<id> 也归凭证类别（默认不勾选）
        for ((key, value) in prefs.asMap()) {
            if (key.name.startsWith(PROVIDER_KEY_PREFIX) && value is String) {
                properties[key.name] = JsonPrimitive(value)
            }
        }
        // MCP 服务器 token：mcp_token_<id> 与 provider key 同口径（默认不勾选）
        for ((key, value) in prefs.asMap()) {
            if (key.name.startsWith(MCP_TOKEN_PREFIX) && value is String) {
                properties[key.name] = JsonPrimitive(value)
            }
        }
        return json.encodeToString(JsonObject.serializer(), JsonObject(properties))
    }

    /** 凭证包 → 字符串补丁；非凭证键整包拒绝（与设置包同口径）。 */
    fun decodeCredentials(text: String): Preferences {
        val obj = json.decodeFromString(JsonObject.serializer(), text)
        val out = emptyPreferences().toMutablePreferences()
        for ((name, element) in obj) {
            when {
                name in BackupExportKeys.CREDENTIALS_BOOL ->
                    out[booleanPreferencesKey(name)] = element.jsonPrimitive.boolean
                name in BackupExportKeys.CREDENTIALS ||
                    name.startsWith(PROVIDER_KEY_PREFIX) ||
                    name.startsWith(MCP_TOKEN_PREFIX) ->
                    out[stringPreferencesKey(name)] = element.jsonPrimitive.content
                else -> throw ManifestRejectException("凭证包含非凭证键: $name")
            }
        }
        return out.toPreferences()
    }
}
