package com.meapet.mobile.ui.screen.settings

import androidx.compose.foundation.clickable
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.foundation.layout.width
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.meapet.mobile.region.DivisionNode
import com.meapet.mobile.region.DivisionTable
import com.meapet.mobile.region.DivisionTableData
import com.meapet.mobile.viewmodel.SettingsUiState
import com.meapet.mobile.viewmodel.SettingsViewModel
import android.location.Geocoder
import android.location.LocationManager
import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.core.location.LocationListenerCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine

/**
 * 「地点」设置子页。
 *
 * 地区是地点与天气**两组件共用的唯一真值**（人 2026-11-08 裁）：这里从内置
 * 四级区划数据里级联选择（省 → 市 → 区县 → 街道/不选），选区县码或街道码落 REGION 键。
 * 「街道档含『不选』」即人裁的「粒度选到街按街、取不到按区县」——
 * 想只用区县就停在第三级选完即落。
 *
 * 定位自动选择是**可选**档（人 2026-11-08 裁「定位不是前置」）：COARSE 授权 →
 * 单次定位 → Geocoder 反解 → 前缀梳进配表；失败回落手动选择，绝不挡在前面。
 */
@Composable
internal fun LocationSection(
    state: SettingsUiState,
    viewModel: SettingsViewModel,
) {
    val context = LocalContext.current
    val table = remember { DivisionTable.load(context) }
    val regionCode = state.regionCode

    SectionTitle("地区")
    Text(
        if (regionCode.isBlank()) {
            "未设置——地点与天气组件会显示占位"
        } else {
            "当前：" + (table.pathOf(regionCode)?.joinToString(" ") ?: regionCode)
        },
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(bottom = 12.dp)
    )

    DivisionCascadePicker(table = table, selectedCode = regionCode, onPick = { viewModel.updateRegion(it) })

    Spacer(Modifier.height(12.dp))
    AutoLocateCard(table = table, onPick = { viewModel.updateRegion(it) })
}

/**
 * 四级级联下拉。省/市/区县三个都直接选；街道档多一个「不选」——
 * 选中区县时立即落区县码，进街道档只为再细化。
 */
@Composable
private fun DivisionCascadePicker(
    table: com.meapet.mobile.region.DivisionTableData,
    selectedCode: String,
    onPick: (String) -> Unit,
) {
    // 各级当前选中（code）。selectedCode 变了（从别处恢复/自动定位落值）就重新对齐。
    var province by remember(selectedCode) { mutableStateOf(initial(table, selectedCode, 0)) }
    var city by remember(selectedCode) { mutableStateOf(initial(table, selectedCode, 1)) }
    var district by remember(selectedCode) { mutableStateOf(initial(table, selectedCode, 2)) }
    var street by remember(selectedCode) { mutableStateOf(initial(table, selectedCode, 3)) }

    val provinces = table.roots
    val cities = province?.children.orEmpty().filter { it.name !in DivisionTableData.DUMMY_NAMES }
    val districts = city?.children.orEmpty()
    val streets = district?.children.orEmpty()

    Column(Modifier.fillMaxWidth()) {
        DropdownRow(
            label = "省份",
            value = province,
            options = provinces,
            onSelect = { _, node ->
                province = node; city = null; district = null; street = null
            }
        )
        if (cities.isNotEmpty()) DropdownRow(
            label = "城市",
            value = city,
            options = cities,
            onSelect = { _, node -> city = node; district = null; street = null }
        )
        if (districts.isNotEmpty()) DropdownRow(
            label = "区县",
            value = district,
            options = districts,
            onSelect = { _, node -> district = node; street = null; node?.code?.let(onPick) }
        )
        if (streets.isNotEmpty()) DropdownRow(
            label = "街道/乡镇（可选）",
            value = street,
            options = List(streets.size + 1) { null as DivisionNode? },
            optionLabel = { _, node -> node?.name ?: "不选（按区县查询）" },
            onSelect = { _, node ->
                street = node
                if (node == null) district?.code?.let(onPick) else onPick(node.code)
            }
        )
    }
}

