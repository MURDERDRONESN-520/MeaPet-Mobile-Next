package com.meapet.mobile.ui.screen.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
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
                    onEdit = { editingId = provider.id },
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
            onClick = { showAddDialog = true },
            // 引导 PROVIDER_KEY/URL/MODEL 三步共用这个入口锚点：三步都是讲解型（段1 TEACH），
            // 指向「添加服务」入口即可（点开后能见到 url/model，key 在编辑弹窗里）。
            modifier = Modifier.fillMaxWidth()
                .tourHole(TourStep.PROVIDER_KEY)
                .tourHole(TourStep.PROVIDER_URL)
                .tourHole(TourStep.PROVIDER_MODEL),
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
            catalog = viewModel.containerModelCatalog,
            onDismiss = { showAddDialog = false },
            onAdd = { config ->
                scope.launch {
                    store.addProvider(config)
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
private fun ProviderCard(provider: ProviderConfig, onEdit: () -> Unit, onDelete: () -> Unit) {
    Card(modifier = Modifier.fillMaxWidth().clickable(onClick = onEdit)) {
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

/** 门控创建：ID（小写[a-z0-9-]、不重复） + 端点 + 至少一模型，缺一不可并点名。 */
@Composable
private fun AddProviderDialog(
    existingIds: List<String>,
    catalog: com.meapet.mobile.settings.ModelCatalog,
    onDismiss: () -> Unit,
    onAdd: (ProviderConfig) -> Unit,
) {
    // 对齐 dsh：添加先分「内置供应商预设」/「自定义 API 端点」两路
    var usePreset by remember { mutableStateOf(true) }
    var presetId by remember { mutableStateOf<String?>(null) }
    var id by remember { mutableStateOf("") }
    var url by remember { mutableStateOf("") }
    var modelId by remember { mutableStateOf("") }
    val idOk = remember(id) { Regex("[a-z0-9-]+").matches(id) && id !in existingIds }

    val selectedPreset = presetId?.let { catalog.preset(it) }
    // 选预设：id/baseUrl/协议/首个模型自动带出；自定义：手填
    val effectiveId = selectedPreset?.id ?: id
    val effectiveUrl = selectedPreset?.baseUrl ?: url
    val effectiveProtocol = selectedPreset?.protocols?.firstOrNull() ?: "openai-completions"
    val effectiveModelId = selectedPreset?.models?.firstOrNull()?.id ?: modelId
    val idValid = if (usePreset) selectedPreset != null else idOk
    val canCreate = idValid && effectiveUrl.isNotBlank() && effectiveModelId.isNotBlank() &&
        effectiveId !in existingIds

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.provider_page_add)) },
        text = {
            Column(modifier = Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                // 两路切换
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
                    catalog.presets().forEach { p ->
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth().clickable { presetId = p.id },
                        ) {
                            Checkbox(presetId == p.id, onCheckedChange = null)
                            Column(Modifier.weight(1f)) {
                                Text(p.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(p.id, style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                    if (selectedPreset != null) {
                        Text(stringResource(R.string.provider_page_preset_summary,
                            selectedPreset.baseUrl, effectiveProtocol, selectedPreset.models.size),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                } else {
                    OutlinedTextField(id, { id = it.trim() }, label = { Text(stringResource(R.string.provider_migration_id_label)) },
                        singleLine = true, isError = id.isNotEmpty() && !idOk, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(url, { url = it.trim() }, label = { Text(stringResource(R.string.provider_page_url)) },
                        singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(modelId, { modelId = it.trim() }, label = { Text(stringResource(R.string.provider_page_first_model)) },
                        singleLine = true, modifier = Modifier.fillMaxWidth())
                }
                if (!canCreate) {
                    Text(stringResource(R.string.provider_page_gate_hint), style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val models = if (usePreset && selectedPreset != null) {
                    selectedPreset.models.take(3).map { m ->
                        ProviderModel(id = m.id, displayName = m.name, contextWindow = m.context,
                            maxOutput = m.output, inputText = m.input.contains("text"),
                            inputImage = m.input.contains("image") || m.input.isEmpty(),
                            reasoning = m.reasoning, reasoningEfforts = m.efforts)
                    }
                } else listOf(ProviderModel(id = effectiveModelId))
                onAdd(ProviderConfig(id = effectiveId, displayName = effectiveId, apiUrl = effectiveUrl,
                    protocol = effectiveProtocol, models = models,
                    presetId = if (usePreset) selectedPreset?.id else null))
            }, enabled = canCreate) { Text(stringResource(R.string.provider_page_create)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.provider_page_cancel)) } },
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
    var models by remember { mutableStateOf(provider.models) }
    var expandedIds by remember { mutableStateOf<Set<String>>(emptySet()) }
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
                OutlinedTextField(
                    key, { key = it },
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
                        onEdit = { updated -> models = models.map { if (it.id == model.id) updated else it } },
                        onToggleExpand = {
                            expandedIds = if (model.id in expandedIds) expandedIds - model.id else expandedIds + model.id
                        },
                        onMove = { delta ->
                            val to = (index + delta).coerceIn(0, models.lastIndex)
                            if (to != index) {
                                val mut = models.toMutableList()
                                val moved = mut.removeAt(index)
                                mut.add(to, moved)
                                models = mut
                            }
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
                onSave(provider.copy(displayName = displayName.trim().ifBlank { provider.id }, models = models), key.trim())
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
@Composable
private fun ModelRow(
    model: ProviderModel,
    expanded: Boolean,
    onEdit: (ProviderModel) -> Unit,
    onToggleExpand: () -> Unit,
    onMove: (Int) -> Unit,
    onDelete: () -> Unit,
) {
    var dragY by remember { mutableStateOf(0f) }
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(8.dp)) {
            // 折叠行：手柄 / id / 展开 / 删除 / 显示名（双名称）
            Row(verticalAlignment = Alignment.CenterVertically) {
                // 拖动手柄：垂直拖过阈值就与相邻项交换（dsh 的 HTML5 drag 在 Compose 用 pointerInput 等价）
                Icon(
                    Icons.Filled.Menu,
                    contentDescription = stringResource(R.string.provider_page_model_drag),
                    modifier = Modifier
                        .size(24.dp)
                        .pointerInput(Unit) {
                            detectDragGestures(
                                onDragEnd = { dragY = 0f },
                                onDragCancel = { dragY = 0f },
                            ) { _, drag ->
                                dragY += drag.y
                                if (abs(dragY) >= 48f) {
                                    onMove(if (dragY > 0) 1 else -1)
                                    dragY = 0f
                                }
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
