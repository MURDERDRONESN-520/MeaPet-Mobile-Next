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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.meapet.mobile.R
import com.meapet.mobile.region.DivisionNode
import com.meapet.mobile.region.DivisionTable
import com.meapet.mobile.region.DivisionTableData
import com.meapet.mobile.region.CascadeKind
import com.meapet.mobile.region.cascadeLevels
import com.meapet.mobile.shizuku.ManagedPermission
import com.meapet.mobile.shizuku.ShizukuAutoGrant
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

    SectionTitle(stringResource(R.string.settings_location_section))
    Text(
        if (regionCode.isBlank()) {
            stringResource(R.string.settings_location_unset)
        } else {
            stringResource(
                R.string.settings_location_current_fmt,
                table.pathOf(regionCode)?.joinToString(" ") ?: regionCode
            )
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
 * 级联下拉——**档位按真实链动态出**（人测 2026-12-06「街道/乡镇的选项形同虚设」）。
 *
 * 原本固定四档 + 对城市层 `filter{!dummy}`：pcas 数据里 dummy 假层级全落在城市层
 * （实测 9 个：京津沪渝的「市辖区」/「县」与四省的「X直辖县级行政区划」），
 * 京津沪渝省直接子级全是 dummy → cities 空 → 市/区县/街道三档一起不渲染，
 * 在北京的连区县都选不到；河南等的真实直辖县级市（济源市）也被连带滤掉。
 *
 * 现走 [cascadeLevels]：穿透 dummy 后档数随真实链走（实测只有 `省→区县→街道` 2283 条
 * 与 `省→市→区县→街道` 39069 条两种），档位名按 code 位数定（[cascadeKindOf]）。
 * 每档选中即落该档 code——停在区县落区县码，进街道落街道码；街道档的「不选」回落区县码。
 * 真值仍是单一的 selectedCode：picks 由它经 [DivisionTableData.realChainOf] 反推，
 * 选中后 onPick 换它、picks 跟着重新对齐，不在 UI 侧另存一条摆位状态。
 */
@Composable
private fun DivisionCascadePicker(
    table: com.meapet.mobile.region.DivisionTableData,
    selectedCode: String,
    onPick: (String) -> Unit,
) {
    val picks = remember(table, selectedCode) { table.realChainOf(selectedCode).orEmpty() }
    val levels = remember(table, picks) { cascadeLevels(table.roots, picks) }
    val labels = mapOf(
        CascadeKind.PROVINCE to stringResource(R.string.settings_location_province),
        CascadeKind.CITY to stringResource(R.string.settings_location_city),
        CascadeKind.DISTRICT to stringResource(R.string.settings_location_district),
        CascadeKind.STREET to stringResource(R.string.settings_location_street),
    )
    // optionLabel 是普通 lambda（非 composable），串要先在组合期取好
    val streetNoneLabel = stringResource(R.string.settings_location_street_none)

    Column(Modifier.fillMaxWidth()) {
        for ((at, level) in levels.withIndex()) {
            val options: List<DivisionNode?> =
                if (level.allowNone) level.options + listOf(null) else level.options
            DropdownRow(
                label = labels.getValue(level.kind),
                value = picks.getOrNull(at),
                options = options,
                optionLabel = { _, node -> node?.name ?: streetNoneLabel },
                onSelect = { _, node ->
                    if (node == null) {
                        // 街道档「不选」：按已选上级（区县）落值
                        picks.getOrNull(at - 1)?.code?.let(onPick)
                    } else {
                        onPick(node.code)
                    }
                },
            )
        }
    }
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
            placeholder = { Text(stringResource(R.string.settings_location_unselected)) },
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
 *
 * 缺权限时先走 Shizuku 主动获取（人裁 2026-12-06「自动定位选项没有使用 Shizuku 自动获取授权」）：
 * 缺 + 有 Shizuku → 补 → 补成则直接定位；Shizuku 不可用或补失败 → 回落系统权限框
 * （[ShizukuAutoGrant.ensure] 在任何结果下都不弹 UI，调用方一律重放原检查点，同 MainActivity.ensureThen 口径）。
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
    // 补权限在途的 job：防连点重复出网；结束一律置 null，不留 permanent-active job 吞后续点击。
    var ensureJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }

    /**
     * 定位一次：置 busy 防连点，并在**任何结局**下复位（人测 2026-12-06「没开定位时点自动定位不会自动复位」）。
     *
     * 原来 `busy = true` 全文件只此一处赋值、没有复位点：`locateFlow` 任何提前返回
     * （定位服务没开 / 无缓存位置 / 反解不上）都让 busy 永远停在 true，
     * 按钮被 `enabled = !busy` 锁死、文案卡在「定位中…」，只能退出页面重来。
     * 复位必须写在 finally 里——写在末尾就会被任何提前 return 跳过（同 initialApplied 那条坑）。
     */
    fun startLocate() {
        busy = true
        scope.launch(Dispatchers.Main) {
            try {
                locateFlow(context, table) { msg, code -> message = msg; if (code != null) onPick(code) }
            } finally {
                busy = false
            }
        }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        // 两条入口（已授权 / 系统框刚批）汇到同一个 startLocate，复位口径只有一份
        if (granted) startLocate() else message = context.getString(R.string.settings_location_denied)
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
                        startLocate()
                        return@Button
                    }
                    if (ensureJob?.isActive == true) return@Button
                    ensureJob = scope.launch {
                        val result = try {
                            withContext(Dispatchers.IO) {
                                ShizukuAutoGrant.ensure(context, ManagedPermission.ACCESS_COARSE_LOCATION)
                            }
                        } catch (e: kotlinx.coroutines.CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            android.util.Log.w("AutoLocateCard", "定位权限 ensure 异常", e)
                            ShizukuAutoGrant.Result.FAILED
                        } finally {
                            ensureJob = null
                        }
                        when (result) {
                            // 补成（含本就已授权）→ 直接定位，不惊动系统框
                            ShizukuAutoGrant.Result.GRANTED,
                            ShizukuAutoGrant.Result.ALREADY_GRANTED -> startLocate()
                            // 没有 Shizuku / ROM 拦截补不上 → 回落原检查点：系统权限框
                            else -> permissionLauncher.launch(Manifest.permission.ACCESS_COARSE_LOCATION)
                        }
                    }
                }
            ) {
                Text(if (busy) stringResource(R.string.settings_location_locating) else stringResource(R.string.settings_location_auto))
            }
            Spacer(Modifier.width(12.dp))
            Text(
                message.ifBlank { stringResource(R.string.settings_location_auto_hint) },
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
        result(context.getString(R.string.settings_location_no_provider), null); return
    }
    val granted = ContextCompat.checkSelfPermission(
        context, Manifest.permission.ACCESS_COARSE_LOCATION
    ) == PackageManager.PERMISSION_GRANTED
    if (!granted) { result(context.getString(R.string.settings_location_no_permission), null); return }
    val loc = withContext(Dispatchers.IO) { runCatching { lm.getLastKnownLocation(provider) }.getOrNull() }
    if (loc == null) { result(context.getString(R.string.settings_location_no_cache), null); return }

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
        result(context.getString(R.string.settings_location_unmatched_fmt, loc.latitude, loc.longitude), null)
    } else {
        // 原实现此处是 $match（data class 会整串 toString 出来），显示意图显然是名称
        result(context.getString(R.string.settings_location_done_fmt, match.name), match.code)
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
