package com.meapet.mobile.dataconv

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/**
 * 单向链上的一步。`from`/`to` 必须相邻（N→N+1）——链上出现跳号宁可当场报错，
 * 也不要"看起来升上去了其实中间那步没跑"。变换在 [JsonElement] 层做形状翻新，
 * 因为升级要跨的恰恰是"字段还在不在"的形状差异，早解码反而看不见它。
 */
class ConversionStep(val from: Int, val to: Int, val transform: (JsonElement) -> JsonElement)

/** 数据比应用新——拒收，不静默按默认读（静默降级的后果比拒载严重：丢字段是静默的）。 */
class FormatTooNewException(val format: String, val foundVersion: Int, val supported: Int) :
    IllegalStateException("$format 版本 $foundVersion 比支持的最高版本 $supported 新")

/** 链上缺步：有版本号却没有从它前进的转换器——拒绝猜测升级结果。 */
class MissingStepException(val format: String, val version: Int) :
    IllegalStateException("$format 没有从版本 $version 前进的升级步骤")

/**
 * 全 app 唯一的转换入口：**读版本号 → 取缺失步 → 依次向前**。
 *
 * 数据前进承诺（data-forward-conversion-module）的机制底座：JSON 交换格式的信封链
 * （chat/memory/knowledge）走这里的 [forward]；Room schema 链的步骤形态是官方 Migration 对，
 * 执行引擎归 Room，但其版本登记收口在 [DataFormatRegistry]。只写向前，不写逆向，
 * 升级后不再认旧格式——恢复走导入路径（备份包即原件）。
 */
object DataConversion {

    /**
     * 沿链从 [version] 前进到 [current]。[version] 高于 [current] 抛 [FormatTooNewException]；
     * 链缺步抛 [MissingStepException]；步与步不相邻是登记错误，[check] 当场炸。
     */
    fun forward(
        format: String,
        steps: List<ConversionStep>,
        current: Int,
        version: Int,
        data: JsonElement,
    ): JsonElement {
        if (version > current) throw FormatTooNewException(format, version, current)
        var value = data
        var v = version
        while (v < current) {
            val step = steps.firstOrNull { it.from == v } ?: throw MissingStepException(format, v)
            check(step.to == v + 1) { "$format 升级链在版本 $v 处跳号到 ${step.to}，链本身坏了" }
            value = step.transform(value)
            v = step.to
        }
        return value
    }

    /**
     * 形状判版：裸数组 = [legacyVersion]（v1 的整个文件就是数据数组，无自我描述）；
     * 对象读 `dataVersion` 字段；**缺字段不猜**——猜错等于静默丢字段。
     */
    fun detectVersion(element: JsonElement, format: String, legacyVersion: Int): Int = when {
        element is JsonArray -> legacyVersion
        element is JsonObject -> element["dataVersion"]?.jsonPrimitive?.intOrNull
            ?: throw IllegalStateException("$format 数据缺少 dataVersion，无法判断该按哪条链升级")
        else -> throw IllegalStateException("$format 数据既不是数组也不是对象")
    }

    /** 信封化一步的现成写法：把裸数组整个装进带 `dataVersion` 的对象（字段名由调用方给）。 */
    fun wrapIntoEnvelope(field: String, to: Int): ConversionStep = ConversionStep(to - 1, to) { element ->
        buildJsonObject {
            put("dataVersion", to)
            put(field, element)
        }
    }
}
