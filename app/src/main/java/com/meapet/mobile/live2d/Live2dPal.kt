/*
 * Copyright (c) 2026 llz121517
 * Copyright (c) 2026 FlexiAtom
 * Copyright (c) 2026 白喵喵喵喵
 *
 * SPDX-License-Identifier: MIT
 *
 * Permission is hereby granted, free of charge, to any person obtaining a copy
 * of this software and associated documentation files (the "Software"), to deal
 * in the Software without restriction, including without limitation the rights
 * to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
 * copies of the Software, and to permit persons to whom the Software is
 * furnished to do so, subject to the following conditions:
 *
 * The above copyright notice and this permission notice shall be included in all
 * copies or substantial portions of the Software.
 *
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
 * IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
 * FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
 * AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
 * LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
 * OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
 * SOFTWARE.
*/

package com.meapet.mobile.live2d

import android.content.Context
import android.os.SystemClock
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.io.IOException

/**
 * 模型文件读取层（统一后端 live2d-ayagmi-migration 后）：
 * 目录预热 + 按路径读字节，供 [com.meapet.mobile.live2d.core.PetRenderBackend] 解析模型。
 *
 * 官方 SDK 移除后这里不再有计时/日志钩子（那是 Cubism 的），只剩文件 IO。
 */
object Live2dPal {
    private const val TAG = "Live2d"

    // ── 文件字节缓存（异步预热）─────────────────────────
    // 模型（moc3 / 贴图 / 动作）加载时 asset 读取是最大耗时来源。
    // 这里在 IO 线程预热整目录字节，加载时经 [loadFileAsBytes] 直接命中缓存。

    /** 模型目录字节缓存：asset 相对路径 → 字节。 */
    private val byteCache = java.util.concurrent.ConcurrentHashMap<String, ByteArray>()

    /** 预读缓存里的路径集合（当前预热的是哪批）。 */
    @Volatile
    private var cachedRoot: String? = null

    /** 异步预热模型目录全部文件（IO 线程）。幂等：同一目录只预热一次。 */
    fun prewarmDirectory(context: Context, dir: String) {
        if (cachedRoot == dir) return
        cachedRoot = dir
        CoroutineScope(Dispatchers.IO).launch {
            val ctx = context.applicationContext
            val assets = ctx.assets
            val startedAt = SystemClock.uptimeMillis()
            try {
                // 目录判定交给「能否列出子项」，不依赖 ROM 是否给目录名加尾斜杠
                val files = collectAssetFiles(dir) { path ->
                    try {
                        assets.list(path)?.toList() ?: emptyList()
                    } catch (_: IOException) {
                        emptyList()
                    }
                }
                for (path in files) {
                    try {
                        byteCache[path] = assets.open(path).use { it.readBytes() }
                    } catch (e: Exception) {
                        Log.w(TAG, "预热读取失败: $path", e)
                    }
                }
                Log.i(
                    TAG,
                    "Live2D 模型目录预热完成：${files.size} 个文件，" +
                        "${SystemClock.uptimeMillis() - startedAt}ms（IO 线程）"
                )
            } catch (e: Exception) {
                Log.w(TAG, "预热模型目录失败", e)
                cachedRoot = null
            }
        }
    }

    /**
     * 列出一个模型目录下的全部文件，返回值可直接喂给 [loadFileAsBytes]：
     * 内置模型（assets）给的是 assets 相对路径，导入模型（filesDir/pet 下）给的是绝对路径。
     *
     * 用途：VTS 这类工具导出的模型常把动作挂在目录里、model3.json 并不引用，
     * 只能在导入后扫目录把它们找回来（用户 2026-10-30 裁：要扫目录）。
     */
    fun listFiles(dir: String): List<String> {
        val normalized = if (dir.endsWith("/")) dir else "$dir/"
        if (normalized.startsWith("/")) {
            val root = java.io.File(normalized)
            if (!root.isDirectory) return emptyList()
            return root.walkTopDown().filter { it.isFile }.map { it.absolutePath }.toList()
        }
        val ctx = Live2dDelegate.getInstance().appContext
            ?: Live2dDelegate.getInstance().activity
            ?: return emptyList()
        return collectFiles(ctx.assets, normalized.removeSuffix("/"))
    }

    /** 递归收集目录下所有文件路径（相对 assets 根）。 */
    private fun collectFiles(assets: android.content.res.AssetManager, path: String): List<String> {
        val names = assets.list(path) ?: return emptyList()
        val result = ArrayList<String>()
        for (name in names) {
            val child = if (path.isEmpty()) name else "$path/$name"
            // 目录判定不能靠名字（目录条目不带分隔符，"textures" 曾被当文件 open 出警告）：
            // list(child) 非空 = 目录；文件 list 恒为空数组。空文件名情形无（assets 无空名）。
            if (assets.list(child)?.isNotEmpty() == true) {
                result.addAll(collectFiles(assets, child))
            } else {
                result.add(child)
            }
        }
        return result
    }

    fun loadFileAsBytes(path: String): ByteArray {
        // 命中预热缓存：免 asset 读取
        byteCache[path]?.let { return it }

        // 绝对路径 = 用户导入的形象；只放行 filesDir/pet 下（越界一律当读取失败）
        if (path.startsWith("/")) {
            val ctx = Live2dDelegate.getInstance().appContext ?: Live2dDelegate.getInstance().activity
            val bytes = ctx?.let { PetFiles.readBytesInside(it, path) }
            if (bytes != null) return bytes
            // 两种失败分开说（2027-01-02）：无 context 是注入时序问题，越界才是安全拒绝——
            // 旧文案不分因，排查时误导方向。
            Log.e(
                TAG,
                if (ctx == null) "无可用 Context，绝对路径读取放弃: $path"
                else "拒绝读取 pet 根之外的绝对路径: $path"
            )
            return ByteArray(0)
        }

        return try {
            // 用 application context（不随 Activity 销毁失效），Activity 不可用时回退
            val ctx = Live2dDelegate.getInstance().appContext
                ?: Live2dDelegate.getInstance().activity
                ?: return ByteArray(0)
            // readBytes() 循环读满：单次 read() 不保证填满，AAPT 压缩/特殊 ROM 下可能短读，
            // 导致 moc3/motion 数据静默截断、下游解析崩溃
            ctx.assets.open(path).use { it.readBytes() }
        } catch (e: IOException) {
            Log.e(TAG, "Failed to load file: $path", e)
            ByteArray(0)
        }
    }
}
