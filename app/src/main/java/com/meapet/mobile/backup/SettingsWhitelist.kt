package com.meapet.mobile.backup

import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.doublePreferencesKey
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import com.meapet.mobile.settings.BackupExportKeys
import com.meapet.mobile.settings.SettingsKeys
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.double
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonPrimitive

/**
 * 设置类导出的**字段级白名单**（G4 封版，人工裁决 2026-10-20 02:45「开发者选项不计入导出」）。
 *
 * **可导出键的唯一真值在 [BackupExportKeys]**（SettingsKeys.kt 文件末尾的独立节），本对象
 * 只把它映射成带类型的 Preference.Key 并做编解码。要增删导出键，改那里、同步 KEY_COUNT 即可。
 * 现 38 键（22 键封版 → 2026-11-04 摆位三件套 → 2026-11-06 头像 → 2026-11-25 beta 后偏好键；
 * [KEY_COUNT] 是唯一哨兵，增删键改 BackupExportKeys 后同步它）；三格凭证 key 单列为独立类别；
 * 以下归属**永不入包**（改动须人再点名）：
 * - 敏感：`api_key`、两条取诗隐私确认态
 * - 设备绑定/运行态：`developer_mode_enabled`、`first_launch`、`exchange_count`（计数器）、`wallpaper_path`（壁纸类自行重定位）、`page_intro_shown`（引导进度，换机本就该重看）
 * - 开发者选项：`click_poetry_probability`、`click_poetry_search_probability`
 *
 * 2026-11-25 人裁的入包判据：**不进导出包的，只有「能从官方这里重新获取」的那类（如 DLC、语音模型包）；
 * 其余一律视为用户数据，必须允许导出。** beta 后偏好键据此入包——联网搜索开关/provider、记事本档位、AI 节奏、棋风、围棋路数；
 * 三格凭证 key 另立「凭证」类别（见 BackupCategory.CREDENTIALS），都是用户填的偏好或凭证，官方拿不到，换机不跟走等于配置白填。
 * （主 `api_key` 仍按历史裁决排除，是敏感边界的例外；它与联网搜索双 key 的性质差异见 CHANGELOG 1.8.1 Notes。）
 *
 * 2026-11-04 由 20 键扩到 **24 键**（人工裁「建议进备份」，随后裁「缩放是全局的，没有内置一说」）：
 * 新增 `pet_offset_x`、`pet_offset_y`、`pet_scale`——摆位三件套一起进，缺一个就是"位置对了大小不对"。
 * 这两个是**屏幕比例**而不是像素，换机与不同分辨率下仍然成立，所以进包是自愈的；
 * 不进的话换机恢复后形象会回到默认位置，正好把「摆位」这一功能白做。
 * `avatar` 是 2026-11-06 人点名的第 25 键（「头像进备份，哨兵升到 25」）。它**一格存两档**
 * （空=出厂 M / 一个字素 / `image:<路径>`），拆成「档位+文本+路径」三键反而会坏：图片路径属设备绑定值
 * 不能进包，那样恢复出来就指着不存在的文件。合成一格后文本档整值进包、图片档的值留在包外，
 * 图本体走 `BackupCategory.AVATAR`，导入时重新落位并回写本格。
 *
 * 同一条理由不适用于 `pet_texture_max_edge`——那是**这台机器**扛不扛得住的档位，
 * 带过去只会在新设备上加载失败，所以它继续留在包外（重新导入时按新设备重推）。
 *
 * 加键的代价如实记着：`decodeTo` 对非白名单键**整包拒绝**，所以这个版本导出的包
 * 拿到旧版本上导入会失败。方向反过来（旧包进新代码）没事，因为编码侧本来就允许缺键。
 */
object SettingsWhitelist {

    // 键清单不在本文件维护——唯一真值是 SettingsKeys 文件末尾的 BackupExportKeys（人裁 2026-11-25
    // 的入包判据与三类划分都写在那里）。这里只做「名字 → 带类型的 Preference.Key」的机械映射。
    private sealed interface Kind {
        data object Str : Kind
        data object Int : Kind
        data object Dbl : Kind
        data object Flt : Kind
        data object Bool : Kind
    }

    private val TYPED: List<Pair<Preferences.Key<*>, Kind>> =
        BackupExportKeys.STRING.map { stringPreferencesKey(it) to Kind.Str } +
            BackupExportKeys.INT.map { intPreferencesKey(it) to Kind.Int } +
            BackupExportKeys.DOUBLE.map { doublePreferencesKey(it) to Kind.Dbl } +
            BackupExportKeys.FLOAT.map { floatPreferencesKey(it) to Kind.Flt } +
            BackupExportKeys.BOOL.map { booleanPreferencesKey(it) to Kind.Bool }

    private val ALL: List<Preferences.Key<*>> = TYPED.map { it.first }

    /**
     * 防漂移哨兵=38 键。三档滑条改造删掉 web_search_enabled / reuse 两键；凭证 key 单列独立类别；
     * unified-ack-gates 加 enable_diary_generation（日记生成启用布尔，用户定过的偏好该随包走）；
     * daily-opening-story 加 enable_daily_opening 与 daily_opening_rss_urls（开关 + 订阅源列表）。
     * 清单在 BackupExportKeys；此处只锁数量。
     */
    const val KEY_COUNT = 38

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
        val properties = mutableMapOf<String, JsonPrimitive>()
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
                Kind.Bool -> JsonPrimitive(value as Boolean)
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
            val typed = TYPED.firstOrNull { it.first.name == name }
                ?: throw ManifestRejectException("设置包含非白名单键: $name")
            val primitive = element.jsonPrimitive
            val key = typed.first as Preferences.Key<Any>
            val value: Any = when (typed.second) {
                Kind.Str -> primitive.content
                Kind.Int -> primitive.int
                Kind.Dbl -> primitive.double
                // Float 走文本再回 Float，不走 primitive.double：后者是 Double，
                // 0.1f 这类值会先被展成 0.10000000149011612 再收窄，来回一趟未必落回原值。
                Kind.Flt -> primitive.content.toFloat()
                Kind.Bool -> primitive.boolean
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

    /** 只导出 CREDENTIALS 各格；形与设置包相同（JsonObject），但来源与勾选独立。 */
    fun encodeCredentials(prefs: Preferences): String {
        val properties = mutableMapOf<String, JsonPrimitive>()
        for (name in BackupExportKeys.CREDENTIALS) {
            val raw = prefs[stringPreferencesKey(name)] ?: continue
            properties[name] = JsonPrimitive(raw)
        }
        // 多 provider 的每个 key：provider_key_<id> 也归凭证类别（默认不勾选）
        for ((key, value) in prefs.asMap()) {
            if (key.name.startsWith(PROVIDER_KEY_PREFIX) && value is String) {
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
            if (name !in BackupExportKeys.CREDENTIALS && !name.startsWith(PROVIDER_KEY_PREFIX)) {
                throw ManifestRejectException("凭证包含非凭证键: $name")
            }
            out[stringPreferencesKey(name)] = element.jsonPrimitive.content
        }
        return out.toPreferences()
    }
}
