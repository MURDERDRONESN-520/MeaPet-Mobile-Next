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

package com.meapet.mobile.region

import android.content.Context
import android.util.Log
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * 一个政区条目：code + name + 下级（街道级没有 children，列表为空）。
 */
@Serializable
data class DivisionNode(
    val code: String,
    val name: String,
    val children: List<DivisionNode> = emptyList()
) {
    /**
     * 用户可见的下级：dummy 假层级**穿透**——dummy 节点本身不是真实政区、不可选，
     * 但它的下级是真实的，上提接到自己这里。
     *
     * 这条是「街道档形同虚设」的正解：级联原本对城市层做 `filter{!dummy}`，
     * 把京津沪渝（省直接子级全是「市辖区」）整层滤空，城市/区县/街道三档一起没；
     * 河南等的「省直辖县级行政区划」也连带把济源市等真实直辖县滤掉。穿透而非删除，
     * 才让这些真实下级重新可达（人测 2026-12-06「街道/乡镇的选项形同虚设」）。
     * 递归：dummy 的下级里也可能再套 dummy，逐层穿透。
     */
    val realChildren: List<DivisionNode> get() =
        children.flatMap { if (DivisionTableData.DUMMY_NAMES.contains(it.name)) it.realChildren else listOf(it) }
}

/**
 * 解析结果：四级树 + code → 名称路径的平表。
 *
 * 平表是唯一真值——级联下拉走树，地点名与天气查询串走平表，两处不再各算一遍。
 */
class DivisionTableData(
    val roots: List<DivisionNode>,
    private val codeToPath: Map<String, List<String>>,
    private val codeToNode: Map<String, DivisionNode> = emptyMap(),
) {

    /** 地区 code → 展示名（路径末段）；未知 code 返回 null。 */
    fun labelOf(code: String): String? = codeToPath[code]?.lastOrNull()

    /** 地区 code → 完整名称路径（省→市→区县→街道，含假层级原样）；未知返回 null。 */
    fun pathOf(code: String): List<String>? = codeToPath[code]

    /**
     * 地区 code → **真实节点链**（dummy 假层级不在链内，其真实下级已上提）。
     *
     * 级联下拉按它对齐档位：实测 pcas 数据里叶子真实链只有两种形状——
     * `省→区县→街道`（2283 条，京津沪渝不设市直辖县级市那一类）与
     * `省→市→区县→街道`（39069 条）。固定四档对着前者必然错位
     * （人测 2026-12-06「街道/乡镇的选项形同虚设」）。
     * 街道 code `110101001` → `[北京市, 东城区, 东华门街道]`。未知 code 返回 null。
     */
    fun realChainOf(code: String): List<DivisionNode>? {
        if (code.isBlank()) return null
        val terminal = codeToNode[code] ?: return null
        val names = codeToPath[code] ?: return null
        val chain = ArrayList<DivisionNode>(4)
        var candidates = roots
        for (name in names) {
            val hit = candidates.firstOrNull { it.name == name } ?: continue
            candidates = hit.children
            // dummy 假层级只作过路（它的下级是真实的），不进真实链、不可选
            if (DUMMY_NAMES.contains(name)) continue
            chain.add(hit)
            if (hit === terminal) return chain
        }
        return null
    }

    /**
     * 天气查询串：跳过假层级，保留真实政区名并用上级前缀消歧。
     * 「110105」→「北京市 朝阳区」，wttr.in 靠前缀区分北京/长春的同名区。
     * 树里查不到的 code（脏值）返回 null，调用方回落"未设置"档。
     */
    fun weatherQuery(code: String): String? {
        val path = codeToPath[code] ?: return null
        val real = path.filter { it !in DUMMY_NAMES }
        return real.takeIf { it.isNotEmpty() }?.joinToString(" ")
    }

    companion object {
        /**
         * 假层级名：编码数据集为对齐国标 12 位码而加的占位档——
         * 直辖市的「市辖区」、省直辖县级行政区划的「省直辖县级行政区划」等。
         * 它们不是真实政区，查询串与级联默认选中都要跳过。
         */
        val DUMMY_NAMES: Set<String> = setOf(
            "市辖区",
            "县",
            "省直辖县级行政区划",
            "自治区直辖县级行政区划",
        )

        /** 实测 pcas 码位数：2=省 4=市 6=区县 9=街道（转移只有 2→4、4→6、6→9 三种）。 */
        const val STREET_CODE_DIGITS = 9

        /** 国标真实链最长四级；防脏数据造出环形链时死循环。 */
        const val MAX_CASCADE_LEVELS = 4
    }
}

/** 级联档位种类——档位名由它选资源，不再假设一定四级。 */
enum class CascadeKind { PROVINCE, CITY, DISTRICT, STREET }

/**
 * 级联的一档：候选 + 档位种类 + 是否给「不选」。
 * 「不选」只在街道档给（人裁：粒度选到街按街、取不到按区县）。
 */
data class CascadeLevel(val options: List<DivisionNode>, val kind: CascadeKind, val allowNone: Boolean)

