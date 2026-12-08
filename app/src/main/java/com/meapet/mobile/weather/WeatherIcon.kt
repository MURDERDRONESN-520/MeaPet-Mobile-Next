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

package com.meapet.mobile.weather

/**
 * 天气图标族（widget-variant-expansion）：weatherCode 收敛到的图标档位。
 *
 * 码表实测口径（2026-12-06）：官方 WWO docs 的 condition-code 表是 **48 个码**；
 * wttr.in 另发 125/146/149 三个不在该表内的码（实测北京逐小时在案），一并收。
 * 手头的 Material Icons 1.7.8（aar 实测 2026 个 filled 图标）没有逐码对应——
 * 收敛到 7 个真实档位 + 1 个兜底是诚实的映射，不是省事：同一族里的码
 * （如 296「Light rain」与 359「Torrential rain shower」）在这档位上确实画不出差别，
 * 硬造八十枚图标只会让用户以为那种区分是真的。
 *
 * 锚是 [WeatherReading.weatherCode] 而非现象文字：文字随请求语种变（zh/en/ja），
 * 拿它匹配图标等于把 UI 绑在译文措辞上。
 */
enum class WeatherIconKind { SUNNY, PARTLY_CLOUDY, CLOUDY, FOG, RAIN, SNOW, THUNDER, UNKNOWN }

/**
 * 码 → 图标族。纯函数、不碰 Android 资源——JVM 单测直接钉码段。
 *
 * 码缺失或不在表内一律 [WeatherIconKind.UNKNOWN]：兜底图标是问号，
 * 它明说「这里没有认得的天气」，比猜一个晴天诚实。
 */
fun weatherIconOf(code: String?): WeatherIconKind {
    if (code == null) return WeatherIconKind.UNKNOWN
    return when {
        code in SUNNY_CODES -> WeatherIconKind.SUNNY
        code in PARTLY_CLOUDY_CODES -> WeatherIconKind.PARTLY_CLOUDY
        code in CLOUDY_CODES -> WeatherIconKind.CLOUDY
        code in FOG_CODES -> WeatherIconKind.FOG
        code in RAIN_CODES -> WeatherIconKind.RAIN
        code in SNOW_CODES -> WeatherIconKind.SNOW
        code in THUNDER_CODES -> WeatherIconKind.THUNDER
        else -> WeatherIconKind.UNKNOWN
    }
}

private val SUNNY_CODES = setOf("113")

/** 116 这一枚是用户自绘图标（Material Icons 1.7.8 缺 PartlyCloudy，实测 aar 无此名）。 */
private val PARTLY_CLOUDY_CODES = setOf("116")

private val CLOUDY_CODES = setOf("119", "122")

/**
 * 雾/霭/烟一族（官方图标同为 wsymbol_0006_mist）。
 * 125 Haze / 146 Smoke / 149 Smoky haze 不在官方 docs 码表内，但实测 wttr.in j1 会返回
 * （2026-12-06 采集：北京逐小时 146 Smoke、149 Smoky haze、125 Haze）——码在响应里出现就得有档，
 * 否则它们全落兜底问号，而它们的官方图标明明是同一枚雾。
 */
private val FOG_CODES = setOf("125", "143", "146", "149", "248", "260")

/** 雨/毛毛雨/阵雨一族。 */
private val RAIN_CODES = setOf("176", "263", "266", "293", "296", "299", "302", "305", "308", "353", "356", "359")

/**
 * 雪/雨夹雪/冻毛毛雨/冰粒一族。归这里的判据是**官方图标属 wsymbol_0011–0021/0027–0037 雨雪族**：
 * - 179/182/185/281/284/311/314/317/350/377：官方图标是 sleet 或 ice pellets——Material 没有 sleet 档位；
 * - 392/395「带雷的雨雪」：官方图标是 wsymbol_0011/0012 雪暴而非 thunderstorms，
 *   画 Thunderstorm 会把「在下雪」说没了，所以归雪族。
 */
private val SNOW_CODES = setOf(
    "179", "182", "185", "227", "230", "281", "284", "311", "314", "317", "320",
    "323", "326", "329", "332", "335", "338", "350", "362", "365", "368", "371",
    "374", "377", "392", "395",
)

/** 雷暴一族：只收「现象本体是雷」的码（官方图标为 thundery_showers / thunderstorms）。 */
private val THUNDER_CODES = setOf("200", "386", "389")

/**
 * 族表覆盖的全部码（官方 48 + wttr 实测另发的 125/146/149）。
 * 单测用它断言「族之间互不重叠、每个码都有档」——漏码或一码两档当场红。
 */
val ALL_WEATHER_CODES: List<String> = buildList {
    addAll(SUNNY_CODES)
    addAll(PARTLY_CLOUDY_CODES)
    addAll(CLOUDY_CODES)
    addAll(FOG_CODES)
    addAll(RAIN_CODES)
    addAll(SNOW_CODES)
    addAll(THUNDER_CODES)
}
