package com.meapet.mobile.tts.g2p

import com.meapet.mobile.i18n.AiLanguage

/**
 * 英文 piper 音素表：从 piper 模型包的 `phonemes.txt` 读入（每行一个符号，**行号即 id**）。
 *
 * 数据源约定（i18n L5-F，#178）：英文 TTS 资源包 = piper onnx + 同名 `.json`（含
 * `phoneme_id_map`），本表由 [EnglishPhonemes.load] 从 `phoneme_id_map` 派生
 * （符号 → id 的镜像表），**不读单独的 phonemes.txt**——piper 1.0 资源包只带 json。
 *
 * 构造后不可变（id 换算只读），线程安全。
 */
class EnglishPhonemes(
    idMap: Map<String, List<Int>>,
    /** 该模型 espeak 变体（`en-us` 等），供 #179 的 phonemizer 对齐词法。 */
    val espeakVoice: String,
    noiseScale: Float,
    noiseScaleW: Float,
    lengthScale: Float
) : PhonemeMap {

    override val language = AiLanguage.EN

    /** pad 符号：piper 模型里 id 0 的符号（恒 `_`）。 */
    override val blank: String = idMap.entries.firstOrNull { it.value.singleOrNull() == 0 }?.key ?: "_"

    /** 句末停顿：piper 模型里 id 2 的符号（恒 `$`）。 */
    override val sentenceEnd: String = idMap.entries.firstOrNull { it.value.singleOrNull() == 2 }?.key ?: "$"

    /** 词间停顿：piper 模型里 id 3 的符号（空格）。 */
    override val wordSpace: String = idMap.entries.firstOrNull { it.value.singleOrNull() == 3 }?.key ?: " "

    /** 符号 → 首个 id（多 id 符号的后续 id 是 piper 兼容补丁，推理不用）。 */
    private val symbolToId: Map<String, Int> =
        idMap.entries.filter { it.value.isNotEmpty() }.associate { it.key to it.value.first() }

    override fun idOf(symbol: String): Int? = symbolToId[symbol]

    /** piper 模型 metadata `inference` 块的三个尺度，喂 [com.meapet.mobile.tts.PiperOnnxEngine.run]。 */
    val scales: FloatArray = floatArrayOf(noiseScale, lengthScale, noiseScaleW)

    companion object {

        /**
         * 从 piper 模型包 `.json`（`phoneme_id_map`）构建。
         *
         * piper json 的 `phoneme_id_map` 是 `{符号: [id, …]}`；本表只取每符号**首个 id**
         * （多 id 符号是 piper 兼容性补丁，推理只用第一个）。
         *
         * @throws IllegalArgumentException json 缺 `phoneme_id_map` 或为空（模型包不完整）
         */
        fun fromModelJson(json: String): EnglishPhonemes {
            val root = kotlinx.serialization.json.Json.parseToJsonElement(json)
                .let { it as? kotlinx.serialization.json.JsonObject }
                ?: throw IllegalArgumentException("model json is not an object")
            val map = root["phoneme_id_map"]?.let { it as? kotlinx.serialization.json.JsonObject }
                ?: throw IllegalArgumentException("model json has no phoneme_id_map")
            if (map.isEmpty()) throw IllegalArgumentException("phoneme_id_map is empty")
            val idMap = map.entries.associate { (sym, arr) ->
                sym to (arr as? kotlinx.serialization.json.JsonArray)?.mapNotNull { e ->
                    (e as? kotlinx.serialization.json.JsonPrimitive)?.content?.toIntOrNull()
                }.orEmpty()
            }
            val inference = root["inference"]?.let { it as? kotlinx.serialization.json.JsonObject }
            val espeakVoice = (root["espeak"] as? kotlinx.serialization.json.JsonObject)
                ?.get("voice")?.let { it as? kotlinx.serialization.json.JsonPrimitive }?.content
                ?: "en-us"
            fun num(key: String, fallback: Float) = inference?.get(key)
                ?.let { it as? kotlinx.serialization.json.JsonPrimitive }?.content?.toFloatOrNull()
                ?: fallback
            return EnglishPhonemes(
                idMap = idMap,
                espeakVoice = espeakVoice,
                noiseScale = num("noise_scale", 0.667f),
                noiseScaleW = num("noise_w", 0.8f),
                lengthScale = num("length_scale", 1.0f)
            )
        }
    }
}
