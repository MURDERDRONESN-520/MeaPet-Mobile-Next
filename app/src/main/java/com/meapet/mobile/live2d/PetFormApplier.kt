package com.meapet.mobile.live2d

import android.content.Context
import android.util.Log

/**
 * 切形象：把 `pet_form` 落成 [PetFiles] 的来源 override，并让两处渲染各自重建模型。
 *
 * GL 资源只能在 GL 线程释放，所以这里只**置旗**，由各自的渲染循环在下一帧消费
 * （主界面 [Live2dDelegate.run]、悬浮窗 [com.meapet.mobile.live2d.overlay.Live2dOverlayRenderer]）。
 */
object PetFormApplier {
    private const val TAG = "PetFormApplier"

    /** 进程启动时按已存的值定来源（还没有 GL 上下文，不置重载旗）。 */
    fun applyInitialForm(context: Context, form: String) {
        val dir = resolveDir(context, form)
        PetFiles.setOverride(dir?.absolutePath)
        Log.i(TAG, "初始形象：${if (dir == null) "内置" else dir.name}")
    }

    /** 用户在设置里切换形象：改来源并请求两处重载。 */
    fun apply(context: Context, form: String) {
        val dir = resolveDir(context, form)
        PetFiles.setOverride(dir?.absolutePath)
        PetFormReload.requestForMain()
        PetFormReload.requestForOverlay()
        Log.i(TAG, "切换形象：${if (dir == null) "内置" else dir.name}")
    }

    private fun resolveDir(context: Context, form: String): java.io.File? {
        if (!form.startsWith("live2d:")) return null
        val id = form.removePrefix("live2d:")
        val dir = PetFormStore(context).dirOf(id)
        return dir.takeIf { it.isDirectory && java.io.File(it, PetFormStore.META).isFile }
    }
}

/** 两个渲染循环各自消费的"重建模型"旗标。 */
object PetFormReload {
    @Volatile private var main = false
    @Volatile private var overlay = false

    fun requestForMain() { main = true }
    fun requestForOverlay() { overlay = true }
    fun consumeMain(): Boolean = main.also { main = false }
    fun consumeOverlay(): Boolean = overlay.also { overlay = false }
}
