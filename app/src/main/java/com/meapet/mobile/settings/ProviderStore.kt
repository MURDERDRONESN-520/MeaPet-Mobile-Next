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

package com.meapet.mobile.settings

import android.content.Context
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.map
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * 多 provider 存储（multi-provider 提案）。
 *
 * 把单份 `api_key`/`api_url`/`model` 扩展为并存的多 provider：
 * - 非 key 配置（id / 显示名 / URL / 协议 / 模型列表 / 推理等级 / compat）整体存 [KEY_PROVIDERS_JSON]；
 * - 每个 provider 的 key 单独存派生键 `provider_key_<id>`，便于备份按 CREDENTIALS 类别分离（key 默认排除导出）。
 *
 * 安全模型沿用既有裁决（local-data-encryption / app-data-export）：默认明文 + Android 沙箱保护，
 * 导出默认排除 key——不额外引入加密。
 *
 * Provider ID 永久不可改（改 id 会抽空请求快照/会话/凭据引用），改名走"新建 + 删旧"。
 */
class ProviderStore(private val context: Context) {

    private val dataStore = context.appDataStore
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val json = Json { ignoreUnknownKeys = true; prettyPrint = false }

    /** 内存快照：供预算/请求链路同步读取（不阻塞）。 */
    @Volatile
    private var providersCache: List<ProviderConfig> = emptyList()
    /** 各 provider 的 key 内存快照（DataStore 派生键，key 只写不回显 UI）。 */
    @Volatile
    private var keysCache: Map<String, String> = emptyMap()

    // ── Keys ──────────────────────────────────────────
    // 必须在 init 之前声明：init 里 scope.launch(Dispatchers.IO) 的协程可能在构造未完成、
    // 下方属性尚未初始化时就读取 keyProvidersJson（null → MutablePreferences.get NPE，冷启动必现）。
    private val keyProvidersJson = stringPreferencesKey(SettingsKeys.PROVIDERS_JSON)
    private val keyLegacyMigrated = stringPreferencesKey(SettingsKeys.PROVIDER_MIGRATION_DONE)
    // 老单份配置（迁移源）
    private val keyLegacyApiKey = stringPreferencesKey(SettingsKeys.API_KEY)
    private val keyLegacyApiUrl = stringPreferencesKey(SettingsKeys.API_URL)
    private val keyLegacyModel = stringPreferencesKey(SettingsKeys.MODEL)

    init {
        scope.launch {
            dataStore.data.collect { prefs ->
                providersCache = decodeProviders(prefs[keyProvidersJson])
                keysCache = prefs.asMap()
                    .filterKeys { it.name.startsWith(KEY_PREFIX) }
                    .mapNotNull { (k, v) -> (v as? String)?.let { k.name.removePrefix(KEY_PREFIX) to it } }
                    .toMap()
            }
        }
    }

    /**
     * 按 model id 查模型能力声明（contextWindow / maxOutput）——dsh catalog 语义：
     * 描述模型规模、用于预算，**不作为请求参数**。未声明返回 (null, null)，调用方回落全局。
     */
    fun declaredCapacity(modelId: String): Pair<Int?, Int?> {
        val m = providersCache.asSequence()
            .flatMap { it.models.asSequence() }
            .firstOrNull { it.id == modelId } ?: return null to null
        return m.contextWindow to m.maxOutput
    }

    /** 按当前 model id 找它所属的 provider（"只有当前选择的模型"语义）。 */
    fun providerForModel(modelId: String): ProviderConfig? = providersCache
        .firstOrNull { it.models.any { m -> m.id == modelId } }

    /**
     * 当前模型是否接受图片输入（attachment-input 图片闸的真值源，落盘前按「这一颗」判）。
     * 目录里没有这个模型（自定义端点）时按 ProviderModel 的默认值语义放行——
     * 新模型默认 inputImage=true，未知不拦。
     */
    fun supportsImageInput(modelId: String): Boolean = providersCache
        .flatMap { it.models.asSequence() }
        .firstOrNull { it.id == modelId }
        ?.inputImage ?: true

    /** 同步读某 provider 的 key（内存快照，供请求链路不阻塞读取）。 */
    fun keyFor(id: String): String = keysCache[id] ?: ""

    /** 同步读某 provider 的 apiUrl（内存快照）。 */
    fun apiUrlFor(id: String): String? = providersCache.firstOrNull { it.id == id }?.apiUrl?.takeIf { it.isNotBlank() }

    /** 同步读所有 provider（内存快照，供 /model 命令匹配）。 */
    fun providersSnapshot(): List<ProviderConfig> = providersCache

