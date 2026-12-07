package com.meapet.mobile.storage

import android.os.Build

/**
 * 单个入口「这次走哪条路」的现值判定（built-in-file-picker）。
 *
 * 点击处现读现判，**不在页面打开时快照**：这条权限用户在系统设置里随时可开关，
 * 快照会让「刚从设置回来」的那一次点击用旧读数（同口径见 DataSettings 的 FilePickerModeRow
 * 用 ON_RESUME 刷新授权态）。
 *
 * 判定本体是 `FilePickerMode.decide`（纯函数、可 JVM 反证）；这里只接本机读数。
 * [enabled] 由各 VM 从设置读——UI 不直接摸 SettingsManager，沿用既有「UI 经 VM」的边界。
 */
object FilePickerGate {

    /** 该入口这次走内置选择器（true）还是走 SAF（false）。 */
    fun useBuiltin(enabled: Boolean): Boolean {
        // 短路：开关出厂关闭，绝大多数用户根本不该付这次 binder 调用
        // （`Environment.isExternalStorageManager()` 是到 system_server 的 IPC，
        //  聊天页这类高频重组的入口每帧读一次不该成为默认成本）。
        if (!enabled) return false
        return FilePickerMode.decide(
            enabled = true,
            apiLevel = Build.VERSION.SDK_INT,
            hasAllFilesAccess = FilePickerAccess.hasAllFilesAccess(),
        ) == FilePickerRoute.BUILTIN
    }
}
