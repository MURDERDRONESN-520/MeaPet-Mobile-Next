package com.meapet.mobile.ui.screen.settings

import com.meapet.mobile.screen.ScreenRecognitionAccess
import com.meapet.mobile.screen.ScreenRecognitionAccess.ServiceState
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 识屏那两句告知的钉子：用户 2026-10-30 裁掉「跳过引导弹一次告知窗」这一支，理由是
 * **文案已经承担了弹窗的功能**——那么文案就得一直被钉住：告知要落在拨开关之前，
 * 授权指引要带上 Android 13+ 那道「受限设置」的闸。改这两句等于改防线，会让单测红。
 *
 * 2026-11-06 又钉上一层：开关那行的「可读」必须是**现值**而不是许诺。系统那一格开着
 * 而服务没绑上时（`system_server` 每进程服务连接数占满，实测
 * `bindService exceeded max service connection number per process`），旧文案照样写
 * 「已开启：除黑名单外默认可读」，下一屏却报「服务未连接」——两句互相打脸，
 * 而用户按第一句理解自己的设备。
 */
class ScreenRecognitionNoticeTest {

    @Test
    fun consequenceIsStatedBeforeTheSwitchIsOn() {
        val off = screenMasterNotice(false, ServiceState.BOUND)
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

    /** 三态里只有 BOUND 才许说「可读」。 */
    @Test
    fun readableIsClaimedOnlyWhenTheServiceIsActuallyAttached() {
        val bound = screenMasterNotice(true, ServiceState.BOUND)
        assertTrue("服务在场时才报现值：$bound", bound.contains("默认可读"))

        for (absent in listOf(ServiceState.ABSENT, ServiceState.ENABLED_NOT_BOUND)) {
            val on = screenMasterNotice(true, absent)
            assertFalse("$absent 不许声称可读: $on", on.contains("默认可读"))
            assertTrue("$absent 要明说读不到: $on", on.contains("读不到"))
        }
    }

    /** 「开了但绑不上」不能反过来让用户再去开一遍——那一格本来就是开着的。 */
    @Test
    fun enabledButUnboundDoesNotBlameTheUser() {
        val on = screenMasterNotice(true, ServiceState.ENABLED_NOT_BOUND)
        assertTrue("这一档要说清系统里已开着: $on", on.contains("系统里那一格是开着的"))

        val guide = accessibilityBoundNotice()
        assertTrue("绑不上时给的是重启/重开，不是「去启用」: $guide", guide.contains("重启"))
        assertFalse("不该把用户支回已经打开过的那一格: $guide", guide.contains("去系统设置里打开"))
    }

    /** 三态由两个独立事实合成，服务在场优先（授权串一时读不到不该降级结论）。 */
    @Test
    fun serviceStateCombinesTheTwoFacts() {
        assertTrue(ScreenRecognitionAccess.stateOf(systemEnabled = true, attached = true) ===
            ServiceState.BOUND)
        assertTrue(ScreenRecognitionAccess.stateOf(systemEnabled = false, attached = true) ===
            ServiceState.BOUND)
        assertTrue(ScreenRecognitionAccess.stateOf(systemEnabled = true, attached = false) ===
            ServiceState.ENABLED_NOT_BOUND)
        assertTrue(ScreenRecognitionAccess.stateOf(systemEnabled = false, attached = false) ===
            ServiceState.ABSENT)
    }
}