    /**
     * 模型默认思考档位的 wire 发送值（dsh: defaultEffort）。
     * 档位表来自 pi-ai thinkingLevelMap（顺序保留），第一个非 off 档 = 默认档；
     * 未声明思考（reasoning=false 或 efforts=null）返回空串（不发送）。
     */
    fun defaultEffortFor(providerId: String, modelId: String): String {
        val m = providersCache.firstOrNull { it.id == providerId }
            ?.models?.firstOrNull { it.id == modelId } ?: return ""
        if (!m.reasoning) return ""
        return m.reasoningEfforts?.firstNotNullOfOrNull { (level, wire) ->
            if (level != "off" && wire.isNotBlank()) wire else null
        } ?: ""
    }

    /** 模型的可用档位（档位名→wire 发送值）；含 off（wire 空串=不发送）。 */
    fun effortsFor(providerId: String, modelId: String): Map<String, String> {
        val m = providersCache.firstOrNull { it.id == providerId }
            ?.models?.firstOrNull { it.id == modelId } ?: return emptyMap()
        if (!m.reasoning) return emptyMap()
        return linkedMapOf("off" to "").apply { m.reasoningEfforts?.let { putAll(it) } }
    }

    /** 档位名→wire 发送值（off=空串；未声明档位时直接把 level 当 wire——探测语义）。 */
    fun effortWire(providerId: String, modelId: String, level: String): String =
        if (level == "off") "" else effortsFor(providerId, modelId)[level] ?: level

    /** 按当前 model 查 model 级 compat（pi-ai/DSH 语义：同 provider 下模型思考格式可不同）。 */
    fun compatFor(modelId: String): ProviderCompat? = providersCache.firstNotNullOfOrNull { p ->
        p.models.firstOrNull { it.id == modelId }?.compat
    }

    /** 探测结果落盘：把命中的档位写进该模型的档位表（下次不重探）。 */
    suspend fun saveProbedEffort(providerId: String, modelId: String, level: String) {
        updateProvider(providerId) { p ->
            p.copy(models = p.models.map { m ->
                if (m.id != modelId) m else m.copy(
                    reasoning = true,
                    reasoningEfforts = (m.reasoningEfforts ?: emptyMap()) + (level to level),
                )
            })
        }
    }

    /** 所有 provider 的非 key 配置。 */
    val providersFlow: Flow<List<ProviderConfig>> = dataStore.data.map { prefs ->
        decodeProviders(prefs[keyProvidersJson])
    }

    /** 是否已做过老单份配置迁移（null = 从未检查）。 */
    val migrationDoneFlow: Flow<Boolean> = dataStore.data.map { prefs ->
        prefs[keyLegacyMigrated] == "true"
    }

    suspend fun providers(): List<ProviderConfig> = decodeProviders(
        dataStore.data.map { it[keyProvidersJson] }.firstOrNull()
    )

    private fun decodeProviders(raw: String?): List<ProviderConfig> = try {
        if (raw.isNullOrBlank()) emptyList() else json.decodeFromString<List<ProviderConfig>>(raw)
    } catch (e: Exception) {
        emptyList()
    }

    suspend fun saveProviders(providers: List<ProviderConfig>) {
        dataStore.edit { prefs -> prefs[keyProvidersJson] = json.encodeToString(providers) }
    }

    suspend fun addProvider(config: ProviderConfig) {
        val current = providersOnce().toMutableList()
        if (current.any { it.id == config.id }) return
        current += config
        saveProviders(current)
    }

    suspend fun removeProvider(id: String) {
        val current = providersOnce().filterNot { it.id == id }
        saveProviders(current)
        dataStore.edit { prefs -> prefs.remove(stringPreferencesKey(keyPrefix + id)) }
    }

    /** 改显示名/URL/协议等（ID 不可改）。 */
    suspend fun updateProvider(id: String, transform: (ProviderConfig) -> ProviderConfig) {
        val current = providersOnce().map { if (it.id == id) transform(it) else it }
        saveProviders(current)
    }

    // ── key 派生键（备份按 CREDENTIALS 分离）──────────
    private val keyPrefix = "provider_key_"

    fun keyPrefKey(id: String) = stringPreferencesKey(keyPrefix + id)

    suspend fun getKey(id: String): String =
        dataStore.data.map { it[keyPrefKey(id)] ?: "" }.firstOrNull() ?: ""

    suspend fun setKey(id: String, key: String) {
        dataStore.edit { prefs -> prefs[keyPrefKey(id)] = key }
    }

    suspend fun markMigrationDone() {
        dataStore.edit { prefs -> prefs[keyLegacyMigrated] = "true" }
    }

    /**
     * 老单份配置快照——决定是否要弹窗让用户填 provider id。
     * 有 key/url/model 任一非空值、且未标记迁移、且 providers_json 为空时，视为"待迁移"。
     */
    data class LegacySnapshot(val apiKey: String, val apiUrl: String, val model: String) {
        val needsMigration: Boolean get() = apiKey.isNotBlank() || apiUrl.isNotBlank() || model.isNotBlank()
    }

