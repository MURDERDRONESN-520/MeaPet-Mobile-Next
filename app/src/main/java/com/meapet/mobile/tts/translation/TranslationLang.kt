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

package com.meapet.mobile.tts.translation

/**
 * 目标语言目录（38 项，照 FA LangCatalog 的做法与读数，自写不复制 GPL 代码）。
 *
 * 四个字段各用各的、不做互译查找：
 * - [code]：存储/面板选择值（如 "en"）；
 * - [name]：面板显示的中文名（如 "英语"）；
 * - [autonym]：**该语言自身的写法**（英语=English、简体中文=简体中文、繁体中文=繁體中文、
 *   日语=日本語、德语=Deutsch…）——给用户看的选项/按钮用这个，所见即所得是该语言自己的名字；
 * - [enName]：**喂模型的官方英文名**（如 "English"、"Traditional Chinese"）——Hy-MT3 官方句式
 *   要求 prompt 里用英文名，与显示用的 autonym 是两件事。
 *
 * 为什么分 autonym 与 enName：给人看的是语言自己的名字（English / 简体中文 / 繁體中文 / 日本語），
 * 模型要吃的是官方英文名，两者不能混——尤其带脚本变体的（繁体中文 enName="Traditional Chinese"，
 * autonym="繁體中文"）。
 */
object TranslationLang {

    data class Lang(val code: String, val name: String, val autonym: String, val enName: String)

    val ALL: List<Lang> = listOf(
        Lang("zh", "中文", "简体中文", "Chinese"),
        Lang("en", "英语", "English", "English"),
        Lang("fr", "法语", "Français", "French"),
        Lang("pt", "葡萄牙语", "Português", "Portuguese"),
        Lang("es", "西班牙语", "Español", "Spanish"),
        Lang("ja", "日语", "日本語", "Japanese"),
        Lang("tr", "土耳其语", "Türkçe", "Turkish"),
        Lang("ru", "俄语", "Русский", "Russian"),
        Lang("ar", "阿拉伯语", "العربية", "Arabic"),
        Lang("ko", "韩语", "한국어", "Korean"),
        Lang("th", "泰语", "ไทย", "Thai"),
        Lang("it", "意大利语", "Italiano", "Italian"),
        Lang("de", "德语", "Deutsch", "German"),
        Lang("vi", "越南语", "Tiếng Việt", "Vietnamese"),
        Lang("ms", "马来语", "Bahasa Melayu", "Malay"),
        Lang("id", "印尼语", "Bahasa Indonesia", "Indonesian"),
        Lang("tl", "菲律宾语", "Filipino", "Filipino"),
        Lang("hi", "印地语", "हिन्दी", "Hindi"),
        Lang("zh-Hant", "繁体中文", "繁體中文", "Traditional Chinese"),
        Lang("pl", "波兰语", "Polski", "Polish"),
        Lang("cs", "捷克语", "Čeština", "Czech"),
        Lang("nl", "荷兰语", "Nederlands", "Dutch"),
        Lang("km", "高棉语", "ភាសាខ្មែរ", "Khmer"),
        Lang("my", "缅甸语", "မြန်မာ", "Burmese"),
        Lang("fa", "波斯语", "فارسی", "Persian"),
        Lang("gu", "古吉拉特语", "ગુજરાતી", "Gujarati"),
        Lang("ur", "乌尔都语", "اردو", "Urdu"),
        Lang("te", "泰卢固语", "తెలుగు", "Telugu"),
        Lang("mr", "马拉地语", "मराठी", "Marathi"),
        Lang("he", "希伯来语", "עברית", "Hebrew"),
        Lang("bn", "孟加拉语", "বাংলা", "Bengali"),
        Lang("ta", "泰米尔语", "தமிழ்", "Tamil"),
        Lang("uk", "乌克兰语", "Українська", "Ukrainian"),
        Lang("bo", "藏语", "བོད་སྐད།", "Tibetan"),
        Lang("kk", "哈萨克语", "Қазақша", "Kazakh"),
        Lang("mn", "蒙古语", "Монгол", "Mongolian"),
        Lang("ug", "维吾尔语", "ئۇيغۇرچە", "Uyghur"),
        Lang("yue", "粤语", "粵語", "Cantonese"),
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
