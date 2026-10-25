package com.meapet.mobile.screen

import android.content.ComponentName
import android.content.Context
import android.provider.Settings
import android.text.TextUtils

/**
 * 识屏无障碍服务是否在系统层被启用。
 *
 * 读 `Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES`（分号分隔的组件列表）判断本服务
 * 在不在其中——这是"能不能拿到前台包名"的前提。App 无法自行开启无障碍服务（须用户去系统
 * 设置里手动打开），本页只提供状态读数与跳转入口，不代为翻转、不伪装已启用。
 */
object ScreenRecognitionAccess {

    fun isServiceEnabled(context: Context): Boolean {
        val expected = ComponentName(context, ScreenRecognitionService::class.java).flattenToString()
        val enabled = Settings.Secure.getString(
            context.contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        ) ?: return false
        // ENABLED_ACCESSIBILITY_SERVICES 是「:」分隔的组件列表（不是「;」）——
        // 拆错分隔符会把整串当一个元素、永远匹配不到，卡片恒显「未启用」。
        val splitter = TextUtils.SimpleStringSplitter(':')
        splitter.setString(enabled)
        for (flattened in splitter) {
            if (flattened.equals(expected, ignoreCase = true)) return true
        }
        return false
    }
}