    suspend fun legacySnapshot(): LegacySnapshot = dataStore.data.map { prefs ->
        LegacySnapshot(
            apiKey = prefs[keyLegacyApiKey] ?: "",
            apiUrl = prefs[keyLegacyApiUrl] ?: "",
            model = prefs[keyLegacyModel] ?: "",
        )
    }.firstOrNull() ?: LegacySnapshot("", "", "")

    suspend fun needsMigration(): Boolean {
        if (migrationDoneFlow.firstOrNull() == true) return false
        if (providersOnce().isNotEmpty()) return false
        return legacySnapshot().needsMigration
    }

    /** 用用户填的 id 把老配置平移为默认 provider（协议 openai-completions）。 */
    suspend fun migrateLegacy(id: String) {
        val legacy = legacySnapshot()
        val modelId = legacy.model.ifBlank { SettingsKeys.Defaults.MODEL }
        val config = ProviderConfig(
            id = id,
            displayName = id,
            apiUrl = legacy.apiUrl.ifBlank { SettingsKeys.Defaults.API_URL },
            protocol = "openai-completions",
            models = listOf(ProviderModel(id = modelId)),
        )
        dataStore.edit { prefs ->
            prefs[keyProvidersJson] = json.encodeToString(listOf(config))
            prefs[keyPrefKey(id)] = legacy.apiKey
            prefs[keyLegacyMigrated] = "true"
        }
    }

    /** 一次性读取 providers（无流订阅场景）。 */
    private suspend fun providersOnce(): List<ProviderConfig> = providers()

    companion object {
        /** key 派生键前缀——备份白名单据此把 provider key 归到 CREDENTIALS。 */
        const val KEY_PREFIX = "provider_key_"
    }
}

/** 一个 provider 的非 key 配置（key 单独存派生键）。 */
/** 请求兼容开关（按 pi-ai 固化 catalog 的有限 compat 字段，不运行时解析 schema）。 */
@Serializable
data class ProviderCompat(
    val supportsDeveloperRole: Boolean? = null,
    val supportsReasoningEffort: Boolean? = null,
    val maxTokensField: String? = null,
    val thinkingFormat: String? = null,
    /** chat-template/baseten 的模板参数字典（原始 JSON，键→$var 或固定值）。 */
    val chatTemplateArgs: kotlinx.serialization.json.JsonObject? = null,
    val chatTemplateKwargs: kotlinx.serialization.json.JsonObject? = null,
    /** 思考预算顶层字段名（如 thinking_token_budget）；null=不发预算。 */
    val thinkingTokenBudgetField: String? = null,
    /** OpenRouter 路由偏好（原始 JSON）。 */
    val openRouterRouting: kotlinx.serialization.json.JsonElement? = null,
) {
    companion object {
        /** pi-ai 固化 schema 的有限选项（与 catalog 数据同口径）。 */
        val MAX_TOKENS_FIELDS = listOf("max_tokens", "max_completion_tokens")
        val THINKING_FORMATS = listOf("openai", "deepseek", "qwen", "zai", "ant-ling", "baseten", "openrouter", "together")
    }
}

@Serializable
data class ProviderConfig(
    val id: String,
    val displayName: String = id,
    val apiUrl: String = "",
    /** openai-completions / openai-responses / anthropic-messages / google-generative-ai。 */
    val protocol: String = com.meapet.mobile.client.model.ProtocolKind.OPENAI_COMPLETIONS.wire,
    val models: List<ProviderModel> = emptyList(),
    /** 来自哪个内置供应商预设（null = 自定义 API 端点）。 */
    val presetId: String? = null,
    /** 请求兼容开关（按 pi-ai 固化 schema）。 */
    val compat: ProviderCompat? = null,
)

/** provider 下的一个模型条目（模型逐项字段）。 */
@Serializable
data class ProviderModel(
    val id: String,
    val displayName: String? = null,
    val contextWindow: Int? = null,
    val maxOutput: Int? = null,
    val inputText: Boolean = true,
    // 对齐 dsh 路由 defaultInput=[text,image]：新模型默认两种都选，文本可直接取消（剩图片）
    val inputImage: Boolean = true,
    /** 是否思考（dsh reasoning）。 */
    val reasoning: Boolean = false,
    /** 推理档位：档位名→发送值；null=不声明(继承/不思考)，空串值=发送时等于档位名。 */
    val reasoningEfforts: Map<String, String>? = null,
    /** model 级 compat（pi-ai/DSH 语义：同 provider 下不同模型思考格式可不同）。 */
    val compat: ProviderCompat? = null,
)