/** 从已存 code 反推第 depth 级选中项（0=省 1=市 2=区县 3=街道），对不上就 null。 */
private fun initial(
    table: com.meapet.mobile.region.DivisionTableData,
    selectedCode: String,
    depth: Int
): DivisionNode? {
    if (selectedCode.isBlank()) return null
    val path = table.pathOf(selectedCode) ?: return null
    if (path.size - 1 < depth) return null
    // 逐级按实际数据走，跳过假层级所在的档
    var node: DivisionNode? = null
    var kids = table.roots
    var walked = 0
    for (name in path) {
        if (name in DivisionTableData.DUMMY_NAMES) continue
        val next = kids.firstOrNull { it.name == name } ?: return null
        node = next
        kids = next.children
        if (walked == depth) return node
        walked++
    }
    return null
}

/**
 * 单级下拉：只读输入框 + Popup 列表（外观页同一套里的简化版）。
 * 街道条目可达上百，列表高度 capped，内容内滚。
 */
@Composable
private fun DropdownRow(
    label: String,
    value: DivisionNode?,
    options: List<DivisionNode?>,
    optionLabel: (index: Int, DivisionNode?) -> String = { _, n -> n?.name.orEmpty() },
    onSelect: (index: Int, DivisionNode?) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    var showPopup by remember { mutableStateOf(false) }
    var boxHeightPx by remember { mutableStateOf(0) }
    val density = LocalDensity.current
    val animProgress = remember { Animatable(0f) }

    LaunchedEffect(expanded) {
        if (expanded) {
            showPopup = true
            animProgress.animateTo(1f, animationSpec = androidx.compose.animation.core.tween(200))
        } else if (showPopup) {
            animProgress.animateTo(0f, animationSpec = androidx.compose.animation.core.tween(200))
            showPopup = false
        }
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 8.dp)
            .onGloballyPositioned { boxHeightPx = it.size.height }
    ) {
        OutlinedTextField(
            value = value?.name ?: "",
            onValueChange = {},
            readOnly = true,
            label = { Text(label) },
            placeholder = { Text("未选择") },
            trailingIcon = {
                Icon(
                    imageVector = if (expanded) Icons.Filled.KeyboardArrowUp
                    else Icons.Filled.KeyboardArrowDown,
                    contentDescription = null
                )
            },
            modifier = Modifier.fillMaxWidth()
        )
        Box(
            modifier = Modifier
                .matchParentSize()
                .clickable { expanded = !expanded }
        )
        if (showPopup) {
            Popup(
                alignment = Alignment.TopStart,
                offset = IntOffset(x = 0, y = boxHeightPx + 4),
                onDismissRequest = { expanded = false },
                properties = PopupProperties(focusable = true)
            ) {
                Surface(
                    modifier = Modifier
                        .fillMaxWidth(0.9f)
                        .graphicsLayer {
                            alpha = animProgress.value
                        },
                    color = MaterialTheme.colorScheme.surface,
                    contentColor = MaterialTheme.colorScheme.onSurface,
                    shape = RoundedCornerShape(8.dp),
                    tonalElevation = 2.dp,
                    shadowElevation = 8.dp
                ) {
                    Column(
                        modifier = Modifier
                            .heightIn(max = 360.dp)
                            .verticalScroll(rememberScrollState())
                    ) {
                        options.forEachIndexed { idx, node ->
                            DropdownMenuItem(
                                text = { Text(optionLabel(idx, node)) },
                                onClick = { onSelect(idx, node); expanded = false }
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * 「自动定位」卡：COARSE 授权 → 单次定位 → 反解 → 配表。
 * 任何一步失败都以一句话报告，不允许挡住手选（人裁：定位是可选的自动选择）。
 */
@Composable
private fun AutoLocateCard(
    table: com.meapet.mobile.region.DivisionTableData,
    onPick: (String) -> Unit,
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    var message by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) scope.launch(Dispatchers.Main) { locateFlow(context, table) { msg, code -> message = msg; if (code != null) onPick(code) } }
        else message = "未授权定位，请手选地区"
    }

    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Button(
                enabled = !busy,
                onClick = {
                    val granted = ContextCompat.checkSelfPermission(
                        context, Manifest.permission.ACCESS_COARSE_LOCATION
                    ) == PackageManager.PERMISSION_GRANTED
                    if (granted) {
                        busy = true
                        scope.launch(Dispatchers.Main) { locateFlow(context, table) { msg, code -> message = msg; if (code != null) onPick(code) } }
                    } else {
                        permissionLauncher.launch(Manifest.permission.ACCESS_COARSE_LOCATION)
                    }
                }
            ) {
                Text(if (busy) "定位中…" else "自动定位")
            }
            Spacer(Modifier.width(12.dp))
            Text(
                message.ifBlank { "由系统定位反解成行政区，失败请手选" },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f)
            )
        }
    }
}

/** 定位主流程：拿最近一次位置 → Geocoder 反解 → 前缀梳进配表。 */
private suspend fun locateFlow(
    context: Context,
    table: com.meapet.mobile.region.DivisionTableData,
    result: (String, String?) -> Unit,
) {
    val lm = context.getSystemService(Context.LOCATION_SERVICE) as LocationManager
    val provider = listOf(LocationManager.NETWORK_PROVIDER, LocationManager.GPS_PROVIDER)
        .firstOrNull { androidx.core.content.ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED && runCatching { lm.isProviderEnabled(it) }.getOrDefault(false) }
    if (provider == null) {
        result("系统定位服务没开", null); return
    }
    val granted = ContextCompat.checkSelfPermission(
        context, Manifest.permission.ACCESS_COARSE_LOCATION
    ) == PackageManager.PERMISSION_GRANTED
    if (!granted) { result("未授权定位", null); return }
    val loc = withContext(Dispatchers.IO) { runCatching { lm.getLastKnownLocation(provider) }.getOrNull() }
    if (loc == null) { result("暂无缓存位置，走到户外再试或手选", null); return }

    val addresses = withContext(Dispatchers.IO) {
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                suspendCancellableCoroutine { cont ->
                    Geocoder(context, Locale.CHINA).getFromLocation(
                        loc.latitude, loc.longitude, 1
                    ) { a -> cont.resume(a.firstOrNull()) }
                }
            } else {
                @Suppress("DEPRECATION")
                Geocoder(context, Locale.CHINA).getFromLocation(loc.latitude, loc.longitude, 1)?.firstOrNull()
            }
        }.getOrNull()
    }
    val match = addresses?.let { matchDivision(table, it) }
    if (match == null) {
        result("反解 ${loc.latitude}, ${loc.longitude} 未对上四级行政区，请手选", null)
    } else {
        result("已定位：$match", match.code)
    }
}

