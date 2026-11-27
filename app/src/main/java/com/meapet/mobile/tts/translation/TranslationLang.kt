package com.meapet.mobile.tts.translation

/**
 * 目标语言目录（38 项，照 FA LangCatalog 的做法与读数，自写不复制 GPL 代码）。
 *
 * 三个字段各用各的、不做互译查找：
 * - [code]：存储/面板选择值（如 "en"）；
 * - [name]：面板显示的中文名（如 "英语"）；
 * - [enName]：**喂模型的官方英文名**（如 "English"）——Hy-MT3 官方句式要求 prompt 里用英文名。
 *
 * 为什么保留中文名与英文名两列：面板给人看的中文与模型要吃的英文名是两件事。
 */
object TranslationLang {

    data class Lang(val code: String, val name: String, val enName: String)

    val ALL: List<Lang> = listOf(
        Lang("zh", "中文", "Chinese"),
        Lang("en", "英语", "English"),
        Lang("fr", "法语", "French"),
        Lang("pt", "葡萄牙语", "Portuguese"),
        Lang("es", "西班牙语", "Spanish"),
        Lang("ja", "日语", "Japanese"),
        Lang("tr", "土耳其语", "Turkish"),
        Lang("ru", "俄语", "Russian"),
        Lang("ar", "阿拉伯语", "Arabic"),
        Lang("ko", "韩语", "Korean"),
        Lang("th", "泰语", "Thai"),
        Lang("it", "意大利语", "Italian"),
        Lang("de", "德语", "German"),
        Lang("vi", "越南语", "Vietnamese"),
        Lang("ms", "马来语", "Malay"),
        Lang("id", "印尼语", "Indonesian"),
        Lang("tl", "菲律宾语", "Filipino"),
        Lang("hi", "印地语", "Hindi"),
        Lang("zh-Hant", "繁体中文", "Traditional Chinese"),
        Lang("pl", "波兰语", "Polish"),
        Lang("cs", "捷克语", "Czech"),
        Lang("nl", "荷兰语", "Dutch"),
        Lang("km", "高棉语", "Khmer"),
        Lang("my", "缅甸语", "Burmese"),
        Lang("fa", "波斯语", "Persian"),
        Lang("gu", "古吉拉特语", "Gujarati"),
        Lang("ur", "乌尔都语", "Urdu"),
        Lang("te", "泰卢固语", "Telugu"),
        Lang("mr", "马拉地语", "Marathi"),
        Lang("he", "希伯来语", "Hebrew"),
        Lang("bn", "孟加拉语", "Bengali"),
        Lang("ta", "泰米尔语", "Tamil"),
        Lang("uk", "乌克兰语", "Ukrainian"),
        Lang("bo", "藏语", "Tibetan"),
        Lang("kk", "哈萨克语", "Kazakh"),
        Lang("mn", "蒙古语", "Mongolian"),
        Lang("ug", "维吾尔语", "Uyghur"),
        Lang("yue", "粤语", "Cantonese"),
    )

    const val DEFAULT_CODE = "en"

    fun find(code: String): Lang? = ALL.firstOrNull { it.code == code }

    /** 存储值消毒：非法 code 回落默认。 */
    fun safeCode(code: String?): String = if (code != null && find(code) != null) code else DEFAULT_CODE

    /**
     * 组装喂模型的 user 消息（照 FA MtPrompt 的官方句式）：
     * 英文指令 + 空行 + 原文。坑（hymt-tran #5）：prompt 里用 enName（官方全名）。
     */
    fun userMessage(code: String, text: String): String {
        val lang = find(code) ?: find(DEFAULT_CODE)!!
        return "Translate the following text into ${lang.enName}. " +
            "Note that you should only output the translated result without any additional explanation:\n\n$text"
    }
}
