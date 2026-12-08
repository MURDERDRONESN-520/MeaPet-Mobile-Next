/*
 * Copyright (c) 2026 llz121517
 * Copyright (c) 2026 FlexiAtom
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

import android.graphics.BitmapFactory
import android.opengl.GLES20
import android.opengl.GLUtils

/**
 * Manages OpenGL textures loaded from PNG files in assets.
 */
class Live2dTextureManager {
    companion object {
        /** 启动归因桩：loadAssets 起点时间戳（uptime ms），实测完随桩一并删除 */
        internal var tLoadAssetsStart = 0L
    }

    data class TextureInfo(
        val id: Int,
        val width: Int,
        val height: Int,
        val filePath: String
    )

    fun createTextureFromPngFile(filePath: String): TextureInfo? {
        // Return cached texture if already loaded
        textures.find { it.filePath == filePath }?.let { return it }

        // 用 application context（悬浮窗独立运行时主 Activity 已销毁，activity 为 null），
        // 否则所有纹理静默加载失败 → 模型白模。Live2dPal.loadFileAsBytes 同此写法。
        val context = Live2dDelegate.getInstance().appContext
            ?: Live2dDelegate.getInstance().activity
            ?: return null
        val assetManager = context.assets

        val options = BitmapFactory.Options().apply {
            inPremultiplied = Live2dDefine.PREMULTIPLIED_ALPHA_ENABLE
        }
        // 绝对路径 = 用户导入的形象（只认 pet 根下）；其余走 assets。
        // use{} 确保 decodeStream 抛异常时流也被关闭。
        val t0 = android.os.SystemClock.uptimeMillis()
        // A2：内置模型贴图已在 IO 线程预热解码（Live2dPal.prewarmDirectory），取走即焚；
        // 未命中（导入形象 / 预热晚于 GL）回落原同步解码路径。
        val prewarmed = Live2dPal.takePrewarmedBitmap(filePath)
        val bitmap = prewarmed ?: if (filePath.startsWith("/")) {
            val bytes = PetFiles.readBytesInside(context, filePath)
                ?: error("Failed to read texture from $filePath")
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
                ?: error("Failed to decode bitmap from $filePath")
        } else {
            assetManager.open(filePath).use { stream ->
                BitmapFactory.decodeStream(stream, null, options)
            } ?: error("Failed to decode bitmap from $filePath")
        }
        val tDecode = android.os.SystemClock.uptimeMillis()

        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)

        val textureIds = IntArray(1)
        GLES20.glGenTextures(1, textureIds, 0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, textureIds[0])

        // 启动归因桩：bmp 从离开 loadAssets 到像素真正进 GL，期间在 GL 线程上被什么挡住
        val wait = Live2dTextureManager.tLoadAssetsStart
            .takeIf { it != 0L }
            ?.let { android.os.SystemClock.uptimeMillis() - it } ?: -1

        val tImage = android.os.SystemClock.uptimeMillis()
        GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, bitmap, 0)

        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        val tMip = android.os.SystemClock.uptimeMillis()
        GLES20.glGenerateMipmap(GLES20.GL_TEXTURE_2D)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR_MIPMAP_LINEAR)

        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        val tParam = android.os.SystemClock.uptimeMillis()
        android.util.Log.d(
            "StartupStub",
            "model-texture ${bitmap.width}x${bitmap.height} sync-decode=${tDecode - t0} texImage2D=${tImage - tDecode} mipGen=${tMip - tImage} params=${tParam - tMip} since-loadAssets-start=${wait} ms prewarmed=${prewarmed != null}"
        )


        val info = TextureInfo(
            id = textureIds[0],
            width = bitmap.width,
            height = bitmap.height,
            filePath = filePath
        )
        textures.add(info)

        bitmap.recycle()
        return info
    }

    /**
     * 释放全部纹理的 GL 资源并清空缓存。
     *
     * 必须在 GL 线程调用（有有效 EGL 上下文时）。旧实现只 `clear()` 列表而不调
     * `glDeleteTextures`：GL 上下文销毁时资源会随上下文释放，但若在存活上下文中
     * 反复切模型/重建，列表里的纹理 id 会累积泄漏 GPU 内存。
     */
    fun releaseInvalidTextures() {
        if (textures.isNotEmpty()) {
            val ids = IntArray(textures.size) { textures[it].id }
            GLES20.glDeleteTextures(ids.size, ids, 0)
        }
        textures.clear()
    }

    private val textures = mutableListOf<TextureInfo>()
}