/**
 * 档位种类按候选的 code 位数定：2=省 4=市 6=区县 9=街道（实测转移只有 2→4/4→6/6→9）。
 *
 * 混合档（实测 4 例：河南/湖北/海南/新疆的城市档里混一个 6 位省直辖县级市，如济源市）
 * 按**最浅位数**归类——济源市落进「城市」档。这是对数据压缩的如实交代：
 * 它比"整档滤空、连区县都选不到"好，且选完济源市下一档就是它的街道，链路完整。
 * 位数不认识（脏数据）就近归 DISTRICT，不崩。
 */
fun cascadeKindOf(options: List<DivisionNode>): CascadeKind =
    when (options.minOfOrNull { it.code.length }) {
        2 -> CascadeKind.PROVINCE
        4 -> CascadeKind.CITY
        6 -> CascadeKind.DISTRICT
        DivisionTableData.STREET_CODE_DIGITS -> CascadeKind.STREET
        else -> CascadeKind.DISTRICT
    }

/**
 * 级联档位骨架：从已选前缀 [picks]（第 i 项 = 第 i 档选中）推出该渲染哪几档。
 *
 * 档数随真实链走，不固定四级——实测 pcas 叶子真实链只有两种形状：
 * `省→区县→街道` 2283 条（京津沪渝那一类）与 `省→市→区县→街道` 39069 条。
 * 原实现固定四档 + 对城市层 `filter{!dummy}`，把前者直接打断（人测 2026-12-06
 * 「街道/乡镇的选项形同虚设」）。纯函数，JVM 单测钉三种形状。
 */
fun cascadeLevels(roots: List<DivisionNode>, picks: List<DivisionNode>): List<CascadeLevel> {
    val out = ArrayList<CascadeLevel>(DivisionTableData.MAX_CASCADE_LEVELS)
    var candidates = roots
    while (candidates.isNotEmpty() && out.size < DivisionTableData.MAX_CASCADE_LEVELS) {
        val kind = cascadeKindOf(candidates)
        out.add(CascadeLevel(candidates, kind, allowNone = kind == CascadeKind.STREET))
        // 这一档还没选，就不再有下一档（渐进式级联）
        candidates = picks.getOrNull(out.size - 1)?.realChildren ?: break
    }
    return out
}

/**
 * 内置中国行政区划四级数据（省 → 市 → 区县 → 街道）的资产装载与解析。
 *
 * 数据源 `assets/region/pcas.json`（modood/Administrative-divisions-of-China 取
 * dist/pcas-code.json，WTFPL）：`{code, name, children}` 三键逐级嵌套，41352 个
 * 街道级条目。整文件一次读入展开成平表——设置页级联、组件地点名、天气查询串
 * 共用同一份 [DivisionTableData]。
 *
 * 纯逻辑 [parse] 单测可测（喂小裁剪 JSON）；[load] 只是资产读入 + 进程内缓存。
 */
object DivisionTable {

    private const val TAG = "DivisionTable"
    private const val ASSET_PATH = "region/pcas.json"

    private val json = Json { ignoreUnknownKeys = true }

    @Volatile
    private var cached: DivisionTableData? = null

    /** 进程内装载（首次读资产、之后返回缓存）。坏资产返回空表，绝不崩。 */
    fun load(context: Context): DivisionTableData {
        cached?.let { return it }
        synchronized(this) {
            cached?.let { return it }
            val data = try {
                parse(context.assets.open(ASSET_PATH).bufferedReader().use { it.readText() })
            } catch (e: Exception) {
                Log.w(TAG, "区划数据装载失败：${e.message}")
                DivisionTableData(emptyList(), emptyMap())
            }
            cached = data
            return data
        }
    }

    /** 解析 pcas 形状的 JSON 成树 + 平表。坏形状当空文件处理（条目缺 code/name 丢弃）。 */
    fun parse(text: String): DivisionTableData {
        val codeToPath = mutableMapOf<String, List<String>>()
        val codeToNode = mutableMapOf<String, DivisionNode>()
        val roots = walk(json.parseToJsonElement(text), emptyList(), codeToPath, codeToNode)
        return DivisionTableData(roots, codeToPath, codeToNode)
    }

    private fun walk(
        elem: JsonElement,
        path: List<String>,
        out: MutableMap<String, List<String>>,
        nodesOut: MutableMap<String, DivisionNode>,
    ): List<DivisionNode> {
        val arr = elem as? JsonArray ?: return emptyList()
        val nodes = mutableListOf<DivisionNode>()
        for (item in arr) {
            val obj = item as? JsonObject ?: continue
            val code = (obj["code"] as? JsonPrimitive)?.content ?: continue
            val name = (obj["name"] as? JsonPrimitive)?.content ?: continue
            val childPath = path + name
            out[code] = childPath
            val children = walk(obj["children"] ?: JsonArray(emptyList()), childPath, out, nodesOut)
            val node = DivisionNode(code, name, children)
            nodesOut[code] = node
            nodes.add(node)
        }
        return nodes
    }
}
