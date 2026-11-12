package com.meapet.mobile.chat

import com.meapet.mobile.i18n.AiLanguage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

class TimeContextTest {

    private val fixed = ZonedDateTime.of(2026, 7, 26, 15, 4, 32, 0, ZoneId.of("Asia/Shanghai"))

    @Test
    fun `包含日期、时刻与星期`() {
        val text = TimeContext.describe(fixed)
        assertTrue(text, text.contains("2026-07-26 15:04"))
        assertTrue(text, text.contains("星期日"))
    }

    @Test
    fun `包含时区 id 与 UTC 偏移`() {
        val text = TimeContext.describe(fixed)
        assertTrue(text, text.contains("Asia/Shanghai"))
        assertTrue(text, text.contains("UTC+08:00"))
    }

    @Test
    fun `UTC 时区偏移写作 UTC+00 而非 Z`() {
        val text = TimeContext.describe(fixed.withZoneSameInstant(ZoneId.of("UTC")))
        assertTrue(text, text.contains("UTC+00:00"))
        assertTrue(text, !text.contains("UTCZ"))
    }

    @Test
    fun `压成单行以省 token`() {
        val text = TimeContext.describe(fixed)
        assertTrue(text, !text.contains("\n"))
        assertTrue(text, text.length < 60)
    }

    @Test
    fun `英文变体用英文星期与 12 小时制`() {
        val text = TimeContext.describe(fixed, AiLanguage.EN)
        assertTrue(text, text.startsWith("[Current time] "))
        assertTrue(text, text.contains("3:04 PM"))
        assertTrue(text, text.contains("Sunday"))
        assertTrue(text, text.contains("Asia/Shanghai"))
    }

    @Test
    fun `日文变体用日文星期与日文标点`() {
        val text = TimeContext.describe(fixed, AiLanguage.JA)
        assertTrue(text, text.startsWith("【現在時刻】"))
        assertTrue(text, text.contains("日曜日"))
        // 时区行保持中文括号包裹的既定形状，只是时刻与星期随 Locale 日化
        assertTrue(text, text.contains("（Asia/Shanghai，UTC+08:00）"))
    }

    @Test
    fun `回复语言指令三语各一条`() {
        assertEquals("（请用简体中文回复。）", ChatService.replyLanguageInstruction(AiLanguage.ZH))
        assertEquals("(Please reply in English.)", ChatService.replyLanguageInstruction(AiLanguage.EN))
        assertEquals("（日本語で返答してください。）", ChatService.replyLanguageInstruction(AiLanguage.JA))
    }
}
