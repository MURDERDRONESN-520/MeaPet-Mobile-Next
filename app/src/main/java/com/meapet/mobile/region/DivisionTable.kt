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
)

/**
 * 解析结果：四级树 + code → 名称路径的平表。
 *
 * 平表是唯一真值——级联下拉走树，地点名与天气查询串走平表，两处不再各算一遍。
 */
class DivisionTableData(
    val roots: List<DivisionNode>,
    private val codeToPath: Map<String, List<String>>
) {

    /** 地区 code → 展示名（路径末段）；未知 code 返回 null。 */
    fun labelOf(code: String): String? = codeToPath[code]?.lastOrNull()

    /** 地区 code → 完整名称路径（省→市→区县→街道，含假层级原样）；未知返回 null。 */
    fun pathOf(code: String): List<String>? = codeToPath[code]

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
    }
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
        val roots = walk(json.parseToJsonElement(text), emptyList(), codeToPath)
        return DivisionTableData(roots, codeToPath)
    }

    private fun walk(
        elem: JsonElement,
        path: List<String>,
        out: MutableMap<String, List<String>>
    ): List<DivisionNode> {
        val arr = elem as? JsonArray ?: return emptyList()
        val nodes = mutableListOf<DivisionNode>()
        for (item in arr) {
            val obj = item as? JsonObject ?: continue
            val code = (obj["code"] as? JsonPrimitive)?.content ?: continue
            val name = (obj["name"] as? JsonPrimitive)?.content ?: continue
            val childPath = path + name
            out[code] = childPath
            val children = walk(obj["children"] ?: JsonArray(emptyList()), childPath, out)
            nodes.add(DivisionNode(code, name, children))
        }
        return nodes
    }
}
