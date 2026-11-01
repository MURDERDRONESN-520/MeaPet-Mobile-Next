package com.meapet.mobile.live2d

import android.content.Context
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update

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
        val src = resolve(context, form)
        PetFiles.setSource(src)
        Log.i(TAG, "初始形象：${describe(src)}")
    }

    /** 用户在设置里切换形象：改来源并请求两处重载。 */
    fun apply(context: Context, form: String) {
        val src = resolve(context, form)
        PetFiles.setSource(src)
        PetFormReload.requestForMain()
        PetFormReload.requestForOverlay()
        Log.i(TAG, "切换形象：${describe(src)}")
    }

    private fun resolve(context: Context, form: String): PetFiles.Source {
        val store = PetFormStore(context)
        val id = when {
            form.startsWith("live2d:") -> form.removePrefix("live2d:")
            form.startsWith("png:") -> form.removePrefix("png:")
            else -> return PetFiles.Source.Builtin
        }
        val dir = store.dirOf(id)
        if (!dir.isDirectory || !java.io.File(dir, PetFormStore.META).isFile) return PetFiles.Source.Builtin
        return if (form.startsWith("png:")) {
            val img = java.io.File(dir, PetFormStore.IMAGE)
            if (img.isFile) PetFiles.Source.Png(img.absolutePath) else PetFiles.Source.Builtin
        } else {
            // 前缀与内容不符（比如 PNG 目录被当成 live2d:）一律回落内置，不留空白形象
            val model = java.io.File(dir, "mea.model3.json")
            if (model.isFile) PetFiles.Source.Live2d(dir.absolutePath) else PetFiles.Source.Builtin
        }
    }

    private fun describe(src: PetFiles.Source): String = when (src) {
        is PetFiles.Source.Builtin -> "内置"
        is PetFiles.Source.Live2d -> "Live2D ${java.io.File(src.dir).name}"
        is PetFiles.Source.Png -> "图片 ${java.io.File(src.file).parentFile?.name}"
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

/**
 * 形象目录被设置页以外的路径改动时递增（目前只有备份的恢复与回滚）。
 *
 * 设置页那份列表是目录的一次性快照，本进程内只有它自己的导入/删除动作会重建；
 * 备份绕过它直接换掉整个目录，不拨这一下就会一直显示改动前的清单。
 */
object PetFormsRevision {
    private val _value = MutableStateFlow(0)

    /** 当前递增号，订阅方据此重扫目录。 */
    val value: StateFlow<Int> = _value

    fun bump() {
        _value.update { it + 1 }
    }
}
