package com.meapet.mobile.dataconv

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * 迁移路径的转换失败播报（导入路径不走它——那条由 [com.meapet.mobile.security.BackupImporter]
 * 挂 cause 交 VM 分类）。
 *
 * 迁移发生在库首访（装配层预热），下层没有 UI 上下文，异常也不该顺着读写路外抛
 * （「读按空处置」的口径不能破）；但「旧档原样留着、应用里今天看不到」这件事
 * 用户必须知道，不能只落在 logcat。读源捕获 [DataConversionException] 后在此登记
 * 并返回 `Refused`，装配层收集后弹窗。
 *
 * 单格状态：后来者覆盖前者——三个库同一天都失败时弹一次够醒目，堆叠只会变成轰炸；
 * 弹窗详情告诉用户去哪里看，逐库明细在 logcat。
 */
object DataConversionNotice {
    /** 哪个库的旧数据没能转换（展示用短名，如「会话记录」）。 */
    data class Event(val what: String)

    private val _pending = MutableStateFlow<Event?>(null)
    val pending: StateFlow<Event?> = _pending.asStateFlow()

    fun post(what: String) {
        _pending.value = Event(what)
    }

    /** 弹窗关闭后由 UI 侧调用，避免旋转屏幕重弹。 */
    fun consume() {
        _pending.value = null
    }
}
