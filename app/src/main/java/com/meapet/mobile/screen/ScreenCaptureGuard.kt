package com.meapet.mobile.screen

import android.content.Context
import android.os.PowerManager

/**
 * 熄屏前置闸（片 2a）——采集前判屏幕是否点亮。
 *
 * 提案裁决（10-24）：熄屏会拿到不真实的截屏，熄屏下不取帧、不读节点、不出结果、不发声；
 * 产品侧明写「不支持熄屏识屏」。故任何读取路径进来先过这道闸。
 *
 * 用 [PowerManager.isInteractive]（API 33 起标注废弃但仍是当前最直接的判据，
 * 无更简洁等价物；minSdk 26 可用）。锁屏同样视为不支持——按提案「无法保证各 ROM
 * 锁屏能截屏」，熄屏判定已覆盖黑屏态，锁屏由「点亮但被 keyguard 挡住」的边界另计，
 * 2a 文本通道只认 isInteractive。
 */
object ScreenCaptureGuard {

    @Suppress("DEPRECATION")
    fun isInteractive(context: Context): Boolean {
        val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
            ?: return true // 拿不到电源服务时不误伤，按可交互放行
        return pm.isInteractive
    }
}
