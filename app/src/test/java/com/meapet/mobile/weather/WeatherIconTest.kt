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

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/**
 * weatherCode → 图标族的映射单测（widget-variant-expansion）。
 *
 * 钉的是**码段**不是图标外观：外观装机看，映射错了这里先红。
 * 码的来源见 WeatherIcon.kt 注释与 evidence/widget-variant-expansion/。
 */
class WeatherIconTest {

    /**
     * 实测 2026-12-06 wttr.in j1 九城读数逐条钉住（current_condition + 当日逐小时）：
     * 北京 119/122/146/149/176/326/332/338 · London 119/122/143/176/248 · Oslo 113/116/119/122/143/149/176/248/260
     * Reykjavik 113/116/122/176/266/296/353/362/371 · Singapore 119/122/143/176/263/266/293/353
     * Tokyo 116/176/266/296/353/356 · Seattle 119/122/143/176/353 · Dubai 113/116/122/125 · Cairo 113/116/119/176
     */
    @Test
    fun `实测码归对族`() {
        assertEquals(WeatherIconKind.SUNNY, weatherIconOf("113"))          // Dubai/Cairo/Oslo Clear
        assertEquals(WeatherIconKind.PARTLY_CLOUDY, weatherIconOf("116"))  // Cairo/Tokyo/Oslo Partly Cloudy
        assertEquals(WeatherIconKind.CLOUDY, weatherIconOf("119"))         // 北京/London Cloudy
        assertEquals(WeatherIconKind.CLOUDY, weatherIconOf("122"))         // 北京/London/Seattle Overcast
        assertEquals(WeatherIconKind.FOG, weatherIconOf("143"))            // Singapore/London Mist
        assertEquals(WeatherIconKind.FOG, weatherIconOf("146"))            // 提案在案：北京 Smoke
        assertEquals(WeatherIconKind.FOG, weatherIconOf("149"))            // 北京/Oslo Smoky haze
        assertEquals(WeatherIconKind.FOG, weatherIconOf("125"))            // Dubai Haze（wttr 另发码，不在官方表内）
        assertEquals(WeatherIconKind.FOG, weatherIconOf("248"))            // London/Oslo Fog
        assertEquals(WeatherIconKind.RAIN, weatherIconOf("176"))           // 北京/Tokyo/Oslo Patchy rain nearby
        assertEquals(WeatherIconKind.RAIN, weatherIconOf("266"))           // Reykjavik/Singapore Light drizzle
        assertEquals(WeatherIconKind.RAIN, weatherIconOf("296"))           // Reykjavik/Tokyo Light rain
        assertEquals(WeatherIconKind.SNOW, weatherIconOf("326"))           // 北京 Light snow
        assertEquals(WeatherIconKind.SNOW, weatherIconOf("338"))           // 北京 Heavy snow
        assertEquals(WeatherIconKind.SNOW, weatherIconOf("371"))           // Reykjavik Moderate or heavy snow showers
    }

    /**
     * 官方 WWO docs 码表全部 48 个码必须族表全覆盖、且一个都不落兜底问号。
     * 这张表来自 worldweatheronline.com/weather-api/docs/weather-icons（2026-12-06 取）。
     */
    @Test
    fun `官方码表四十八码全覆盖且不落兜底`() {
        val official = listOf(
            "113", "116", "119", "122", "143", "176", "179", "182", "185", "200",
            "227", "230", "248", "260", "263", "266", "281", "284", "293", "296",
            "299", "302", "305", "308", "311", "314", "317", "320", "323", "326",
            "329", "332", "335", "338", "350", "353", "356", "359", "362", "365",
            "368", "371", "374", "377", "386", "389", "392", "395",
        )
        assertEquals(48, official.size)
        for (code in official) {
            assertFalse("$code 落进兜底问号", weatherIconOf(code) == WeatherIconKind.UNKNOWN)
        }
        // 族表的码集合 == 官方 48 码 + wttr 实测另发的 125/146/149
        assertEquals(51, ALL_WEATHER_CODES.size)
        assertEquals(setOf("125", "146", "149"), ALL_WEATHER_CODES.toSet() - official.toSet())
    }

    /** 一码一档：族表不得重叠，否则同一码在两个族里各有一档、显示随机漂移。 */
    @Test
    fun `族表无重叠`() {
        assertEquals(ALL_WEATHER_CODES.size, ALL_WEATHER_CODES.toSet().size)
    }

    /** 392/395 归雪族不归雷族——这是与网上常见 gist 的**有意分歧**，必须钉住理由。 */
    @Test
    fun `带雷的雨雪归雪族`() {
        // 官方图标：392=wsymbol_0011_light_snow_showers、395=wsymbol_0012_heavy_snow_showers，
        // 不是 thunderstorms。画 Thunderstorm 会把「在下雪」这件事完全说没。
        assertEquals(WeatherIconKind.SNOW, weatherIconOf("392"))
        assertEquals(WeatherIconKind.SNOW, weatherIconOf("395"))
        // 200「附近有雷暴」与 386/389 才是雷族（官方图标 thundery_showers / thunderstorms）
        assertEquals(WeatherIconKind.THUNDER, weatherIconOf("200"))
        assertEquals(WeatherIconKind.THUNDER, weatherIconOf("386"))
    }

    /** 冻结口径里的「雨夹雪/冻毛毛雨/冰粒」也归雪族：Material 没有 sleet 档位。 */
    @Test
    fun `sleet 与冰粒归雪族`() {
        for (code in listOf("179", "182", "185", "281", "284", "311", "314", "317", "350", "377", "362", "365")) {
            assertEquals("$code 该归雪族", WeatherIconKind.SNOW, weatherIconOf(code))
        }
    }

    /** 码缺失或不在表内一律兜底问号：不猜晴天。 */
    @Test
    fun `缺码与未知码走兜底`() {
        assertEquals(WeatherIconKind.UNKNOWN, weatherIconOf(null))
        assertEquals(WeatherIconKind.UNKNOWN, weatherIconOf(""))
        assertEquals(WeatherIconKind.UNKNOWN, weatherIconOf("999"))
        assertEquals(WeatherIconKind.UNKNOWN, weatherIconOf("1130"))
        assertEquals(WeatherIconKind.UNKNOWN, weatherIconOf("Clear"))
    }
}
