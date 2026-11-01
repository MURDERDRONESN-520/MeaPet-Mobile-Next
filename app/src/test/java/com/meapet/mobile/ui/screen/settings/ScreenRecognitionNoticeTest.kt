package com.meapet.mobile.ui.screen.settings

import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 识屏那两句告知的钉子：用户 2026-10-30 裁掉「跳过引导弹一次告知窗」这一支，理由是
 * **文案已经承担了弹窗的功能**——那么文案就得一直被钉住：告知要落在拨开关之前，
 * 授权指引要带上 Android 13+ 那道「受限设置」的闸。改这两句等于改防线，会让单测红。
 */
class ScreenRecognitionNoticeTest {

    @Test
    fun consequenceIsStatedBeforeTheSwitchIsOn() {
        val off = screenMasterNotice(false)
        assertTrue("关闭态就要写明后果，不然告知落在拨完之后", off.contains("除黑名单"))
        assertTrue(off.contains("不读取任何屏幕内容"))
    }

    @Test
    fun accessibilityGuideIncludesTheRestrictedSettingsGate() {
        val guide = accessibilityEnableNotice()
        assertTrue("侧载包不提这道闸，照着走的人在系统页里找不到开关", guide.contains("受限设置"))
        assertTrue(guide.contains("Android 13"))
        assertTrue(guide.contains("梅尔识屏"))
    }
}
