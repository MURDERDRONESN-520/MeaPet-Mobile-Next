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
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.SystemClock
import android.util.Log
import com.live2d.sdk.cubism.core.ICubismLogger
import com.live2d.sdk.cubism.framework.ICubismLoadFileFunction
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.io.IOException

/**
 * Platform abstraction layer — file loading, timing, logging.
 */
object Live2dPal {
    private const val TAG = "Live2d"

    class PrintLogFunction : ICubismLogger {
        override fun print(message: String) {
            Log.d(TAG, message)
        }
    }

    class LoadFileFunction : ICubismLoadFileFunction {
        override fun load(path: String): ByteArray {
            return loadFileAsBytes(path)
        }
    }

    fun updateTime() {
        val now = System.nanoTime()
        deltaNanoTime = now - lastNanoTime
        lastNanoTime = now
    }

    // ── 文件字节缓存（异步预热）─────────────────────────
    // Live2D 模型（moc3 / 贴图 / 动作 / 物理等）启动时在 GL 线程同步加载，
    // asset 读取是最大耗时来源，会拖住 GL 线程 → 主线程 onPause 被阻塞数秒。
    // 这里缓存整目录字节，预热在 IO 线程完成，GL 线程只做解析 + GL 上传。

    /** 模型目录字节缓存：asset 相对路径 → 字节。 */
    private val byteCache = java.util.concurrent.ConcurrentHashMap<String, ByteArray>()

    /**
     * 模型贴图位图缓存：asset 相对路径 → 已解码 Bitmap（仅预热的 .png）。
     * 解码搬出 GL 线程（A2），GL 侧经 [takePrewarmedBitmap] 取走即焚，不留双份内存。
     */
    private val bitmapCache = java.util.concurrent.ConcurrentHashMap<String, Bitmap>()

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
                        val bytes = assets.open(path).use { input ->
                            input.readBytes()
                        }
                        byteCache[path] = bytes
                        // 贴图在 GL 线程同步解码是大头（实测 2×2048² 各 42–88ms），一并搬出关键路径
                        if (path.endsWith(".png")) {
                            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bitmapDecodeOptions())
                                ?.let { bitmapCache[path] = it }
                        }
                    } catch (e: Exception) {
                        Log.w(TAG, "预热读取失败: $path", e)
                    }
                }
                Log.i(
                    TAG,
                    "Live2D 模型目录预热完成：${files.size} 个文件、位图 ${bitmapCache.size} 张，" +
                        "${SystemClock.uptimeMillis() - startedAt}ms（IO 线程）"
                )
            } catch (e: Exception) {
                Log.w(TAG, "预热模型目录失败", e)
                cachedRoot = null
            }
        }
    }

    private fun bitmapDecodeOptions() = BitmapFactory.Options().apply {
        inPremultiplied = Live2dDefine.PREMULTIPLIED_ALPHA_ENABLE
    }

    /** GL 线程取预热位图：命中即从缓存移除（消费方上传后 recycle），未命中返回 null 走同步解码。 */
    fun takePrewarmedBitmap(path: String): Bitmap? = bitmapCache.remove(path)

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

    /** 清除字节缓存（模型更新/重建时）。 */
    fun clearByteCache() {
        byteCache.clear()
        bitmapCache.clear()
        cachedRoot = null
    }

    fun loadFileAsBytes(path: String): ByteArray {
        // 命中预热缓存：免 asset 读取，GL 线程只做解析
        byteCache[path]?.let { return it }

        // 绝对路径 = 用户导入的形象；只放行 filesDir/pet 下（越界一律当读取失败）
        if (path.startsWith("/")) {
            val ctx = Live2dDelegate.getInstance().appContext ?: Live2dDelegate.getInstance().activity
            val bytes = ctx?.let { PetFiles.readBytesInside(it, path) }
            if (bytes != null) return bytes
            Log.e(TAG, "拒绝读取 pet 根之外的绝对路径: $path")
            return ByteArray(0)
        }

        return try {
            // 用 application context（不随 Activity 销毁失效），Activity 不可用时回退
            val ctx = Live2dDelegate.getInstance().appContext
                ?: Live2dDelegate.getInstance().activity
                ?: return ByteArray(0)
            // readBytes() 循环读满：单次 read() 不保证填满，AAPT 压缩/特殊 ROM 下可能短读，
            // 导致 moc3/motion 数据静默截断、下游 Cubism 解析崩溃
            ctx.assets.open(path).use { it.readBytes() }
        } catch (e: IOException) {
            Log.e(TAG, "Failed to load file: $path", e)
            ByteArray(0)
        }
    }

    fun getDeltaTime(): Float {
        return (deltaNanoTime / 1_000_000_000.0).toFloat()
    }

    fun printLog(message: String) {
        Log.d(TAG, message)
    }

    private var lastNanoTime = System.nanoTime()
    private var deltaNanoTime = 0L
}