/**
 * Geocoder 地址 → 区划 code：先按地址行逐一前缀匹配省/市/区县，
 * 街道级只做模糊含（"东直门街道" 含 "街道"？几何反解拿不到街道码所在档——
 * 反解最细只到区县级，街名能含上才算上，否则停区县）。
 */
private fun matchDivision(
    table: com.meapet.mobile.region.DivisionTableData,
    address: android.location.Address,
): DivisionNode? {
    val lines = buildList {
        address.adminArea?.let { add(it) }
        address.locality?.let { add(it) }
        address.subLocality?.let { add(it) }
        address.featureName?.let { add(it) }
    }.filter { it.isNotBlank() }
    if (lines.isEmpty()) return null
    var candidates: List<DivisionNode> = table.roots
    var best: DivisionNode? = null
    for (line in lines) {
        // 先试本级；无命中则把上一级的报文当本级缺乏时兜底
        val hit = candidates.firstOrNull { line.startsWith(it.name.removeSuffix("特别行政区").removeSuffix("省").removeSuffix("市")) }
            ?: candidates.firstOrNull { line.contains(it.name.removeSuffix("特别行政区").removeSuffix("省").removeSuffix("市")) }
        if (hit == null) break
        best = hit
        val kids = hit.children.filter { it.name !in DivisionTableData.DUMMY_NAMES }
        if (kids.isEmpty()) break
        candidates = kids
    }
    return best
}
