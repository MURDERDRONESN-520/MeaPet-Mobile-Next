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

package com.meapet.mobile.ui.screen.settings

import androidx.compose.foundation.clickable
import androidx.compose.ui.Alignment
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.ArrowDropUp
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Menu
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectDragGestures
import kotlin.math.abs
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import com.meapet.mobile.R
import com.meapet.mobile.ui.onboarding.TourStep
import com.meapet.mobile.ui.onboarding.tourHole
import com.meapet.mobile.settings.ProviderConfig
import com.meapet.mobile.settings.ProviderModel
import com.meapet.mobile.viewmodel.SettingsViewModel
import kotlinx.coroutines.launch

/**
 * 供应商页（multi-provider）。抄 dsh 0.2.3-alpha.2 web 模型页，手机端 Compose 形态。
 *
 * 功能对齐 harness：多 provider 卡片列表 + 增删改；模型逐项字段（id/显示名/上下文窗口/
 * 最大输出）；图片输入模态；compat 请求开关；显示名可编辑（清空=取消设置）；门控创建。
 * 与 `/provider` 命令共享 ProviderStore 内核（present 层的两种入口）。
 */
@Composable
internal fun ProviderPage(viewModel: SettingsViewModel, local: SettingsLocalState, darkTheme: Boolean) {
    val scope = rememberCoroutineScope()
    val store = viewModel.containerProviderStore

    var providers by remember { mutableStateOf<List<ProviderConfig>>(emptyList()) }
    LaunchedEffect(Unit) { store.providersFlow.collect { providers = it } }

    var showAddDialog by remember { mutableStateOf(false) }
    var editingId by remember { mutableStateOf<String?>(null) }

    Column(modifier = Modifier.fillMaxWidth()) {
        Text(
            stringResource(R.string.provider_page_title),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
        )
        Text(
            stringResource(R.string.provider_page_subtitle),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(8.dp))

        if (providers.isEmpty()) {
            Text(
                stringResource(R.string.provider_page_empty),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(8.dp))
        }

        // 用普通 Column：本页被 SettingsScreen 的 verticalScroll 包着，嵌套 LazyColumn 会抛
        // "Nesting scrollable in the same direction" 直接闪退（真机 2026-11-28 实测撞到）。
        // provider 数量少，无需 lazy。
        Column(modifier = Modifier.fillMaxWidth()) {
            providers.forEach { provider ->
                ProviderCard(
                    provider = provider,
                    tourTarget = provider.id.equals("nvidia", ignoreCase = true),
                    onEdit = {
                        // 新手引导：用户真的点开了英伟达的卡才推进到填 Key
                        if (provider.id.equals("nvidia", ignoreCase = true)) {
                            com.meapet.mobile.ui.onboarding.OnboardingTour.advanceIfAt(
                                com.meapet.mobile.ui.onboarding.TourStep.PROVIDER_CARD
                            )
                        }
                        editingId = provider.id
                    },
                    onDelete = {
                        scope.launch {
                            store.removeProvider(provider.id)
                            viewModel.reloadApiClient()
                        }
                    },
                )
                Spacer(Modifier.height(8.dp))
            }
        }

        OutlinedButton(
            onClick = {
                // 新手引导：用户真的点了「添加服务」才推进到选预设
                com.meapet.mobile.ui.onboarding.OnboardingTour.advanceIfAt(
                    com.meapet.mobile.ui.onboarding.TourStep.PROVIDER_ADD
                )
                showAddDialog = true
            },
            // 新引导：点「添加服务」进弹窗选英伟达 → 创建 → 开卡 → 填 Key。
            // 弹窗内的选预设/创建两步坐标不可靠，锚点沿用本按钮；开卡/填 Key 锚点在卡片上。
            modifier = Modifier.fillMaxWidth()
                .tourHole(TourStep.PROVIDER_ADD)
                .tourHole(TourStep.PROVIDER_PRESET)
                .tourHole(TourStep.PROVIDER_CREATE),
        ) {
            Icon(Icons.Filled.Add, contentDescription = null)
            Spacer(Modifier.width(4.dp))
            Text(stringResource(R.string.provider_page_add))
        }

        // 请求参数（从旧 ModelParamsSection 搬来，聊天请求仍读这些值）
        Spacer(Modifier.height(12.dp))
        Text(stringResource(R.string.provider_page_params), fontWeight = FontWeight.SemiBold)
        ParamLabelWithHelp(
            label = stringResource(R.string.settings_param_temperature_fmt, local.temperature),
            helpTitle = stringResource(R.string.settings_param_temperature_help_title),
            helpText = stringResource(R.string.settings_param_temperature_help)
        )
        androidx.compose.material3.Slider(
            value = local.temperature,
            onValueChange = { local.temperature = it },
            onValueChangeFinished = { viewModel.updateTemperature(local.temperature.toDouble()) },
            valueRange = TEMPERATURE_RANGE,
            steps = TEMPERATURE_STEPS,
            modifier = Modifier.fillMaxWidth(),
            colors = androidx.compose.material3.SliderDefaults.colors(
                inactiveTrackColor = sliderTrackColor(darkTheme)
            )
        )
        Spacer(Modifier.height(8.dp))
        Text(
            stringResource(R.string.settings_param_max_tokens_fmt, local.maxTokens.toInt()),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        androidx.compose.material3.Slider(
            value = local.maxTokens,
            onValueChange = { local.maxTokens = it },
            onValueChangeFinished = { viewModel.updateMaxTokens(local.maxTokens.toInt()) },
            valueRange = MAX_TOKENS_RANGE,
            steps = MAX_TOKENS_STEPS,
            modifier = Modifier.fillMaxWidth(),
            colors = androidx.compose.material3.SliderDefaults.colors(
                inactiveTrackColor = sliderTrackColor(darkTheme)
            )
        )
    }

    if (showAddDialog) {
        AddProviderDialog(
            existingIds = providers.map { it.id },
            viewModel = viewModel,
            catalog = viewModel.containerModelCatalog,
            onDismiss = { showAddDialog = false },
            onAdd = { config, key ->
                scope.launch {
                    store.addProvider(config)
                    if (key.isNotBlank()) store.setKey(config.id, key)
                    viewModel.reloadApiClient()
                }
                showAddDialog = false
            },
        )
    }

    editingId?.let { id ->
        providers.firstOrNull { it.id == id }?.let { provider ->
            EditProviderDialog(
                provider = provider,
                viewModel = viewModel,
                onDismiss = { editingId = null },
                onSave = { updated, key ->
                    scope.launch {
                        store.updateProvider(id) { updated }
                        if (key.isNotBlank()) store.setKey(id, key)
                        viewModel.reloadApiClient()
                    }
                    editingId = null
                },
            )
        }
    }
}

@Composable
private fun ProviderCard(
    provider: ProviderConfig,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    /** 引导「打开英伟达的卡」只框住这一张（新引导锚点）。 */
    tourTarget: Boolean = false,
) {
    Card(modifier = Modifier.fillMaxWidth().clickable(onClick = onEdit)
        .then(if (tourTarget) Modifier.tourHole(TourStep.PROVIDER_CARD) else Modifier)) {
        Column(Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(provider.displayName.ifBlank { provider.id }, fontWeight = FontWeight.SemiBold)
                    Text(provider.id, style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                IconButton(onClick = onDelete) {
                    Icon(Icons.Filled.Delete, contentDescription = stringResource(R.string.provider_page_delete))
                }
            }
            Text("${provider.protocol} · ${provider.apiUrl}", style = MaterialTheme.typography.bodySmall)
            Text(
                stringResource(R.string.provider_page_model_count, provider.models.size),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** DSH CustomProviderCard 的 route id 规则：字母开头，后续字母数字/连字符（避 credential 引用以数字开头）。 */
private val ROUTE_PATTERN = Regex("^[a-z][a-z0-9]*(?:-[a-z0-9]+)*\$")
private val PROTOCOL_CHOICES = listOf(
    "openai-completions" to "OpenAI Chat",
    "openai-responses" to "OpenAI Responses",
    "anthropic-messages" to "Anthropic",
    "google-generative-ai" to "Gemini",
)

private fun isHttpUrl(value: String): Boolean =
    try {
        val p = java.net.URI(value).scheme
        p == "http" || p == "https"
    } catch (_: Exception) { false }

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AddProviderDialog(
    existingIds: List<String>,
    viewModel: com.meapet.mobile.viewmodel.SettingsViewModel,
    catalog: com.meapet.mobile.settings.ModelCatalog,
    onDismiss: () -> Unit,
    onAdd: (ProviderConfig, String) -> Unit,
) {
    // 对齐 dsh：添加先分「内置供应商预设」/「自定义 API 端点」两路
    var usePreset by remember { mutableStateOf(true) }
    var presetId by remember { mutableStateOf<String?>(null) }
    // 自定义表单（对齐 dsh CustomProviderCard 全字段）
    var id by remember { mutableStateOf("") }
    var displayName by remember { mutableStateOf("") }
    var url by remember { mutableStateOf("") }
    var protocol by remember { mutableStateOf(PROTOCOL_CHOICES[0].first) }
    var key by remember { mutableStateOf("") }
    var keyVisibleLocal by remember { mutableStateOf(false) }
    var customModels by remember { mutableStateOf<List<ProviderModel>>(emptyList()) }
    // 内置预设的模型快照：创建 provider 时从 catalog 派生全部模型。
    // 这里不展示模型列表（添加弹窗只选供应商），仅作为创建入参与可创建判断。
    // keyed remember：presetId 变化时同步重建，不经过 LaunchedEffect——
    // 原 effect 异步赋值在切换预设时会让界面先拿旧 preset 的 N 张卡重组一次造成卡顿。
    val selectedPresetForModels = presetId?.let { catalog.preset(it) }
    var presetModels: List<ProviderModel> by remember(presetId) {
        mutableStateOf<List<ProviderModel>>(
            selectedPresetForModels?.models?.map { m ->
                ProviderModel(id = m.id, displayName = m.name, contextWindow = m.context,
                    maxOutput = m.output, inputText = m.input.contains("text"),
                    inputImage = m.input.contains("image") || m.input.isEmpty(),
                    reasoning = m.reasoning, reasoningEfforts = m.efforts, compat = m.compat)
            } ?: emptyList()
        )
    }
    // 新手引导：用户真的选了英伟达预设才推进（选别的预设不推进）
    androidx.compose.runtime.LaunchedEffect(presetId) {
        if (presetId.equals("nvidia", ignoreCase = true)) {
            com.meapet.mobile.ui.onboarding.OnboardingTour.advanceIfAt(
                com.meapet.mobile.ui.onboarding.TourStep.PROVIDER_PRESET
            )
        }
    }
    // 获取可用模型（对齐 DSH ModelListEditor 的 fetchModels）
    var fetchBusy by remember { mutableStateOf(false) }
    var fetchError by remember { mutableStateOf<String?>(null) }
    val addScope = rememberCoroutineScope()

    val selectedPreset = presetId?.let { catalog.preset(it) }
    // 字段级校验（dsh 风格：每个错误点名自己的字段，不一锅端）
    val idInvalid = id.isNotEmpty() && !ROUTE_PATTERN.matches(id)
    val idTaken = id in existingIds
    val urlInvalid = url.isNotEmpty() && !isHttpUrl(url.trim())
    val needsKey = protocol == "google-generative-ai" // dsh protocolNeedsKey: Gemini 必填
    val keyInvalid = needsKey && key.isBlank()
    val customReady = id.isNotEmpty() && !idInvalid && !idTaken &&
        url.isNotBlank() && !urlInvalid && customModels.isNotEmpty() && customModels.all { it.id.isNotBlank() } &&
        !keyInvalid
    val canCreate = if (usePreset) selectedPreset != null && presetModels.isNotEmpty() else customReady

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.provider_page_add)) },
        text = {
            Column(modifier = Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(usePreset, { usePreset = it })
                    Text(stringResource(R.string.provider_page_add_preset))
                    Spacer(Modifier.width(8.dp))
                    Checkbox(!usePreset, { usePreset = !it })
                    Text(stringResource(R.string.provider_page_add_custom))
                }
                Spacer(Modifier.height(8.dp))
                if (usePreset) {
                    Text(stringResource(R.string.provider_page_preset_list),
                        style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    // 列表本体是一个独立块；引导提示放在块外、其下侧，视觉上不属于列表项。
                    Column {
                        catalog.presets().forEach { p ->
                            // 照抄模型卡「输入类型勾选」的写法：onCheckedChange 直接挂在 Checkbox 上。
                            // 此前用 Row.clickable + Checkbox(onCheckedChange=null) 由整行代处理，
                            // 点击有很长延迟；改成 Checkbox 自己处理即无延迟。
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Checkbox(presetId == p.id, onCheckedChange = { if (it) presetId = p.id })
                                Column(Modifier.weight(1f)) {
                                    Text(p.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    // 内置供应商 name 常与 id 相同（如 amazon-bedrock）——只在两者不同时
                                    // 才补一行 id，避免同一名称显示两次。
                                    if (p.id != p.name) {
                                        Text(p.id, style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                }
                            }
                        }
                    }
                    if (selectedPreset != null) {
                        Text(stringResource(R.string.provider_page_preset_summary,
                            selectedPreset.baseUrl, selectedPreset.protocols.firstOrNull() ?: "", selectedPreset.models.size),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                } else {
                    OutlinedTextField(id, { id = it.trim() },
                        label = { Text(stringResource(R.string.provider_page_id)) },
                        placeholder = { Text("acme-gateway") },
                        singleLine = true, isError = idInvalid || idTaken, modifier = Modifier.fillMaxWidth())
                    if (idInvalid) Text(stringResource(R.string.provider_page_id_invalid),
                        color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    if (idTaken) Text(stringResource(R.string.provider_page_id_exists),
                        color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)

                    OutlinedTextField(displayName, { displayName = it },
                        label = { Text(stringResource(R.string.provider_page_display_name)) },
                        placeholder = { Text(id.ifBlank { stringResource(R.string.provider_page_display_name) }) },
                        singleLine = true, modifier = Modifier.fillMaxWidth())

                    OutlinedTextField(url, { url = it.trim() },
                        label = { Text(stringResource(R.string.provider_page_url)) },
                        placeholder = { Text("https://api.example.com/v1") },
                        singleLine = true, isError = urlInvalid, modifier = Modifier.fillMaxWidth())
                    if (urlInvalid) Text(stringResource(R.string.provider_page_url_invalid),
                        color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)

                    // 协议选择（dsh 用 select；手机端用一排可点标签，选中高亮）
                    Text(stringResource(R.string.provider_page_protocol), style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    // FlowRow 自动换行（同 13f6662 档位行修复）：四协议标签不挤出屏幕
                    FlowRow(modifier = Modifier.fillMaxWidth().padding(start = 8.dp)) {
                        PROTOCOL_CHOICES.forEach { (wire, label) ->
                            Text(
                                label,
                                style = MaterialTheme.typography.labelSmall,
                                color = if (protocol == wire) MaterialTheme.colorScheme.primary
                                    else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(end = 10.dp).clickable { protocol = wire },
                            )
                        }
                    }

                    OutlinedTextField(key, { key = it },
                        label = { Text(stringResource(R.string.provider_page_key)) },
                        singleLine = true, isError = keyInvalid, modifier = Modifier.fillMaxWidth(),
                        visualTransformation = if (keyVisibleLocal) VisualTransformation.None else PasswordVisualTransformation(),
                        trailingIcon = {
                            TextButton(onClick = { keyVisibleLocal = !keyVisibleLocal }) {
                                Text(stringResource(if (keyVisibleLocal) R.string.settings_web_search_hide
                                    else R.string.settings_web_search_show))
                            }
                        },
                    )
                    if (keyInvalid) Text(stringResource(R.string.provider_page_key_required),
                        color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)

                    // 复用编辑卡同一套模型区（dsh ModelListEditor）：拖拽/展开/删/档位/探测全都有
                    ModelListSection(
                        models = customModels,
                        onModelsChange = { customModels = it },
                        catalog = catalog,
                        probeTarget = url.trim() to key.trim(),
                        keyRequired = protocol == "google-generative-ai",
                        // probeTarget = url to key：首参是 url、次参是 key（勿接反）
                        onFetch = { u, k, ok, err ->
                            viewModel.fetchProviderModelIds(apiKey = k, apiUrl = u, onResult = ok, onError = err)
                        },
                    )
                }
            }
        },
        // 提示独占一行，取消/创建两个按钮放在提示的下一行（都在底部按钮区，不随列表滚动）。
        // 两个按钮必须塞进同一个 slot 才能同处一行——Material3 AlertDialog 的 confirm/dismiss
        // 是两个独立 slot，分开放会一左一右，没法排到提示下方同一行。
        confirmButton = {},
        dismissButton = {
            Column(Modifier.fillMaxWidth()) {
                if (usePreset) {
                    Text(stringResource(R.string.provider_page_preset_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(8.dp))
                }
                Row(Modifier.fillMaxWidth()) {
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = onDismiss) { Text(stringResource(R.string.provider_page_cancel)) }
                    Spacer(Modifier.width(8.dp))
                    TextButton(onClick = {
                        // 新手引导：创建成功才推进到「打开英伟达的卡」
                        com.meapet.mobile.ui.onboarding.OnboardingTour.advanceIfAt(
                            com.meapet.mobile.ui.onboarding.TourStep.PROVIDER_CREATE
                        )
                        if (usePreset && selectedPreset != null) {
                            onAdd(ProviderConfig(id = selectedPreset.id, displayName = selectedPreset.id,
                                apiUrl = selectedPreset.baseUrl,
                                protocol = selectedPreset.protocols.firstOrNull() ?: "openai-completions",
                                models = presetModels, presetId = selectedPreset.id, compat = selectedPreset.compat), "")
                        } else {
                            // 自定义：id 永久、显示名回退 id、协议用户选、key 单独写
                            onAdd(ProviderConfig(id = id, displayName = displayName.ifBlank { id }, apiUrl = url.trim(),
                                protocol = protocol, models = customModels, presetId = null), key.trim())
                        }
                    }, enabled = canCreate) { Text(stringResource(R.string.provider_page_create)) }
                }
            }
        },
    )
}

/** 编辑 provider：显示名（清空=取消设置→回退 id）、key、模型列表（逐项字段+图片模态+compat）。 */
@Composable
private fun EditProviderDialog(
    provider: ProviderConfig,
    viewModel: SettingsViewModel,
    onDismiss: () -> Unit,
    onSave: (ProviderConfig, String) -> Unit,
) {
    var displayName by remember { mutableStateOf(provider.displayName) }
    var compat by remember { mutableStateOf(provider.compat ?: com.meapet.mobile.settings.ProviderCompat()) }
    var models by remember { mutableStateOf(provider.models) }
    var expandedIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    // 拖拽排序视觉态（对齐 dsh）：拖动行 index + 放置目标 (index, before?)
    var draggingIndex by remember { mutableStateOf<Int?>(null) }
    var dropTarget by remember { mutableStateOf<Pair<Int, Boolean>?>(null) }
    // 抄回老设置页的「显示/隐藏」：key 内存快照回显（可切换显示，用户据此确认是否已填），
    // 默认隐藏（PasswordVisualTransformation）。保存时只写回，不裸奔日志/UI。
    var key by remember { mutableStateOf(viewModel.containerProviderStore.keyFor(provider.id)) }
    var keyVisible by remember { mutableStateOf(false) }
    // 「获取模型列表」状态
    var fetching by remember { mutableStateOf(false) }
    var fetchedCandidates by remember { mutableStateOf<List<com.meapet.mobile.client.model.DiscoveredModel>?>(null) }
    var fetchError by remember { mutableStateOf<String?>(null) }
    var fetchQuery by remember { mutableStateOf("") }
    val fetchScope = rememberCoroutineScope()

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.provider_page_edit_title, provider.id)) },
        text = {
            // 编辑卡内容（显示名/key/多模型行）可能超出一屏，必须可上下滚动，
            // 否则新添加的模型会被遮挡。Dialog 不在 SettingsScreen 的 verticalScroll 内，
            // 这里用 Column + verticalScroll 安全（不用 LazyColumn 避免嵌套同向滚动闪退）。
            Column(
                modifier = Modifier
                    .heightIn(max = 420.dp)
                    .verticalScroll(rememberScrollState())
            ) {
                OutlinedTextField(displayName, { displayName = it },
                    label = { Text(stringResource(R.string.provider_page_display_name)) },
                    singleLine = true, modifier = Modifier.fillMaxWidth())
                Text(stringResource(R.string.provider_page_display_name_hint),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                // Provider ID 永久不可改：只读展示，改名须「新建 + 删旧」（dsh/harness 语义）
                OutlinedTextField(
                    provider.id, {},
                    label = { Text(stringResource(R.string.provider_page_id_readonly)) },
                    singleLine = true, enabled = false, modifier = Modifier.fillMaxWidth(),
                )
                Text(stringResource(R.string.provider_page_id_readonly_hint),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                OutlinedTextField(
                    key, { v ->
                        key = v
                        // 新手引导：用户真的填了 Key 才推进（空输入不推进）
                        if (v.isNotBlank() && provider.id.equals("nvidia", ignoreCase = true)) {
                            com.meapet.mobile.ui.onboarding.OnboardingTour.advanceIfAt(
                                com.meapet.mobile.ui.onboarding.TourStep.PROVIDER_KEY
                            )
                        }
                    },
                    label = { Text(stringResource(R.string.provider_page_key)) },
                    singleLine = true, modifier = Modifier.fillMaxWidth(),
                    visualTransformation = if (keyVisible) VisualTransformation.None
                        else PasswordVisualTransformation(),
                    trailingIcon = {
                        TextButton(onClick = { keyVisible = !keyVisible }) {
                            Text(stringResource(if (keyVisible) R.string.settings_web_search_hide
                                else R.string.settings_web_search_show))
                        }
                    },
                )
                Spacer(Modifier.height(8.dp))
                // 请求兼容开关（supportsDeveloperRole/supportsReasoningEffort/maxTokensField/thinkingFormat）
                // 全部是 DSH catalog/config 层的元数据（model 级 compat 可覆盖 route 级），
                // 供应商编辑 UI 不暴露——不显示（不是置灰）。
                // 供应商 ID 例外：/model 命令会用到，才保留显示。
                Spacer(Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(stringResource(R.string.provider_page_models), fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.weight(1f))
                    TextButton(
                        enabled = !fetching,
                        onClick = {
                            fetchError = null
                            fetching = true
                            fetchScope.launch {
                                // 优先用表单新填的 key，没填则用已存密钥（只写不回显，拉取时现读）
                                val effectiveKey = key.ifBlank { viewModel.containerProviderStore.getKey(provider.id) }
                                viewModel.fetchProviderModelIds(
                                    apiKey = effectiveKey,
                                    apiUrl = provider.apiUrl,
                                    onResult = { list -> fetchedCandidates = list; fetching = false },
                                    onError = { msg -> fetchError = msg; fetching = false },
                                    providerId = provider.id, // 内置 provider 从 catalog 预填，不发包
                                )
                            }
                        },
                    ) { Text(if (fetching) stringResource(R.string.provider_page_fetching) else stringResource(R.string.provider_page_fetch_models)) }
                }
                fetchError?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                models.forEachIndexed { index, model ->
                    ModelRow(
                        model = model,
                        expanded = model.id in expandedIds,
                        dragging = draggingIndex == index,
                        dropEdge = run {
                            val dt = dropTarget
                            when {
                                dt != null && dt.first == index && dt.second -> DropEdge.BEFORE
                                dt != null && dt.first == index && !dt.second -> DropEdge.AFTER
                                else -> null
                            }
                        },
                        onDragStart = { draggingIndex = index },
                        onDragMove = { dy ->
                            // 越过半个行高就锁定相邻行；before=指针在上半(插到该行前)，after=下半
                            val rowH = 72f
                            val delta = (dy / rowH).toInt()
                            val target = (index + delta).coerceIn(0, models.lastIndex)
                            dropTarget = if (target == index) null else target to (delta < 0)
                        },
                        onDragEnd = {
                            dropTarget?.let { (target, _) ->
                                if (target != index) {
                                    val mut = models.toMutableList()
                                    val moved = mut.removeAt(index)
                                    mut.add(target, moved)
                                    models = mut
                                }
                            }
                            draggingIndex = null
                            dropTarget = null
                        },
                        onEdit = { updated -> models = models.map { if (it.id == model.id) updated else it } },
                        onToggleExpand = {
                            expandedIds = if (model.id in expandedIds) expandedIds - model.id else expandedIds + model.id
                        },
                        onDelete = { models = models.filterNot { it.id == model.id } },
                    )
                    Spacer(Modifier.height(4.dp))
                }
                OutlinedButton(onClick = {
                    models = models + ProviderModel(id = "new-model-${models.size}")
                }) { Text(stringResource(R.string.provider_page_add_model)) }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                onSave(provider.copy(displayName = displayName.trim().ifBlank { provider.id }, models = models,
                    compat = compat), key.trim())
            }) { Text(stringResource(R.string.provider_page_save)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.provider_page_cancel)) } },
    )

    // 模型候选勾选框（dsh 探测模型语义）：已在本 provider 里的默认勾选；
    // 采纳时按 dsh adopt() 把端点披露的 name/contextWindow/maxTokens 填进模型卡（缺字段留默认），
    // 且只新增未存在的模型，不覆盖用户已填的容量字段。
    fetchedCandidates?.let { candidates ->
        val selected = remember(candidates) { mutableStateOf(models.map { it.id }.toSet()) }
        AlertDialog(
            onDismissRequest = { fetchedCandidates = null },
            title = { Text(stringResource(R.string.provider_page_pick_models_title)) },
            text = {
                Column(modifier = Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                    OutlinedTextField(
                        fetchQuery, { fetchQuery = it },
                        label = { Text(stringResource(R.string.provider_page_pick_search)) },
                        singleLine = true, modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(Modifier.height(8.dp))
                    candidates.filter {
                        it.id.contains(fetchQuery, ignoreCase = true) ||
                            it.name?.contains(fetchQuery, ignoreCase = true) == true
                    }.forEach { candidate ->
                        val isChecked = candidate.id in selected.value
                        // 整行可点击勾选/取消（checkbox 设只读，由行统一处理，避免双重切换）
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth().clickable {
                                selected.value = if (isChecked) selected.value - candidate.id else selected.value + candidate.id
                            },
                        ) {
                            Checkbox(checked = isChecked, onCheckedChange = null)
                            val name = candidate.name
                            // 限宽 + 单行省略号：过长名称只显示能容纳的部分，末尾 …
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    name ?: candidate.id,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                // name 回退 id 时不再重复显示 id（避免同一行出现两次 id）
                                if (name != null && name != candidate.id) {
                                    Text(
                                        candidate.id,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val existing = models.map { it.id }.toSet()
                    val byId = candidates.associateBy { it.id }
                    // dsh adopt() 语义：端点披露多少填多少，缺字段用 ProviderModel 默认
                    val catalog = viewModel.containerModelCatalog
                    val added = selected.value.filterNot { it in existing }.map { id ->
                        val c = byId.getValue(id)
                        // dsh 语义：内置 catalog（models.dev）优先——它披露 name/容量/input；
                        // 端点披露的补 catalog 缺失（如 catalog 未收录的新模型）。
                        // 按 provider 分组查（同一 model id 在不同 provider 下数据不同）
                        val entry = catalog.lookup(provider.id, id) ?: catalog.lookup(id)
                        ProviderModel(
                            id = id,
                            displayName = entry?.name ?: c.name,
                            contextWindow = entry?.context ?: c.contextWindow,
                            maxOutput = entry?.output ?: c.maxTokens,
                            inputText = entry?.input?.contains("text") ?: true,
                            inputImage = entry?.input?.contains("image") ?: true,
                            reasoning = entry?.reasoning ?: false,
                            reasoningEfforts = entry?.efforts,
                            compat = entry?.compat,
                        )
                    }
                    models = models + added
                    fetchedCandidates = null
                }) { Text(stringResource(R.string.provider_page_pick_confirm)) }
            },
            dismissButton = { TextButton(onClick = { fetchedCandidates = null }) { Text(stringResource(R.string.provider_page_cancel)) } },
        )
    }
}

/** 模型行（对齐 dsh ModelRow）：拖动手柄排序 + 双名称(id/显示名) + 展开高级字段 + 删除。 */
private enum class DropEdge { BEFORE, AFTER }

/**
 * 模型列表编辑区（对齐 dsh ModelListEditor）——**添加服务与编辑供应商共用**。
 * 内含：获取可用模型按钮、逐行 ModelRow（拖拽排序 + 展开字段 + 删）、添加模型按钮。
 * 拖拽/展开等局部状态随组件走，两个调用方无需各自维护。
 */
@Composable
private fun ModelListSection(
    models: List<ProviderModel>,
    onModelsChange: (List<ProviderModel>) -> Unit,
    /** 内置 catalog：探测结果按 model id 补全 input/reasoning/efforts（dsh resolveModelInfo 语义）。 */
    catalog: com.meapet.mobile.settings.ModelCatalog? = null,
    /** 探测端点；null=不显示"获取可用模型"（预设添加时无需探测）。 */
    probeTarget: Pair<String, String>? = null,
    /** 协议是否必须 key（dsh protocolNeedsKey：仅 Gemini）——决定是否因 key 空禁用探测。 */
    keyRequired: Boolean = false,
    onFetch: ((String, String, (List<com.meapet.mobile.client.model.DiscoveredModel>) -> Unit, (String) -> Unit) -> Unit)? = null,
) {
    var expandedIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var draggingIndex by remember { mutableStateOf<Int?>(null) }
    var dropTarget by remember { mutableStateOf<Pair<Int, Boolean>?>(null) }
    var fetchBusy by remember { mutableStateOf(false) }
    var fetchError by remember { mutableStateOf<String?>(null) }

    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Text(stringResource(R.string.provider_page_models), fontWeight = FontWeight.SemiBold,
            modifier = Modifier.weight(1f))
        if (probeTarget != null && onFetch != null) {
            TextButton(
                onClick = {
                    fetchBusy = true
                    fetchError = null
                    onFetch(probeTarget.first, probeTarget.second,
                        { found ->
                            val existing = models.map { it.id }.toSet()
                            // dsh：探测结果的 name/容量 + catalog 按 id 补全 input/推理能力（resolveModelInfo 语义）
                            onModelsChange(models + found.map { d ->
                                val cat = catalog?.lookup(d.id) // 跨 provider 按 model id 查
                                ProviderModel(
                                    id = d.id,
                                    // catalog 的名字更准（端点常只回 id 当 name），优先 catalog
                                    displayName = cat?.name ?: d.name,
                                    contextWindow = d.contextWindow ?: cat?.context,
                                    maxOutput = d.maxTokens ?: cat?.output,
                                    inputText = cat?.input?.contains("text") ?: true,
                                    inputImage = cat?.input?.contains("image") ?: true,
                                    reasoning = cat?.reasoning ?: false,
                                    reasoningEfforts = cat?.efforts,
                                    compat = cat?.compat,
                                )
                            }.filterNot { it.id in existing })
                            fetchBusy = false
                        },
                        { msg -> fetchError = msg; fetchBusy = false },
                    )
                },
                // dsh：只有必填 key 的协议（Gemini）才因 key 空禁用；其余协议允许空 key 探测（ambient/OAuth）
                enabled = probeTarget.first.isNotBlank() && (!keyRequired || probeTarget.second.isNotBlank()) && !fetchBusy,
            ) { Text(if (fetchBusy) stringResource(R.string.provider_page_fetching)
                else stringResource(R.string.provider_page_fetch_models)) }
        }
    }
    fetchError?.let {
        Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
    }
    // 用普通 Column：本段被外层 verticalScroll 包着，嵌套同向 LazyColumn 会闪退
    // （见 ProviderPage 其他段落的既有踩坑注释）。添加弹窗已不展示模型列表，
    // 勾选延迟的根因（193 张卡全量组合）随列表移除消失，供应商卡保持原样。
    models.forEachIndexed { index, model ->
        ModelRow(
            model = model,
            expanded = model.id in expandedIds,
            dragging = draggingIndex == index,
            dropEdge = run {
                val dt = dropTarget
                when {
                    dt != null && dt.first == index && dt.second -> DropEdge.BEFORE
                    dt != null && dt.first == index && !dt.second -> DropEdge.AFTER
                    else -> null
                }
            },
            onDragStart = { draggingIndex = index },
            onDragMove = { dy ->
                val rowH = 72f
                val delta = (dy / rowH).toInt()
                val target = (index + delta).coerceIn(0, models.lastIndex)
                dropTarget = if (target == index) null else target to (delta < 0)
            },
            onDragEnd = {
                dropTarget?.let { (target, _) ->
                    if (target != index) {
                        val mut = models.toMutableList()
                        val moved = mut.removeAt(index)
                        mut.add(target, moved)
                        onModelsChange(mut)
                    }
                }
                draggingIndex = null
                dropTarget = null
            },
            onEdit = { updated -> onModelsChange(models.map { if (it.id == model.id) updated else it }) },
            onToggleExpand = {
                expandedIds = if (model.id in expandedIds) expandedIds - model.id else expandedIds + model.id
            },
            onDelete = { onModelsChange(models.filterNot { it.id == model.id }) },
        )
        Spacer(Modifier.height(4.dp))
    }
    OutlinedButton(onClick = {
        onModelsChange(models + ProviderModel(id = "new-model-${models.size}"))
    }) { Text(stringResource(R.string.provider_page_add_model)) }
}

@Composable
private fun ModelRow(
    model: ProviderModel,
    expanded: Boolean,
    /** 正被拖动（半透明 + 跟手偏移，对齐 dsh data-dragging）。 */
    dragging: Boolean = false,
    /** 放置目标边缘（斜纹细线提示，对齐 dsh data-drop-target）。 */
    dropEdge: DropEdge? = null,
    onDragStart: () -> Unit = {},
    onDragMove: (Float) -> Unit = {},
    onDragEnd: () -> Unit = {},
    onEdit: (ProviderModel) -> Unit,
    onToggleExpand: () -> Unit,
    onDelete: () -> Unit,
) {
    var dragY by remember { mutableStateOf(0f) }
    val accent = MaterialTheme.colorScheme.primary
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .graphicsLayer {
                alpha = if (dragging) 0.5f else 1f
                translationY = if (dragging) dragY else 0f
            }
            // 斜纹细线：对齐 dsh 的 55°/125° 斑马线，画在目标行的上/下边缘
            .drawBehind {
                val edgeY = when (dropEdge) {
                    DropEdge.BEFORE -> 0f
                    DropEdge.AFTER -> size.height
                    null -> return@drawBehind
                }
                val step = 7f
                var x = -size.height
                while (x < size.width) {
                    drawLine(accent, Offset(x, edgeY + 6f), Offset(x + 6f, edgeY), strokeWidth = 1.5f)
                    drawLine(accent, Offset(x, edgeY), Offset(x + 6f, edgeY + 6f), strokeWidth = 1.5f)
                    x += step
                }
            }
    ) {
        Column(Modifier.padding(8.dp)) {
            // 折叠行：手柄 / id / 展开 / 删除 / 显示名（双名称）
            Row(verticalAlignment = Alignment.CenterVertically) {
                // 拖动手柄：跟手偏移 + 细线提示（对齐 dsh 的 HTML5 drag 语义）
                Icon(
                    Icons.Filled.Menu,
                    contentDescription = stringResource(R.string.provider_page_model_drag),
                    modifier = Modifier
                        .size(24.dp)
                        .pointerInput(Unit) {
                            detectDragGestures(
                                onDragStart = { dragY = 0f; onDragStart() },
                                onDragEnd = { dragY = 0f; onDragEnd() },
                                onDragCancel = { dragY = 0f; onDragEnd() },
                            ) { _, drag ->
                                dragY += drag.y
                                onDragMove(dragY)
                            }
                        },
                )
                Spacer(Modifier.width(4.dp))
                OutlinedTextField(
                    model.id, { onEdit(model.copy(id = it.trim())) },
                    label = { Text(stringResource(R.string.provider_page_model_id)) },
                    singleLine = true, modifier = Modifier.weight(1f)
                )
                Spacer(Modifier.width(4.dp))
                IconButton(onClick = onToggleExpand) {
                    Icon(
                        if (expanded) Icons.Filled.KeyboardArrowDown else Icons.Filled.KeyboardArrowRight,
                        contentDescription = stringResource(R.string.provider_page_model_advanced)
                    )
                }
                IconButton(onClick = onDelete) {
                    Icon(Icons.Filled.Delete, contentDescription = stringResource(R.string.provider_page_delete_model))
                }
            }
            // 展开区：显示名 / 上下文窗口 / 最大输出 / 图片输入模态（手机屏小，非核心字段收起）
            if (expanded) {
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    model.displayName ?: "", { onEdit(model.copy(displayName = it.trim().ifBlank { null })) },
                    label = { Text(stringResource(R.string.provider_page_model_display)) },
                    singleLine = true, modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(4.dp))
                Row {
                    OutlinedTextField(
                        model.contextWindow?.toString() ?: "", { v ->
                            onEdit(model.copy(contextWindow = v.toIntOrNull()))
                        }, label = { Text(stringResource(R.string.provider_page_model_ctx)) },
                        singleLine = true, modifier = Modifier.weight(1f)
                    )
                    Spacer(Modifier.width(4.dp))
                    OutlinedTextField(
                        model.maxOutput?.toString() ?: "", { v ->
                            onEdit(model.copy(maxOutput = v.toIntOrNull()))
                        }, label = { Text(stringResource(R.string.provider_page_model_maxout)) },
                        singleLine = true, modifier = Modifier.weight(1f)
                    )
                }
                // 输入类型（对齐 dsh ModelInputTypes）：文本在前、图片在后，至少保留一种；
                // 唯一选中的那个不可取消（disabled），与 dsh 一致。
                Text(
                    stringResource(R.string.provider_page_model_input_types),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(
                        checked = model.inputText,
                        enabled = model.inputImage || !model.inputText, // 图片未选时文本是唯一，不可取消
                        onCheckedChange = { onEdit(model.copy(inputText = it)) },
                    )
                    Text(stringResource(R.string.provider_page_model_input_text))
                    Spacer(Modifier.width(12.dp))
                    Checkbox(
                        checked = model.inputImage,
                        enabled = model.inputText || !model.inputImage, // 文本未选时图片是唯一，不可取消
                        onCheckedChange = { onEdit(model.copy(inputImage = it)) },
                    )
                    Text(stringResource(R.string.provider_page_model_image))
                }
                // 推理等级（对齐 dsh ModelReasoningEfforts）
                ReasoningEffortsEditor(model) { onEdit(it) }
            }
        }
    }
}

/**
 * 推理等级编辑（对齐 dsh ModelReasoningEfforts）：开关 + 档位行(档位名/发送值/删除) + 添加档位。
 * 开关关 = reasoningEfforts=null（不声明、继承/不思考）；开 = 默认 off/low/medium/high。
 * 约束（dsh 校验）：每个档位的发送值非空（off 可空=发送时不带推理字段）；至少一个非 off 档。
 */
@Composable
private fun ReasoningEffortsEditor(model: ProviderModel, onEdit: (ProviderModel) -> Unit) {
    val enabled = model.reasoningEfforts != null
    val entries = model.reasoningEfforts?.toList() ?: emptyList()
    Spacer(Modifier.height(8.dp))
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Text(stringResource(R.string.provider_page_model_reasoning), modifier = Modifier.weight(1f))
        Switch(
            checked = enabled,
            onCheckedChange = { on ->
                onEdit(model.copy(
                    reasoning = on,
                    reasoningEfforts = if (on) mapOf("off" to "", "low" to "low", "medium" to "medium", "high" to "high")
                        else null,
                ))
            },
        )
    }
    if (!enabled) return

    val hasNonOff = entries.any { it.first != "off" }
    entries.forEachIndexed { index, (level, wire) ->
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            OutlinedTextField(
                level, { newLevel ->
                    val mut = model.reasoningEfforts!!.toMutableMap()
                    mut.remove(level)
                    mut[newLevel.trim()] = wire
                    onEdit(model.copy(reasoningEfforts = mut))
                },
                label = { Text(stringResource(R.string.provider_page_model_reasoning_level)) },
                singleLine = true, modifier = Modifier.weight(1f)
            )
            Spacer(Modifier.width(4.dp))
            OutlinedTextField(
                wire, { newWire ->
                    val mut = model.reasoningEfforts!!.toMutableMap()
                    mut[level] = newWire.trim()
                    onEdit(model.copy(reasoningEfforts = mut))
                },
                label = { Text(stringResource(R.string.provider_page_model_reasoning_value)) },
                singleLine = true, modifier = Modifier.weight(1f),
                enabled = level != "off",
            )
            IconButton(onClick = {
                val mut = model.reasoningEfforts!!.toMutableMap()
                mut.remove(level)
                onEdit(model.copy(reasoningEfforts = mut))
            }) {
                Icon(Icons.Filled.Delete, contentDescription = stringResource(R.string.provider_page_model_reasoning_remove))
            }
        }
    }
    val levels = listOf("off", "low", "medium", "high", "xhigh", "max", "minimal", "none")
    val unused = levels.firstOrNull { it !in model.reasoningEfforts!! }
    TextButton(
        onClick = {
            if (unused != null) {
                val mut = model.reasoningEfforts!!.toMutableMap()
                mut[unused] = if (unused == "off") "" else unused
                onEdit(model.copy(reasoningEfforts = mut))
            }
        },
        enabled = unused != null,
    ) { Text(stringResource(R.string.provider_page_model_reasoning_add)) }
    if (!hasNonOff) {
        Text(stringResource(R.string.provider_page_model_reasoning_need_level),
            color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
    }
}
